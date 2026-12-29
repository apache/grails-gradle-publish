/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package org.apache.grails.gradle.publish.examples

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import io.github.cjstehno.ersatz.cfg.Expectations
import io.github.cjstehno.ersatz.server.ClientRequest

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

import static org.hamcrest.Matchers.notNullValue
import static org.hamcrest.Matchers.startsWith

/**
 * A local Sonatype Nexus Repository 3 endpoint with staging: three hosted Maven repositories (staging, releases and
 * snapshots) and the REST API to tag components, and to move or delete the components carrying a tag. Every request
 * must carry the configured basic auth credentials.
 *
 * Like Nexus, it only finds components that were uploaded, tags only with a tag that exists, and moves the files of
 * the tagged components from one repository to the other.
 */
class MockNexus3 extends MockRepositoryServer {

    static final String USERNAME = 'nexus3-deployer'
    static final String PASSWORD = 'nexus3-deployer-password'
    static final String STAGING_REPOSITORY = 'maven-staging'
    static final String RELEASE_REPOSITORY = 'maven-releases'
    static final String SNAPSHOT_REPOSITORY = 'maven-snapshots'

    private static final String API = '/service/rest/v1'

    /** Named differently from the getter below: a closure reading a property goes through the getter */
    private final Set<String> existingTags = ConcurrentHashMap.newKeySet()
    /** tag, to the components carrying it, as their directory: group path/artifactId/version */
    private final Map<String, Set<String>> tagged = new ConcurrentHashMap<>()
    private final List<String> createdTagNames = new CopyOnWriteArrayList<>()

