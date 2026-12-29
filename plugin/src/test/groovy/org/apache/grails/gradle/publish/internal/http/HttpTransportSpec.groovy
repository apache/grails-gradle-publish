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
package org.apache.grails.gradle.publish.internal.http

import io.github.cjstehno.ersatz.GroovyErsatzServer
import io.github.cjstehno.ersatz.encdec.Decoders
import io.github.cjstehno.ersatz.server.ClientRequest
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The transport against a real HTTP server: what is sent, and when a request is repeated.
 */
class HttpTransportSpec extends Specification {

    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('application/octet-stream', Decoders.passthrough)
    })

    HttpSettings settings = new HttpSettings(maxAttempts: 3, retryDelay: Duration.ofMillis(10), requestTimeout: Duration.ofSeconds(5))

    @AutoCleanup
    HttpTransport transport = new HttpTransport(settings)

    def 'credentials and the user agent are sent with the first request, without waiting for a challenge'() {
        given:
        List<ClientRequest> requests = new CopyOnWriteArrayList<>()
        server.expectations {
            GET('/repo/file.txt') {
                called 1
                listener { ClientRequest received -> requests << received }
                responder { body('content', 'text/plain') }
            }
        }

        when:
        HttpResult result = transport.get(URI.create(server.httpUrl('/repo/file.txt')), HttpCredentials.basic('deployer', 's3cret'))

        then:
        result.status == 200
        result.text == 'content'
        server.verify()
        requests.first().headers['Authorization'].first == 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
        requests.first().headers['User-Agent'].first == 'grails-publish-gradle-plugin'
    }

    def 'the Maven Central token is sent as a bearer token of the base64 encoded name and password'() {
        expect:
        HttpCredentials.centralToken('tokenName', 'tokenPassword').authorization == 'Bearer ' + 'tokenName:tokenPassword'.bytes.encodeBase64()

        and: 'credentials are never printed'
        !HttpCredentials.centralToken('tokenName', 'tokenPassword').toString().contains('tokenName'.bytes.encodeBase64().toString())
        !HttpCredentials.basic('user', 'pass').toString().contains('user')
    }

    def 'an upload is repeated while the server answers #status, and succeeds once it recovers'() {
        given:
        File file = Files.createTempFile('upload', '.jar').toFile()
        file.bytes = 'jar content'.bytes
        server.expectations {
            PUT('/repo/lib.jar') {
                called 3
                body('jar content'.bytes, 'application/octet-stream')
                responder { code(status) }
                responder { code(status) }
                responder { code(201) }
            }
        }

        when:
        HttpResult result = transport.putFile(URI.create(server.httpUrl('/repo/lib.jar')), null, file.toPath())

        then:
        result.status == 201
        server.verify()

        cleanup:
        file.delete()

        where:
        status << [408, 429, 500, 502, 503, 504]
    }

    def 'a request is given up after the configured number of attempts, returning the last response'() {
        given:
        server.expectations {
            GET('/busy') {
                called 3
                responder { code(503).body('try later', 'text/plain') }
            }
        }

        when:
        HttpResult result = transport.get(URI.create(server.httpUrl('/busy')), null)

        then:
        result.status == 503
        server.verify()

        when:
        result.requireStatus('read the file', 200)

        then:
        HttpFailureException e = thrown()
        e.status == 503
        e.message.contains('Could not read the file')
        e.message.contains('HTTP 503')
        e.message.contains('try later')
    }

    def 'a response of #status is not retried and explains itself'() {
        given:
        server.expectations {
            GET('/secured') {
                called 1
                responder { code(status) }
            }
        }

        when:
        transport.get(URI.create(server.httpUrl('/secured')), HttpCredentials.basic('user', 'wrong')).requireStatus('read the file', 200)

        then:
        HttpFailureException e = thrown()
        e.status == status
        e.message.contains(hint)
        server.verify()

        where:
        status | hint
        401    | 'the credentials were rejected'
        403    | 'not allowed to do this'
        404    | 'HTTP 404'
        400    | 'HTTP 400'
    }

    def 'a post that changes state is sent once, even when the server fails'() {
        given:
        server.expectations {
            POST('/start') {
                called 1
                responder { code(503) }
            }
        }

        expect:
        transport.postJson(URI.create(server.httpUrl('/start')), null, '{}', false).status == 503
        server.verify()
    }

    def 'a request that gets no response in time fails after its retries, naming the request'() {
        given:
        HttpTransport impatient = new HttpTransport(new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10), requestTimeout: Duration.ofMillis(200)))
        server.expectations {
            GET('/slow') {
                called 2
                responder { delay(1500).code(200) }
            }
        }

        when:
        impatient.get(URI.create(server.httpUrl('/slow')), null)

        then:
        HttpFailureException e = thrown()
        e.status == -1
        e.message.contains('/slow')
        e.message.contains('2 attempts')
        server.verify(10, TimeUnit.SECONDS)

        cleanup:
        impatient.close()
    }

    def 'a server that cannot be reached fails with the request in the message'() {
        given:
        int port = new ServerSocket(0).withCloseable { it.localPort }

        when:
        new HttpTransport(new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10))).get(URI.create("http://localhost:${port}/nothing"), null)

        then:
        HttpFailureException e = thrown()
        e.message.contains("http://localhost:${port}/nothing")
    }

    def 'a download redirected to another host is followed, without sending the credentials there'() {
        given: 'a repository redirecting downloads to a storage service, as GitHub Packages does'
        GroovyErsatzServer storage = new GroovyErsatzServer()
        List<ClientRequest> storageRequests = new CopyOnWriteArrayList<>()
        storage.expectations {
            GET('/blobs/maven-metadata.xml') {
                called 1
                listener { ClientRequest received -> storageRequests << received }
                responder { body('<metadata/>', 'application/xml') }
            }
        }
        server.expectations {
            GET('/repo/maven-metadata.xml') {
                called 1
                header 'Authorization', 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
                responder { code(302).header('Location', storage.httpUrl('/blobs/maven-metadata.xml')) }
            }
        }

        when:
        HttpResult result = transport.get(URI.create(server.httpUrl('/repo/maven-metadata.xml')), HttpCredentials.basic('deployer', 's3cret'))

        then:
        result.status == 200
        result.text == '<metadata/>'
        server.verify()
        storage.verify()
        !storageRequests.first().headers.containsKey('Authorization')

        cleanup:
        storage.close()
    }

    def 'a redirect on the same host keeps the credentials, and an upload is redirected with its method and body'() {
        given:
        server.expectations {
            GET('/old/file.txt') {
                responder { code(301).header('Location', '/new/file.txt') }
            }
            GET('/new/file.txt') {
                called 1
                header 'Authorization', 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
                responder { body('moved', 'text/plain') }
            }
            PUT('/old/upload.jar') {
                called 1
                responder { code(302).header('Location', '/new/upload.jar') }
            }
            PUT('/temporary/upload.jar') {
                called 1
                responder { code(307).header('Location', '/new/upload.jar') }
            }
            PUT('/new/upload.jar') {
                called 2
                header 'Authorization', 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
                body('jar'.bytes, 'application/octet-stream')
                responder { code(201) }
            }
            PUT('/see-other/upload.jar') {
                called 1
                responder { code(303).header('Location', '/new/upload.jar') }
            }
        }
        HttpCredentials credentials = HttpCredentials.basic('deployer', 's3cret')

        expect:
        transport.get(URI.create(server.httpUrl('/old/file.txt')), credentials).text == 'moved'

        and: 'a repository that moved redirects an upload too, as it does for Gradle'
        transport.putBytes(URI.create(server.httpUrl('/old/upload.jar')), credentials, 'jar'.bytes).status == 201
        transport.putBytes(URI.create(server.httpUrl('/temporary/upload.jar')), credentials, 'jar'.bytes).status == 201

        and: 'a 303 asks for a GET of another resource, which is not what an upload is'
        transport.putBytes(URI.create(server.httpUrl('/see-other/upload.jar')), credentials, 'jar'.bytes).status == 303
        server.verify()
    }

    def 'a redirect loop ends'() {
        given:
        server.expectations {
            GET('/loop') {
                responder { code(302).header('Location', '/loop') }
            }
        }

        expect:
        transport.get(URI.create(server.httpUrl('/loop')), null).status == 302
    }

    def 'the pause a server asks for with Retry-After is honored'() {
        given:
        server.expectations {
            GET('/throttled') {
                called 2
                responder { code(429).header('Retry-After', '1') }
                responder { code(200) }
            }
        }

        when:
        long started = System.nanoTime()
        HttpResult result = transport.get(URI.create(server.httpUrl('/throttled')), null)

        then:
        result.status == 200
        Duration.ofNanos(System.nanoTime() - started).toMillis() >= 900
    }
}
