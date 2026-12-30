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
import io.github.cjstehno.ersatz.cfg.Expectations
import io.github.cjstehno.ersatz.server.ClientRequest

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

import static org.hamcrest.Matchers.notNullValue

/**
 * A local endpoint implementing the Publisher API of the Maven Central Portal (upload a bundle, read the state of
 * the deployment, publish it, drop it) and its snapshot repository. API requests must carry the user token as a
 * bearer token; the snapshot repository takes it as basic auth.
 *
 * A deployment is validated over a few status requests, like the Portal does in the background, and then follows
 * the Portal's rules: only a validated deployment is published, and only a validated or failed one is dropped.
 */
class MockCentral extends MockRepositoryServer {

    static final String USERNAME = 'central-token-name'
    static final String PASSWORD = 'central-token-password'
    static final String DEPLOYMENT_ID = '28570f16-da32-4c14-bd2e-c1acc0782365'

    private static final String API = '/api/v1/publisher'
    private static final String SNAPSHOTS = '/repository/maven-snapshots'

    /** not created, PENDING, VALIDATING, VALIDATED, PUBLISHING, PUBLISHED, FAILED or dropped */
    private volatile String state = 'not created'
    private final AtomicInteger statusRequests = new AtomicInteger()
    private final List<byte[]> bundles = new CopyOnWriteArrayList<>()
    /** Named differently from the getter below: a closure reading a property goes through the getter */
    private final List<Map<String, String>> uploadRequests = new CopyOnWriteArrayList<>()
    /** Set before the server is started to make the deployment fail validation with these errors, by component */
    Map<String, List<String>> validationErrors

    MockCentral start() {
        String token = 'Bearer ' + "${USERNAME}:${PASSWORD}".bytes.encodeBase64()
        startServer { Expectations expect ->
            POST("${API}/upload") {
                header 'Authorization', token
                body(notNullValue(), 'multipart/form-data')
                matcher(act('POST', "${API}/upload", token, { state == 'not created' }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    bundles << bundleOf(request.body)
                    uploadRequests << [name: parameter(request, 'name'), publishingType: parameter(request, 'publishingType')]
                    state = 'PENDING'
                })
                responder { code(201).body(DEPLOYMENT_ID, 'text/plain') }
            }
            // each state request moves the deployment on, the way the Portal validates in the background
            ['PENDING', 'VALIDATING', 'VALIDATED', 'PUBLISHING', 'PUBLISHED', 'FAILED'].each { String deploymentState ->
                POST("${API}/status") {
                    header 'Authorization', token
                    query 'id', DEPLOYMENT_ID
                    matcher(act('POST', "${API}/status", token, { state == deploymentState }) { ClientRequest request ->
                        receivedRequests << "POST ${request.path} (${deploymentState})".toString()
                        advance(deploymentState)
                    })
                    responder {
                        body(JsonOutput.toJson([deploymentId: DEPLOYMENT_ID, deploymentName: 'deployment', deploymentState: deploymentState, purls: []] +
                                (deploymentState == 'FAILED' ? [errors: validationErrors ?: [:]] : [:])), 'application/json')
                    }
                }
            }
            POST("${API}/status") {
                header 'Authorization', token
                responder { code(404) }
            }
            POST("${API}/deployment/${DEPLOYMENT_ID}") {
                header 'Authorization', token
                matcher(act('POST', "${API}/deployment/", token, { state == 'VALIDATED' }) { ClientRequest request ->
                    receivedRequests << "POST ${request.path}".toString()
                    state = 'PUBLISHING'
                })
                responder { code(204) }
            }
            DELETE("${API}/deployment/${DEPLOYMENT_ID}") {
                header 'Authorization', token
                matcher(act('DELETE', "${API}/deployment/", token, { state in ['VALIDATED', 'FAILED'] }) { ClientRequest request ->
                    receivedRequests << "DELETE ${request.path}".toString()
                    state = 'dropped'
                })
                responder { code(204) }
            }
            // publishing or dropping in any other state, as the Portal answers it
            ANY("${API}/deployment/${DEPLOYMENT_ID}") {
                header 'Authorization', token
                listener { ClientRequest request -> receivedRequests << "${request.method.value} ${request.path} (refused: ${state})".toString() }
                responder { code(400).body('The deployment is not in a state that allows this', 'text/plain') }
            }
            mavenRepository(expect, SNAPSHOTS, basic(USERNAME, PASSWORD))
        }
        this
    }

    private void advance(String from) {
        switch (from) {
            case 'PENDING':
                state = 'VALIDATING'
                break
            case 'VALIDATING':
                state = validationErrors ? 'FAILED' : (uploadRequests.last().publishingType == 'AUTOMATIC' ? 'PUBLISHING' : 'VALIDATED')
                break
            case 'PUBLISHING':
                state = 'PUBLISHED'
                break
        }
    }

    /** The zip inside the multipart body of an upload */
    private static byte[] bundleOf(byte[] multipart) {
        String text = new String(multipart, 'ISO-8859-1')
        int start = text.indexOf('\r\n\r\n') + 4
        int end = text.lastIndexOf('\r\n--')
        Arrays.copyOfRange(multipart, start, end)
    }

    /** The value for CENTRAL_PUBLISH_URL */
    String getCentralUrl() {
        baseUrl
    }

    /** The value for CENTRAL_PUBLISH_SNAPSHOT_URL */
    String getSnapshotRepositoryUrl() {
        "${baseUrl}${SNAPSHOTS}/"
    }

    /** The environment variables of a CENTRAL_PUBLISH build targeting this server instead of Maven Central */
    Map<String, String> getEnvironment() {
        [
                CENTRAL_PUBLISH_URL         : centralUrl,
                CENTRAL_PUBLISH_SNAPSHOT_URL: snapshotRepositoryUrl,
                CENTRAL_PUBLISH_USERNAME    : USERNAME,
                CENTRAL_PUBLISH_PASSWORD    : PASSWORD,
        ]
    }

    /** not created, PENDING, VALIDATING, VALIDATED, PUBLISHING, PUBLISHED, FAILED or dropped */
    String getDeploymentState() {
        state
    }

    /** How many bundles were uploaded */
    int getUploadCount() {
        bundles.size()
    }

    /** The name and publishingType query parameters of the upload */
    Map<String, String> getUploadParameters() {
        uploadRequests ? uploadRequests.last() : [:]
    }

    /** The files of the uploaded bundle, keyed by their path in the zip */
    Map<String, byte[]> getBundleFiles() {
        Map<String, byte[]> files = new TreeMap<>()
        if (!bundles) {
            return files
        }
        new ZipInputStream(new ByteArrayInputStream(bundles.last())).withCloseable { ZipInputStream zip ->
            for (def entry = zip.nextEntry; entry != null; entry = zip.nextEntry) {
                files[entry.name] = zip.readAllBytes()
            }
        }
        files
    }

    /** The files uploaded to the snapshot repository, keyed by their path below the repository root */
    Map<String, byte[]> getSnapshotUploads() {
        uploads(SNAPSHOTS)
    }
}