    MockNexus3 start() {
        String authorization = basic(USERNAME, PASSWORD)
        startServer { Expectations expect ->
            GET(startsWith("${API}/tags/")) {
                header 'Authorization', authorization
                matcher(request('the tag exists') { ClientRequest request -> tagName(request) in existingTags })
                listener { ClientRequest request -> receivedRequests << "GET ${request.path}".toString() }
                responder { body(JsonOutput.toJson([name: 'tag', attributes: [:]]), 'application/json') }
            }
            GET(startsWith("${API}/tags/")) {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "GET ${request.path} (404)".toString() }
                responder { code(404) }
            }
            POST("${API}/tags") {
                header 'Authorization', authorization
                body(notNullValue(), 'application/json')
                matcher(act('POST', "${API}/tags", authorization, { true }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    String name = (new JsonSlurper().parse(request.body) as Map).name as String
                    existingTags << name
                    createdTagNames << name
                })
                responder { code(200).body(JsonOutput.toJson([name: 'tag', attributes: [:]]), 'application/json') }
            }
            DELETE(startsWith("${API}/tags/")) {
                header 'Authorization', authorization
                matcher(act('DELETE', "${API}/tags/", authorization, { true }) { ClientRequest request ->
                    receivedRequests << "DELETE ${request.path}".toString()
                    existingTags.remove(tagName(request))
                    tagged.remove(tagName(request))
                })
                responder { code(204) }
            }
            // tagging finds the component only if the tag exists and the module version was uploaded to the repository
            POST(startsWith("${API}/tags/associate/")) {
                header 'Authorization', authorization
                matcher(act('POST', "${API}/tags/associate/", authorization, { ClientRequest request ->
                    tagName(request) in existingTags && hasComponent(parameter(request, 'repository'), component(request))
                }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    tagged.computeIfAbsent(tagName(request)) { ConcurrentHashMap.newKeySet() } << component(request)
                })
                responder { body(JsonOutput.toJson([status: 200, message: 'Association successful', data: ['components associated': [[name: 'component']]]]), 'application/json') }
            }
            POST(startsWith("${API}/tags/associate/")) {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "POST ${request.path} (404)".toString() }
                responder { code(404).body(JsonOutput.toJson([status: 404, message: 'Tag or components not found']), 'application/json') }
            }
            POST(startsWith("${API}/staging/move/")) {
                header 'Authorization', authorization
                matcher(act('POST', "${API}/staging/move/", authorization, { ClientRequest request ->
                    !componentsIn(parameter(request, 'repository'), parameter(request, 'tag')).empty
                }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    String source = parameter(request, 'repository')
                    String destination = request.path.substring("${API}/staging/move/".length())
                    for (String directory : componentsIn(source, parameter(request, 'tag'))) {
                        Map<String, byte[]> from = files(root(source))
                        from.keySet().findAll { it.startsWith(directory + '/') }.each { String path ->
                            files(root(destination))[path] = from.remove(path)
                        }
                    }
                })
                responder { body(JsonOutput.toJson([status: 200, message: 'Move Successful', data: [destination: 'destination', 'components moved': [[name: 'component']]]]), 'application/json') }
            }
            POST("${API}/staging/delete") {
                header 'Authorization', authorization
                matcher(act('POST', "${API}/staging/delete", authorization, { ClientRequest request ->
                    parameter(request, 'repository') != null && !componentsIn(parameter(request, 'repository'), parameter(request, 'tag')).empty
                }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    String repository = parameter(request, 'repository')
                    for (String directory : componentsIn(repository, parameter(request, 'tag'))) {
                        files(root(repository)).keySet().removeIf { String path -> path.startsWith(directory + '/') }
                    }
                })
                responder { body(JsonOutput.toJson([status: 200, message: 'Delete Successful', data: ['components deleted': [[name: 'component']]]]), 'application/json') }
            }
            POST(startsWith("${API}/staging/")) {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "POST ${request.path} (404)".toString() }
                responder { code(404).body(JsonOutput.toJson([status: 404, message: 'No components found']), 'application/json') }
            }
            // a search by tag, answering with as many items as components carry the tag in the repository (up to three)
            (3..0).each { int count ->
                GET("${API}/search") {
                    header 'Authorization', authorization
                    matcher(request("${count} or more components carry the tag") { ClientRequest request ->
                        componentsIn(parameter(request, 'repository'), parameter(request, 'tag')).size() >= count
                    })
                    responder { body(JsonOutput.toJson([items: (0..<count).collect { [name: "component${it}"] }, continuationToken: null]), 'application/json') }
                }
            }
            [STAGING_REPOSITORY, RELEASE_REPOSITORY, SNAPSHOT_REPOSITORY].each { String repository ->
                mavenRepository(expect, root(repository), authorization)
            }
        }
        this
    }

    private static String root(String repository) {
        "/repository/${repository}"
    }

    private static String tagName(ClientRequest request) {
        request.path.substring(request.path.lastIndexOf('/') + 1)
    }

    /** The directory of the module version a tagging request names */
    private static String component(ClientRequest request) {
        "${parameter(request, 'maven.groupId')?.replace('.', '/')}/${parameter(request, 'maven.artifactId')}/${parameter(request, 'maven.baseVersion')}"
    }

    private boolean hasComponent(String repository, String directory) {
        repository != null && files(root(repository)).keySet().any { it.startsWith(directory + '/') }
    }

    /** The components carrying the tag that are in the repository */
    private List<String> componentsIn(String repository, String tag) {
        if (repository == null || tag == null) {
            return []
        }
        (tagged[tag] ?: [] as Set<String>).findAll { String directory -> hasComponent(repository, directory) }.toList()
    }

    /** The environment variables of a NEXUS3_PUBLISH build targeting this server */
    Map<String, String> getEnvironment() {
        [
                NEXUS3_PUBLISH_URL                : baseUrl,
                NEXUS3_PUBLISH_USERNAME           : USERNAME,
                NEXUS3_PUBLISH_PASSWORD           : PASSWORD,
                NEXUS3_PUBLISH_STAGING_REPOSITORY : STAGING_REPOSITORY,
                NEXUS3_PUBLISH_RELEASE_REPOSITORY : RELEASE_REPOSITORY,
                NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY: SNAPSHOT_REPOSITORY,
        ]
    }

    /** The files in the staging repository, keyed by their path below the repository root */
    Map<String, byte[]> getStagingFiles() {
        uploads(root(STAGING_REPOSITORY))
    }

    /** The files in the release repository */
    Map<String, byte[]> getReleaseFiles() {
        uploads(root(RELEASE_REPOSITORY))
    }

    /** The files in the snapshot repository */
    Map<String, byte[]> getSnapshotFiles() {
        uploads(root(SNAPSHOT_REPOSITORY))
    }

    /** The names of the tags the build created, in order */
    List<String> getCreatedTags() {
        new ArrayList<String>(createdTagNames)
    }

    /** The tags that exist */
    Set<String> getTags() {
        new TreeSet<String>(existingTags)
    }
}
