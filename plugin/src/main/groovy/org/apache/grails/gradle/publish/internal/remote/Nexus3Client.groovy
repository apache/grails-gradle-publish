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
package org.apache.grails.gradle.publish.internal.remote

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.CompileDynamic
import groovy.transform.CompileStatic
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpResult
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import java.time.Duration

/**
 * The staging REST API of Sonatype Nexus Repository 3 (licensed editions): the components of a release are tagged,
 * and promoted by moving everything with that tag from the hosted repository they were uploaded to into another
 * hosted repository, or discarded by deleting everything with that tag.
 *
 * See https://help.sonatype.com/en/staging.html and https://help.sonatype.com/en/tagging.html
 */
@CompileStatic
class Nexus3Client {

    private static final Logger LOG = Logging.getLogger(Nexus3Client)
    private static final Map<String, String> ACCEPT_JSON = ['Accept': 'application/json'].asImmutable() as Map<String, String>

    private final HttpTransport transport
    private final String baseUrl
    private final HttpCredentials credentials

    /**
     * @param baseUrl the root of the Nexus server, e.g. {@code https://nexus.example.com/}
     */
    Nexus3Client(HttpTransport transport, String baseUrl, HttpCredentials credentials) {
        this.transport = transport
        this.baseUrl = RemoteUris.directory(baseUrl)
        this.credentials = credentials
    }

    /** The URL the files of a hosted repository are uploaded to, with a trailing slash */
    String repositoryUrl(String repository) {
        "${baseUrl}repository/${RemoteUris.encodeSegment(repository)}/"
    }

    /** Whether a tag of that name exists */
    boolean tagExists(String tag) {
        HttpResult result = transport.get(uri("v1/tags/${RemoteUris.encodeSegment(tag)}"), credentials, ACCEPT_JSON)
        if (result.status == 404) {
            return false
        }
        result.requireStatus("read the Nexus tag ${tag}", 200)
        true
    }

    /** Creates a tag; the attributes are stored with it and shown by Nexus */
    void createTag(String tag, Map<String, String> attributes) {
        String body = JsonOutput.toJson([name: tag, attributes: attributes ?: [:]])
        HttpResult result = transport.postJson(uri('v1/tags'), credentials, body, false)
        result.requireStatus("create the Nexus tag ${tag}", 200, 201, 204)
    }

    /** Deletes a tag (not the components carrying it) */
    void deleteTag(String tag) {
        HttpResult result = transport.delete(uri("v1/tags/${RemoteUris.encodeSegment(tag)}"), credentials)
        if (result.status != 404) {
            result.requireStatus("delete the Nexus tag ${tag}", 200, 204)
        }
    }

    /**
     * Tags the versions of a Maven module in a repository. Nexus finds the components through its search index, which
     * lags behind an upload, so the request is repeated until the components are found.
     *
     * @return how many components were tagged
     * @throws HttpFailureException if Nexus finds no such components in time
     */
    int associate(String tag, String repository, String groupId, String artifactId, String version, Duration timeout, Duration pollInterval) {
        Map<String, String> query = [repository: repository, format: 'maven2', 'maven.groupId': groupId, 'maven.artifactId': artifactId,
                                     'maven.baseVersion': version, wait: 'true'] as Map<String, String>
        URI uri = uri("v1/tags/associate/${RemoteUris.encodeSegment(tag)}?${RemoteUris.query(query)}")
        long deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            // repeating the request only tags the same components again
            HttpResult result = transport.postJson(uri, credentials, '', true)
            if (result.status == 200) {
                int count = componentCount(result, 'components associated')
                if (count > 0) {
                    return count
                }
            } else if (result.status != 404) {
                result.requireStatus("tag ${groupId}:${artifactId}:${version} in the Nexus repository ${repository} with ${tag}", 200)
            }
            if (System.nanoTime() >= deadline) {
                throw new HttpFailureException("Nexus did not find ${groupId}:${artifactId}:${version} in the repository ${repository} to tag it with " +
                        "${tag} within ${timeout.toSeconds()}s of uploading it: ${result.describe()}", result.status)
            }
            LOG.info('Nexus has not indexed {}:{}:{} in {} yet, waiting', groupId, artifactId, version, repository)
            sleep(pollInterval)
        }
    }

    /**
     * Moves every component of the source repository carrying the tag into the destination repository.
     *
     * @return how many components were moved
     */
    int move(String tag, String sourceRepository, String destinationRepository) {
        URI uri = uri("v1/staging/move/${RemoteUris.encodeSegment(destinationRepository)}?" +
                RemoteUris.query([repository: sourceRepository, tag: tag] as Map<String, String>))
        HttpResult result = transport.postJson(uri, credentials, '', false)
        if (result.status == 404) {
            throw new HttpFailureException("Nexus found nothing tagged ${tag} in the repository ${sourceRepository} to move to ${destinationRepository}. " +
                    "It may have been released or dropped already. ${result.describe()}", 404)
        }
        result.requireStatus("move the components tagged ${tag} from ${sourceRepository} to ${destinationRepository}", 200)
        componentCount(result, 'components moved')
    }

    /**
     * Deletes every component of the repository carrying the tag. The repository is always given: without it Nexus
     * deletes the tagged components from every repository, released ones included.
     *
     * @return how many components were deleted; 0 if there were none
     */
    int delete(String tag, String repository) {
        URI uri = uri("v1/staging/delete?${RemoteUris.query([repository: repository, tag: tag] as Map<String, String>)}")
        HttpResult result = transport.postJson(uri, credentials, '', false)
        if (result.status == 404) {
            return 0
        }
        result.requireStatus("delete the components tagged ${tag} from ${repository}", 200)
        componentCount(result, 'components deleted')
    }

    /** How many components of the repository carry the tag */
    int count(String tag, String repository) {
        int total = 0
        String continuation = null
        while (true) {
            Map<String, String> query = [repository: repository, tag: tag] as Map<String, String>
            if (continuation) {
                query.continuationToken = continuation
            }
            HttpResult result = transport.get(uri("v1/search?${RemoteUris.query(query)}"), credentials, ACCEPT_JSON)
            result.requireStatus("search the Nexus repository ${repository} for the tag ${tag}", 200)
            Map page = parse(result)
            total += page.items instanceof List ? (page.items as List).size() : 0
            continuation = page.continuationToken as String
            if (!continuation) {
                return total
            }
        }
    }

    private URI uri(String path) {
        URI.create("${baseUrl}service/rest/${path}")
    }

    private static Map parse(HttpResult result) {
        Object parsed
        try {
            parsed = new JsonSlurper().parseText(result.text ?: '{}')
        } catch (Exception e) {
            throw new HttpFailureException("Nexus returned a response that is not JSON: ${result.describe()}", result.status, e)
        }
        parsed instanceof Map ? parsed as Map : [:]
    }

    /** The staging responses list what they acted on under data, e.g. {@code "components moved": [...]} */
    @CompileDynamic
    private static int componentCount(HttpResult result, String key) {
        Map parsed = parse(result)
        Object components = parsed.data instanceof Map ? parsed.data[key] : null
        components instanceof Collection ? components.size() : 0
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis())
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new HttpFailureException('Interrupted while waiting for Nexus', -1, e)
        }
    }
}
