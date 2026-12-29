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
 * The staging REST API of Sonatype Nexus Repository Manager 2 (Nexus Pro), as served for example by
 * {@code https://repository.apache.org/service/local/}, and, in part, by the compatibility service in front of
 * Maven Central ({@code https://ossrh-staging-api.central.sonatype.com/service/local/}).
 *
 * A release is uploaded into a staging repository, which is created (started), closed once complete, and then
 * either released (promoted) or dropped.
 */
@CompileStatic
class NexusStagingClient {

    private static final Logger LOG = Logging.getLogger(NexusStagingClient)

    private final HttpTransport transport
    private final String baseUrl
    private final HttpCredentials credentials

    /**
     * @param baseUrl the root of the REST API, ending in {@code /service/local/}
     */
    NexusStagingClient(HttpTransport transport, String baseUrl, HttpCredentials credentials) {
        this.transport = transport
        this.baseUrl = RemoteUris.directory(baseUrl)
        this.credentials = credentials
    }

    /** The staging profiles the user may deploy to */
    List<StagingProfile> profiles() {
        HttpResult result = transport.get(uri('staging/profiles'), credentials, ACCEPT_JSON)
        result.requireStatus('list the Nexus staging profiles', 200)
        dataList(result).collect { Map profile ->
            new StagingProfile(id: profile.id as String, name: profile.name as String)
        }
    }

    /**
     * Picks the staging profile for the group ids being published: the profile whose name is the longest prefix of
     * all of them, the way Nexus itself matches a deployment to a profile.
     */
    StagingProfile findProfile(Collection<String> groupIds) {
        List<StagingProfile> all = profiles()
        List<StagingProfile> matching = all.findAll { StagingProfile profile ->
            groupIds.every { String groupId -> groupId == profile.name || groupId.startsWith(profile.name + '.') }
        }
        if (!matching) {
            throw new HttpFailureException("No Nexus staging profile matches the group id${groupIds.size() == 1 ? '' : 's'} " +
                    "${groupIds.join(', ')}. The profiles available to this user are: ${all ? all.join(', ') : '(none)'}. " +
                    'Set NEXUS_PUBLISH_STAGING_PROFILE_ID (or the property nexusPublishStagingProfileId) to choose one.')
        }
        matching.max { StagingProfile profile -> profile.name.length() }
    }

    /** Creates a staging repository and returns its id */
    String start(String profileId, String description) {
        String body = JsonOutput.toJson([data: [description: description ?: '']])
        HttpResult result = transport.postJson(uri("staging/profiles/${RemoteUris.encodeSegment(profileId)}/start"), credentials, body, false)
        result.requireStatus("create a Nexus staging repository for profile ${profileId}", 200, 201)
        String repositoryId = stagedRepositoryId(result)
        if (!repositoryId) {
            throw new HttpFailureException("Nexus did not return the id of the staging repository it created: ${result.describe()}", result.status)
        }
        repositoryId
    }

    /** The URL the files of a staging repository are uploaded to, with a trailing slash */
    String deployUrl(String repositoryId) {
        "${baseUrl}staging/deployByRepositoryId/${RemoteUris.encodeSegment(repositoryId)}/"
    }

    /** Asks Nexus to close the repository, which starts its validation rules; see {@link #awaitState} */
    void close(String repositoryId, String description) {
        transition('close', repositoryId, description, false)
    }

    /** Asks Nexus to release (promote) a closed repository; it is dropped once released */
    void release(String repositoryId, String description) {
        transition('promote', repositoryId, description, true)
    }

    /** Asks Nexus to drop the repository and everything in it */
    void drop(String repositoryId, String description) {
        transition('drop', repositoryId, description, false)
    }

    private void transition(String action, String repositoryId, String description, boolean autoDrop) {
        Map<String, Object> data = [stagedRepositoryIds: [repositoryId], description: description ?: ''] as Map<String, Object>
        if (autoDrop) {
            data.autoDropAfterRelease = true
        }
        HttpResult result = transport.postJson(uri("staging/bulk/${action}"), credentials, JsonOutput.toJson([data: data]), false)
        result.requireStatus("${action} the Nexus staging repository ${repositoryId}", 200, 201, 204)
    }

    /** The repository, or null if there is none with that id (for example because it was dropped) */
    StagingRepository repository(String repositoryId) {
        HttpResult result = transport.get(uri("staging/repository/${RemoteUris.encodeSegment(repositoryId)}"), credentials, ACCEPT_JSON)
        if (result.status == 404) {
            return null
        }
        result.requireStatus("read the Nexus staging repository ${repositoryId}", 200)
        toRepository(parse(result) as Map)
    }

    /** The staging repositories of a profile, in any state */
    List<StagingRepository> repositories(String profileId) {
        HttpResult result = transport.get(uri("staging/profile_repositories/${RemoteUris.encodeSegment(profileId)}"), credentials, ACCEPT_JSON)
        result.requireStatus("list the Nexus staging repositories of profile ${profileId}", 200)
        dataList(result).collect { Map repository -> toRepository(repository) }
    }

    /**
     * Waits until Nexus has finished its current transition and the repository is in the wanted state.
     *
     * @param goneIsFine whether the repository no longer existing counts as success (a released repository is dropped)
     * @throws HttpFailureException if the transition finished in another state (the validation rules failed), or
     * did not finish in time
     */
    StagingRepository awaitState(String repositoryId, String wantedState, Duration timeout, Duration pollInterval, boolean goneIsFine = false) {
        long deadline = System.nanoTime() + timeout.toNanos()
        StagingRepository current = null
        while (true) {
            current = repository(repositoryId)
            if (current == null) {
                if (goneIsFine) {
                    return null
                }
                throw new HttpFailureException("The Nexus staging repository ${repositoryId} no longer exists", 404)
            }
            if (!current.transitioning) {
                if (current.type == wantedState) {
                    return current
                }
                List<String> errors = activityErrors(repositoryId)
                throw new HttpFailureException("The Nexus staging repository ${repositoryId} is `${current.type}` instead of `${wantedState}`." +
                        (errors ? " Nexus reported:\n  - ${errors.join('\n  - ')}" : ''), -1)
            }
            if (System.nanoTime() >= deadline) {
                throw new HttpFailureException("Timed out after ${timeout.toSeconds()}s waiting for the Nexus staging repository " +
                        "${repositoryId} to become `${wantedState}`; it is still `${current.type}` and transitioning", -1)
            }
            LOG.info('Staging repository {} is {} and transitioning, waiting', repositoryId, current.type)
            sleep(pollInterval)
        }
    }

    /**
     * The failures Nexus recorded for the repository, e.g. the validation rules that rejected it when it was closed.
     * Best effort: an empty list if the activity cannot be read.
     */
    List<String> activityErrors(String repositoryId) {
        try {
            HttpResult result = transport.get(uri("staging/repository/${RemoteUris.encodeSegment(repositoryId)}/activity"), credentials, ACCEPT_JSON)
            if (!result.successful) {
                return []
            }
            List<String> errors = []
            collectErrors(parse(result), errors)
            return errors.unique()
        } catch (Exception e) {
            LOG.debug('Could not read the activity of staging repository {}', repositoryId, e)
            return []
        }
    }

    /** Walks the activity document for events of severity ERROR, or named ruleFailed, and collects their messages */
    @CompileDynamic
    private static void collectErrors(Object node, List<String> errors) {
        if (node instanceof Map) {
            boolean failed = node.severity == 1 || 'ERROR'.equalsIgnoreCase(node.severity?.toString()) || node.name == 'ruleFailed'
            if (failed) {
                String message = node.properties instanceof List ?
                        node.properties.find { it instanceof Map && it.name == 'failureMessage' }?.value : null
                errors << (message ?: node.message ?: node.name ?: 'unknown failure').toString()
            }
            node.values().each { collectErrors(it, errors) }
        } else if (node instanceof List) {
            node.each { collectErrors(it, errors) }
        }
    }

    private static final Map<String, String> ACCEPT_JSON = ['Accept': 'application/json'].asImmutable() as Map<String, String>

    private URI uri(String path) {
        URI.create(baseUrl + path)
    }

    private static Object parse(HttpResult result) {
        try {
            return new JsonSlurper().parseText(result.text)
        } catch (Exception e) {
            throw new HttpFailureException("Nexus returned a response that is not JSON: ${result.describe()}", result.status, e)
        }
    }

    @CompileDynamic
    private static List<Map> dataList(HttpResult result) {
        Object parsed = parse(result)
        Object data = parsed instanceof Map ? parsed.data : null
        data instanceof List ? (data.findAll { it instanceof Map } as List<Map>) : []
    }

    @CompileDynamic
    private static String stagedRepositoryId(HttpResult result) {
        Object parsed = parse(result)
        parsed instanceof Map && parsed.data instanceof Map ? parsed.data.stagedRepositoryId as String : null
    }

    private static StagingRepository toRepository(Map repository) {
        new StagingRepository(
                repositoryId: repository.repositoryId as String,
                profileId: repository.profileId as String,
                type: repository.type as String,
                transitioning: repository.transitioning as boolean,
                description: repository.description as String)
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
