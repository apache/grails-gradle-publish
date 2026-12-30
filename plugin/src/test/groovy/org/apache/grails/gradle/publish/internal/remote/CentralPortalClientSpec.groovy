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
import io.github.cjstehno.ersatz.GroovyErsatzServer
import io.github.cjstehno.ersatz.encdec.DecodingContext
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpSettings
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

import static org.hamcrest.Matchers.notNullValue

/**
 * The Maven Central Publisher Portal client against a real HTTP server answering like the Portal: every endpoint,
 * the exact requests, and the failures.
 */
class CentralPortalClientSpec extends Specification {

    static final String BEARER = 'Bearer ' + 'tokenName:tokenPassword'.bytes.encodeBase64()
    static final String ID = '28570f16-da32-4c14-bd2e-c1acc0782365'
    static final Duration POLL = Duration.ofMillis(20)
    static final Duration TIMEOUT = Duration.ofSeconds(10)

    /** The multipart bodies received, as sent */
    List<byte[]> uploads = new CopyOnWriteArrayList<>()
    List<String> uploadContentTypes = new CopyOnWriteArrayList<>()

    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('multipart/form-data') { byte[] content, DecodingContext context ->
            uploads << content
            uploadContentTypes << context.contentType
            content
        }
    })

    def setup() {
        server.start()
    }

    @AutoCleanup
    HttpTransport transport = new HttpTransport(new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10)))

    CentralPortalClient getClient() {
        new CentralPortalClient(transport, server.httpUrl, HttpCredentials.centralToken('tokenName', 'tokenPassword'))
    }

    private static String status(String state, Map extra = [:]) {
        JsonOutput.toJson([deploymentId: ID, deploymentName: 'grails:1.0', deploymentState: state, purls: []] + extra)
    }

    def 'a bundle is uploaded as the multipart field `bundle`, with its name and publishing type, once'() {
        given:
        Path bundle = Files.createTempFile('central-bundle', '.zip')
        byte[] content = new byte[4096]
        new Random(1).nextBytes(content)
        Files.write(bundle, content)
        server.expectations {
            POST('/api/v1/publisher/upload') {
                called 1
                header 'Authorization', BEARER
                query 'name', 'grails:1.0'
                query 'publishingType', 'USER_MANAGED'
                body(notNullValue(), 'multipart/form-data')
                responder { code(201).body(ID, 'text/plain') }
            }
        }

        when:
        String deploymentId = client.upload(bundle, 'grails:1.0', CentralPortalClient.USER_MANAGED)

        then:
        deploymentId == ID
        server.verify()

        and: 'the request is a multipart form with one part, the bundle, unmodified'
        byte[] received = uploads.first()
        String contentType = uploadContentTypes.first()
        contentType.startsWith('multipart/form-data; boundary=')
        String boundary = contentType.substring(contentType.indexOf('boundary=') + 'boundary='.length())
        String text = new String(received, 'ISO-8859-1')
        text.startsWith("--${boundary}\r\n")
        text.contains("Content-Disposition: form-data; name=\"bundle\"; filename=\"${bundle.fileName}\"\r\n")
        text.contains('Content-Type: application/octet-stream\r\n\r\n')
        text.endsWith("\r\n--${boundary}--\r\n")
        int start = text.indexOf('\r\n\r\n') + 4
        int end = text.lastIndexOf("\r\n--${boundary}--")
        Arrays.copyOfRange(received, start, end) == content

        cleanup:
        Files.deleteIfExists(bundle)
    }

    def 'an upload Maven Central fails is not repeated, since it could create two deployments'() {
        given:
        Path bundle = Files.createTempFile('central-bundle', '.zip')
        server.expectations {
            POST('/api/v1/publisher/upload') {
                called 1
                responder { code(status).body(message, 'text/plain') }
            }
        }

        when:
        client.upload(bundle, 'grails:1.0', CentralPortalClient.AUTOMATIC)

        then:
        HttpFailureException e = thrown()
        e.status == status
        e.message.contains('upload the bundle to Maven Central')
        e.message.contains(expected)
        server.verify()

        cleanup:
        Files.deleteIfExists(bundle)

        where:
        status | message                 | expected
        401    | ''                      | 'the credentials were rejected'
        403    | 'namespace not allowed' | 'namespace not allowed'
        500    | 'Internal Server Error' | 'Internal Server Error'
        503    | 'Service Unavailable'   | 'Service Unavailable'
    }

    def 'the state of a deployment is read with a post to the status endpoint'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                called 1
                header 'Authorization', BEARER
                query 'id', ID
                responder { body(status('VALIDATED', [purls: ['pkg:maven/org.example/lib@1.0']]), 'application/json') }
            }
        }

        when:
        CentralDeployment deployment = client.status(ID)

        then:
        deployment.deploymentId == ID
        deployment.deploymentName == 'grails:1.0'
        deployment.deploymentState == 'VALIDATED'
        deployment.purls == ['pkg:maven/org.example/lib@1.0']
        deployment.errors == []
        server.verify()
    }

    def 'reading the state is repeated when Maven Central is briefly unavailable'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                called 2
                responder { code(503) }
                responder { body(status('PENDING'), 'application/json') }
            }
        }

        expect:
        client.status(ID).deploymentState == 'PENDING'
        server.verify()
    }

    def 'an unknown deployment is reported as possibly dropped'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                responder { code(404) }
            }
        }

        when:
        client.status(ID)

        then:
        HttpFailureException e = thrown()
        e.status == 404
        e.message.contains(ID)
        e.message.contains('may have been dropped')
    }

    def 'a deployment is published with a post, once'() {
        given:
        server.expectations {
            POST("/api/v1/publisher/deployment/${ID}") {
                called 1
                header 'Authorization', BEARER
                responder { code(204) }
            }
        }

        when:
        client.publish(ID)

        then:
        server.verify()
    }

    def 'publishing a deployment that is not validated fails with the answer of Maven Central'() {
        given:
        server.expectations {
            POST("/api/v1/publisher/deployment/${ID}") {
                called 1
                responder { code(400).body('Deployment is not in VALIDATED state', 'text/plain') }
            }
        }

        when:
        client.publish(ID)

        then:
        HttpFailureException e = thrown()
        e.message.contains("publish the Maven Central deployment ${ID}")
        e.message.contains('not in VALIDATED state')
        server.verify()
    }

    def 'a deployment is dropped with a delete'() {
        given:
        server.expectations {
            DELETE("/api/v1/publisher/deployment/${ID}") {
                called 1
                header 'Authorization', BEARER
                responder { code(204) }
            }
        }

        when:
        client.drop(ID)

        then:
        server.verify()
    }

    def 'dropping a published deployment fails with the answer of Maven Central'() {
        given:
        server.expectations {
            DELETE("/api/v1/publisher/deployment/${ID}") {
                responder { code(400).body('Can only drop deployments that are in a VALIDATED or FAILED state', 'text/plain') }
            }
        }

        when:
        client.drop(ID)

        then:
        HttpFailureException e = thrown()
        e.message.contains("drop the Maven Central deployment ${ID}")
        e.message.contains('VALIDATED or FAILED')
    }

    def 'validation is awaited through PENDING and VALIDATING'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                called 4
                responder { body(status('PENDING'), 'application/json') }
                responder { body(status('VALIDATING'), 'application/json') }
                responder { body(status('VALIDATING'), 'application/json') }
                responder { body(status('VALIDATED'), 'application/json') }
            }
        }

        expect:
        client.awaitState(ID, [CentralDeployment.VALIDATED], TIMEOUT, POLL).deploymentState == 'VALIDATED'
        server.verify()
    }

    def 'a deployment that fails validation reports every error of every component'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                responder { body(status('VALIDATING'), 'application/json') }
                responder {
                    body(status('FAILED', [errors: [
                            'pkg:maven/org.example/lib@1.0': ['Missing signature for file: lib-1.0.jar', 'Javadocs must be provided but not found in entries'],
                            'pkg:maven/org.example/core@1.0': ['License information is missing'],
                    ]]), 'application/json')
                }
            }
        }

        when:
        client.awaitState(ID, [CentralDeployment.VALIDATED], TIMEOUT, POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains("Maven Central rejected the deployment ${ID}")
        e.message.contains('pkg:maven/org.example/lib@1.0: Missing signature for file: lib-1.0.jar')
        e.message.contains('pkg:maven/org.example/lib@1.0: Javadocs must be provided but not found in entries')
        e.message.contains('pkg:maven/org.example/core@1.0: License information is missing')
    }

    def 'waiting gives up after the timeout, naming the state it is stuck in'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                responder { body(status('VALIDATING'), 'application/json') }
            }
        }

        when:
        client.awaitState(ID, [CentralDeployment.VALIDATED], Duration.ofMillis(150), POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains('Timed out')
        e.message.contains('still VALIDATING')
    }

    def 'an automatic deployment is awaited until it is being published'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                responder { body(status('VALIDATED'), 'application/json') }
                responder { body(status('PUBLISHING'), 'application/json') }
            }
        }

        expect:
        client.awaitState(ID, [CentralDeployment.PUBLISHING, CentralDeployment.PUBLISHED], TIMEOUT, POLL).deploymentState == 'PUBLISHING'
    }
}
