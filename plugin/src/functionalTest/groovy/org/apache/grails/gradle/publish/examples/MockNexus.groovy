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

import java.util.concurrent.CopyOnWriteArrayList

import static org.hamcrest.Matchers.notNullValue

/**
 * A local Nexus endpoint implementing the parts of the Sonatype Nexus Repository Manager 2 staging REST API the
 * plugin talks to (profiles, start / close / release / drop a staging repository, read its state) plus the upload
 * endpoints of the staging repository, a snapshot repository and a plain Maven repository. Every request must
 * carry the configured basic auth credentials.
 *
 * The staging repository moves through {@code open}, {@code closed}, {@code released} and {@code dropped} as the
 * build calls the transition endpoints, and refuses transitions its state does not allow, like Nexus does.
 */
class MockNexus extends MockRepositoryServer {

    static final String USERNAME = 'nexus-deployer'
    static final String PASSWORD = 'nexus-deployer-password'
    static final String STAGING_PROFILE_ID = '1a2b3c4d5e6f7'
    static final String STAGING_PROFILE_NAME = 'org.grails.example'
    static final String STAGING_REPOSITORY_ID = 'orggrailsexample-1001'

    private static final String API = '/service/local'
    private static final String SNAPSHOTS = '/content/repositories/snapshots'
    private static final String MAVEN = '/repository/maven'
    private static final String STAGING = "${API}/staging/deployByRepositoryId/${STAGING_REPOSITORY_ID}"

    /** The description the build is expected to use for its staging repository (NEXUS_PUBLISH_DESCRIPTION) */
    final String repositoryDescription

    /** not created, open, closed, released or dropped */
    private volatile String state = 'not created'
    private final List<String> createdDescriptions = new CopyOnWriteArrayList<>()
    private boolean anonymousMaven
    /** Set to make closing the staging repository fail its rules with this message */
    volatile String closeFailure

    MockNexus(String repositoryDescription) {
        this.repositoryDescription = repositoryDescription
    }

