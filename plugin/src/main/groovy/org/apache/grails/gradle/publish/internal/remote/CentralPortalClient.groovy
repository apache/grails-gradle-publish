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

import groovy.json.JsonSlurper
import groovy.transform.CompileDynamic
import groovy.transform.CompileStatic
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpResult
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Duration
import java.util.function.Supplier

/**
 * The Publisher API of the Maven Central Portal ({@code https://central.sonatype.com}): a release is uploaded as one
 * zip bundle (a deployment), validated by the Portal, and then either published or dropped.
 *
 * See https://central.sonatype.org/publish/publish-portal-api/
 */
@CompileStatic
class CentralPortalClient {

    private static final Logger LOG = Logging.getLogger(CentralPortalClient)

    /** The deployment is published by an explicit request once it is validated */
    static final String USER_MANAGED = 'USER_MANAGED'
    /** The Portal publishes the deployment by itself as soon as it is validated */
    static final String AUTOMATIC = 'AUTOMATIC'

    private final HttpTransport transport
    private final String baseUrl
    private final HttpCredentials credentials

    /**
     * @param baseUrl the Portal's root, e.g. {@code https://central.sonatype.com}
     */
    CentralPortalClient(HttpTransport transport, String baseUrl, HttpCredentials credentials) {
        this.transport = transport
        this.baseUrl = RemoteUris.directory(baseUrl)
        this.credentials = credentials
    }

    /**
     * Uploads a bundle and returns the id of the deployment the Portal created for it. The upload is not repeated on
     * failure: a second upload would create a second deployment.
     */
    String upload(Path bundle, String name, String publishingType) {
        String boundary = "grails-publish-${UUID.randomUUID()}"
        String query = RemoteUris.query([name: name, publishingType: publishingType] as Map<String, String>)
        URI uri = URI.create("${baseUrl}api/v1/publisher/upload" + (query ? "?${query}" : ''))
        byte[] head = ("--${boundary}\r\n" +
                "Content-Disposition: form-data; name=\"bundle\"; filename=\"${bundle.fileName}\"\r\n" +
                'Content-Type: application/octet-stream\r\n\r\n').getBytes(StandardCharsets.UTF_8)
        byte[] tail = "\r\n--${boundary}--\r\n".getBytes(StandardCharsets.UTF_8)
        Supplier<HttpRequest.BodyPublisher> body = {
            HttpRequest.BodyPublishers.concat(
                    HttpRequest.BodyPublishers.ofByteArray(head),
                    HttpRequest.BodyPublishers.ofFile(bundle),
                    HttpRequest.BodyPublishers.ofByteArray(tail))
        } as Supplier<HttpRequest.BodyPublisher>
        HttpResult result = transport.execute('POST', uri, credentials,
                ['Content-Type': "multipart/form-data; boundary=${boundary}" as String] as Map<String, String>, body, false)
        result.requireStatus('upload the bundle to Maven Central', 200, 201)
        String deploymentId = result.text.trim()
        if (!deploymentId) {
            throw new HttpFailureException("Maven Central did not return a deployment id: ${result.describe()}", result.status)
        }
        deploymentId
    }

    /** The current state of a deployment */
    CentralDeployment status(String deploymentId) {
        // a POST by the API's definition, but it only reads, so it is safe to repeat
        HttpResult result = transport.postJson(deploymentUri('status', deploymentId), credentials, '', true)
        if (result.status == 404) {
            throw new HttpFailureException("Maven Central knows no deployment with the id ${deploymentId} (it may have been dropped)", 404)
        }
        result.requireStatus("read the state of the Maven Central deployment ${deploymentId}", 200)
        toDeployment(deploymentId, result)
    }

    /** Publishes a validated deployment to Maven Central. This cannot be undone. */
    void publish(String deploymentId) {
        HttpResult result = transport.postJson(URI.create("${baseUrl}api/v1/publisher/deployment/${RemoteUris.encodeSegment(deploymentId)}"), credentials, '', false)
        result.requireStatus("publish the Maven Central deployment ${deploymentId}", 200, 204)
    }

    /** Drops a deployment that has not been published; the Portal allows it once validated, or failed */
    void drop(String deploymentId) {
        HttpResult result = transport.delete(URI.create("${baseUrl}api/v1/publisher/deployment/${RemoteUris.encodeSegment(deploymentId)}"), credentials)
        result.requireStatus("drop the Maven Central deployment ${deploymentId}", 200, 204)
    }

    /**
     * Polls until the deployment reaches one of the wanted states.
     *
     * @throws HttpFailureException if it fails validation, or does not get there in time
     */
    CentralDeployment awaitState(String deploymentId, Collection<String> wantedStates, Duration timeout, Duration pollInterval) {
        long deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            CentralDeployment deployment = status(deploymentId)
            if (deployment.deploymentState in wantedStates) {
                return deployment
            }
            if (deployment.deploymentState == CentralDeployment.FAILED) {
                throw new HttpFailureException("Maven Central rejected the deployment ${deploymentId}." +
                        (deployment.errors ? " It reported:\n  - ${deployment.errors.join('\n  - ')}" : ''), -1)
            }
            if (System.nanoTime() >= deadline) {
                throw new HttpFailureException("Timed out after ${timeout.toSeconds()}s waiting for the Maven Central deployment " +
                        "${deploymentId} to become ${wantedStates.join(' or ')}; it is still ${deployment.deploymentState}", -1)
            }
            LOG.info('Maven Central deployment {} is {}, waiting', deploymentId, deployment.deploymentState)
            try {
                Thread.sleep(pollInterval.toMillis())
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt()
                throw new HttpFailureException('Interrupted while waiting for Maven Central', -1, e)
            }
        }
    }

    private URI deploymentUri(String action, String deploymentId) {
        URI.create("${baseUrl}api/v1/publisher/${action}?${RemoteUris.query([id: deploymentId] as Map<String, String>)}")
    }

    @CompileDynamic
    private static CentralDeployment toDeployment(String deploymentId, HttpResult result) {
        Object parsed
        try {
            parsed = new JsonSlurper().parseText(result.text)
        } catch (Exception e) {
            throw new HttpFailureException("Maven Central returned a response that is not JSON: ${result.describe()}", result.status, e)
        }
        if (!(parsed instanceof Map)) {
            throw new HttpFailureException("Maven Central returned an unexpected response: ${result.describe()}", result.status)
        }
        List<String> errors = []
        flattenErrors(null, parsed.errors, errors)
        new CentralDeployment(
                deploymentId: (parsed.deploymentId ?: deploymentId) as String,
                deploymentName: parsed.deploymentName as String,
                deploymentState: parsed.deploymentState as String,
                purls: parsed.purls instanceof List ? parsed.purls.collect { it as String } : [],
                errors: errors)
    }

    /** The errors of a failed deployment are a map of component to messages; other shapes are flattened as well */
    @CompileDynamic
    private static void flattenErrors(String context, Object node, List<String> errors) {
        if (node instanceof Map) {
            node.each { key, value -> flattenErrors(context ? "${context} / ${key}" : key.toString(), value, errors) }
        } else if (node instanceof Collection) {
            node.each { flattenErrors(context, it, errors) }
        } else if (node != null) {
            errors << (context ? "${context}: ${node}" : node.toString())
        }
    }
}