    MockNexus start() {
        String authorization = basic(USERNAME, PASSWORD)
        startServer { Expectations expect ->
            GET("${API}/staging/profiles") {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "GET ${request.path}".toString() }
                responder { body(JsonOutput.toJson([data: [[id: STAGING_PROFILE_ID, name: STAGING_PROFILE_NAME]]]), 'application/json') }
            }
            POST("${API}/staging/profiles/${STAGING_PROFILE_ID}/start") {
                header 'Authorization', authorization
                body(notNullValue(), 'application/json')
                matcher(act('POST', "${API}/staging/profiles/", authorization, { state == 'not created' }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    createdDescriptions << ((new JsonSlurper().parse(request.body) as Map).data as Map).description as String
                    state = 'open'
                })
                responder { code(201).body(JsonOutput.toJson([data: [stagedRepositoryId: STAGING_REPOSITORY_ID]]), 'application/json') }
            }
            transition(expect, authorization, 'close', 'open') { state = closeFailure ? 'open' : 'closed' }
            transition(expect, authorization, 'promote', 'closed') { state = 'released' }
            transition(expect, authorization, 'drop', 'open') { state = 'dropped' }
            transition(expect, authorization, 'drop', 'closed') { state = 'dropped' }
            // a transition the state does not allow, as Nexus answers it
            POST(org.hamcrest.Matchers.startsWith("${API}/staging/bulk/")) {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "POST ${request.path} (refused: ${state})".toString() }
                responder {
                    code(400).body(JsonOutput.toJson([errors: [[id: '*', msg: "Unhandled: Repository: ${STAGING_REPOSITORY_ID} has invalid state"]]]), 'application/json')
                }
            }
            ['open', 'closed', 'released'].each { String repositoryState ->
                Map repository = [repositoryId: STAGING_REPOSITORY_ID, profileId: STAGING_PROFILE_ID, type: repositoryState, transitioning: false, description: repositoryDescription]
                GET("${API}/staging/repository/${STAGING_REPOSITORY_ID}") {
                    header 'Authorization', authorization
                    matcher(when("the staging repository is ${repositoryState}") { state == repositoryState })
                    listener { ClientRequest request -> receivedRequests << "GET ${request.path}".toString() }
                    responder { body(JsonOutput.toJson(repository), 'application/json') }
                }
                GET("${API}/staging/profile_repositories/${STAGING_PROFILE_ID}") {
                    header 'Authorization', authorization
                    matcher(when("the staging repository is ${repositoryState}") { state == repositoryState })
                    responder { body(JsonOutput.toJson([data: [repository]]), 'application/json') }
                }
            }
            // before a repository is created, and once it is dropped, there is none
            GET("${API}/staging/repository/${STAGING_REPOSITORY_ID}") {
                header 'Authorization', authorization
                listener { ClientRequest request -> receivedRequests << "GET ${request.path} (404)".toString() }
                responder { code(404) }
            }
            GET("${API}/staging/profile_repositories/${STAGING_PROFILE_ID}") {
                header 'Authorization', authorization
                responder { body(JsonOutput.toJson([data: []]), 'application/json') }
            }
            GET("${API}/staging/repository/${STAGING_REPOSITORY_ID}/activity") {
                header 'Authorization', authorization
                matcher(when('closing failed') { closeFailure != null })
                responder {
                    body(JsonOutput.toJson([[name: 'close', events: [[name: 'ruleFailed', severity: 1,
                                                                     properties: [[name: 'failureMessage', value: 'the staging rules failed']]]]]]), 'application/json')
                }
            }
            // files are only accepted while the staging repository is open
            PUT(org.hamcrest.Matchers.startsWith(STAGING + '/')) {
                header 'Authorization', authorization
                matcher(when('the staging repository is not open') { state != 'open' })
                listener { ClientRequest request -> receivedRequests << "PUT ${request.path} (refused: ${state})".toString() }
                responder { code(400).body('the staging repository is not open', 'text/plain') }
            }
            mavenRepository(expect, STAGING, authorization)
            mavenRepository(expect, SNAPSHOTS, authorization)
            mavenRepository(expect, MAVEN, authorization)
            // only matches requests without credentials once anonymous publishing is allowed
            PUT(org.hamcrest.Matchers.startsWith(MAVEN + '/')) {
                matcher(when('anonymous publishing is allowed') { anonymousMaven })
                body(notNullValue(), 'application/octet-stream')
                matcher(act('PUT', MAVEN + '/', null, { true }) { ClientRequest request ->
                    anonymousUploads[request.path.substring(MAVEN.length() + 1)] = request.body
                })
                responder { code(201) }
            }
            GET(org.hamcrest.Matchers.startsWith(MAVEN + '/')) {
                matcher(when('anonymous publishing is allowed') { anonymousMaven })
                responder { code(404) }
            }
        }
        this
    }

    private final Map<String, byte[]> anonymousUploads = new java.util.concurrent.ConcurrentHashMap<>()

    private void transition(Expectations expect, String authorization, String action, String fromState, Closure change) {
        expect.POST("${API}/staging/bulk/${action}") {
            header 'Authorization', authorization
            body(notNullValue(), 'application/json')
            matcher(act('POST', "${API}/staging/bulk/${action}", authorization, { state == fromState }) { ClientRequest request ->
                receivedRequests << "POST ${request.path}".toString()
                Map data = (new JsonSlurper().parse(request.body) as Map).data as Map
                assert data.stagedRepositoryIds == [STAGING_REPOSITORY_ID]
                change.call()
            })
            responder { code(201) }
        }
    }

    /** The value for NEXUS_PUBLISH_URL (the staging API root) */
    String getNexusUrl() {
        "${baseUrl}${API}/"
    }

    /** The value for NEXUS_PUBLISH_SNAPSHOT_URL */
    String getSnapshotRepositoryUrl() {
        "${baseUrl}${SNAPSHOTS}/"
    }

    /** The value for MAVEN_PUBLISH_URL: a plain Maven repository served by this server */
    String getMavenRepositoryUrl() {
        "${baseUrl}${MAVEN}/"
    }

    /** The environment variables of a MAVEN_PUBLISH build targeting this server */
    Map<String, String> getMavenEnvironment() {
        [
                MAVEN_PUBLISH_URL     : mavenRepositoryUrl,
                MAVEN_PUBLISH_USERNAME: USERNAME,
                MAVEN_PUBLISH_PASSWORD: PASSWORD,
        ]
    }

    /** The files uploaded to the plain Maven repository, keyed by their path below the repository root */
    Map<String, byte[]> getMavenUploads() {
        Map<String, byte[]> all = uploads(MAVEN)
        all.putAll(anonymousUploads)
        all
    }

    /** Also accepts requests without credentials at the plain Maven repository, leaving Nexus authentication intact */
    void allowAnonymousMavenPublishing() {
        anonymousMaven = true
    }

    /** The environment variables of a NEXUS_PUBLISH build targeting this server */
    Map<String, String> getEnvironment() {
        [
                NEXUS_PUBLISH_URL               : nexusUrl,
                NEXUS_PUBLISH_SNAPSHOT_URL      : snapshotRepositoryUrl,
                NEXUS_PUBLISH_USERNAME          : USERNAME,
                NEXUS_PUBLISH_PASSWORD          : PASSWORD,
                NEXUS_PUBLISH_STAGING_PROFILE_ID: STAGING_PROFILE_ID,
                NEXUS_PUBLISH_DESCRIPTION       : repositoryDescription,
        ]
    }

    /** The NEXUS_PUBLISH environment for a build that reaches this server through another host name, e.g. from a container */
    Map<String, String> environmentFor(String hostName) {
        environment.collectEntries { String name, String value ->
            [(name): value.replace(baseUrl, "https://${hostName}:${port}")]
        } as Map<String, String>
    }

    /** The files uploaded to the staging repository, keyed by their path below the repository root */
    Map<String, byte[]> getStagingUploads() {
        uploads(STAGING)
    }

    /** The files uploaded to the snapshot repository, keyed by their path below the repository root */
    Map<String, byte[]> getSnapshotUploads() {
        uploads(SNAPSHOTS)
    }

    /** The descriptions sent when staging repositories were created */
    List<String> getCreatedStagingRepositoryDescriptions() {
        new ArrayList<String>(createdDescriptions)
    }

    /** The current state of the staging repository as the build left it: not created, open, closed, released or dropped */
    String getStagingRepositoryState() {
        state
    }
}
