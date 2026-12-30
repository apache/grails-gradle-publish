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
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.Certificate
import java.security.cert.X509Certificate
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

    def 'a redirect to a location that is not valid fails with the request and the location'() {
        given:
        server.expectations {
            GET('/repo/file.txt') {
                responder {
                    code(302)
                    header('Location', 'http://not a host/file.txt')
                }
            }
        }

        when:
        transport.get(URI.create(server.httpUrl('/repo/file.txt')), null)

        then:
        HttpFailureException e = thrown()
        e.message.contains('which is not a valid location')
    }

    def 'proxy credentials are sent to the proxy, and a repository rejecting its own credentials is still answered with its 401'() {
        given: 'a proxy that records what it is asked, and answers the second request as a repository refusing the credentials'
        List<String> heads = new CopyOnWriteArrayList<>()
        ServerSocket proxy = new ServerSocket(0, 10, InetAddress.loopbackAddress)
        Thread thread = Thread.startDaemon {
            try {
                for (int count = 0; count < 2; count++) {
                    proxy.accept().withCloseable { Socket socket ->
                        InputStream input = socket.inputStream
                        ByteArrayOutputStream head = new ByteArrayOutputStream()
                        while (!head.toString('ISO-8859-1').endsWith('\r\n\r\n')) {
                            int next = input.read()
                            if (next < 0) {
                                break
                            }
                            head.write(next)
                        }
                        String text = head.toString('ISO-8859-1')
                        heads << text
                        int length = (text =~ /(?i)content-length: (\d+)/).with { it.find() ? it.group(1) as int : 0 }
                        input.readNBytes(length)
                        String response = count == 0 ?
                                'HTTP/1.1 201 Created\r\nContent-Length: 0\r\nConnection: close\r\n\r\n' :
                                'HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm="repo"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n'
                        socket.outputStream.write(response.getBytes('ISO-8859-1'))
                        socket.outputStream.flush()
                    }
                }
            } catch (IOException ignored) {
                // the test closed the proxy
            }
        }
        Map<String, String> properties = ['http.proxyHost': '127.0.0.1', 'http.proxyPort': proxy.localPort as String,
                                          'http.proxyUser': 'proxy-user', 'http.proxyPassword': 'proxy-pass']
        Map<String, String> before = properties.collectEntries { [it.key, System.getProperty(it.key)] }
        properties.each { System.setProperty(it.key, it.value) }
        HttpTransport proxied = new HttpTransport(settings)
        URI uri = URI.create('http://repository.example.test/maven/file.txt')

        when:
        HttpResult uploaded = proxied.putBytes(uri, HttpCredentials.basic('deployer', 's3cret'), 'content'.bytes)
        HttpResult refused = proxied.putBytes(uri, HttpCredentials.basic('deployer', 'wrong'), 'content'.bytes)

        then: 'the proxy got its own credentials, next to those of the repository'
        uploaded.status == 201
        heads[0].startsWith('PUT http://repository.example.test/maven/file.txt ')
        heads[0].toLowerCase().contains('proxy-authorization: basic ' + 'proxy-user:proxy-pass'.bytes.encodeBase64().toString().toLowerCase())
        heads[0].toLowerCase().contains('authorization: basic ' + 'deployer:s3cret'.bytes.encodeBase64().toString().toLowerCase())

        and: 'a 401 is a response like any other: not an error that is retried'
        refused.status == 401
        heads.size() == 2

        cleanup:
        proxied?.close()
        proxy?.close()
        before.each { String key, String value -> value == null ? System.clearProperty(key) : System.setProperty(key, value) }
        thread?.join(2000)
    }

    /**
     * An https server with a certificate for localhost generated here, in process, and the system properties that
     * make a transport trust it; the closure is given the server and a transport, and the properties are restored.
     */
    private void withHttpsServer(Closure<?> test) {
        KeyPairGenerator generator = KeyPairGenerator.getInstance('RSA')
        generator.initialize(2048)
        KeyPair keyPair = generator.generateKeyPair()
        X500Name subject = new X500Name('CN=localhost, O=Grails Publish Tests')
        GeneralName[] names = [new GeneralName(GeneralName.dNSName, 'localhost'), new GeneralName(GeneralName.iPAddress, '127.0.0.1')]
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject, BigInteger.valueOf(System.nanoTime()),
                new Date(System.currentTimeMillis() - 300_000L), new Date(System.currentTimeMillis() + 86_400_000L), subject, keyPair.public)
                .addExtension(Extension.subjectAlternativeName, false, new GeneralNames(names))
        X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(
                builder.build(new JcaContentSignerBuilder('SHA256withRSA').build(keyPair.private)))
        File directory = Files.createTempDirectory('https-server').toFile()
        File keyStoreFile = new File(directory, 'server.jks')
        File trustStoreFile = new File(directory, 'trust.p12')
        KeyStore keys = KeyStore.getInstance('JKS')
        keys.load(null, null)
        keys.setKeyEntry('server', keyPair.private, 'changeit'.toCharArray(), [certificate] as Certificate[])
        keyStoreFile.withOutputStream { keys.store(it, 'changeit'.toCharArray()) }
        KeyStore trusted = KeyStore.getInstance('PKCS12')
        trusted.load(null, null)
        trusted.setCertificateEntry('server', certificate)
        trustStoreFile.withOutputStream { trusted.store(it, 'changeit'.toCharArray()) }

        Map<String, String> properties = ['javax.net.ssl.trustStore': trustStoreFile.absolutePath,
                                          'javax.net.ssl.trustStorePassword': 'changeit', 'javax.net.ssl.trustStoreType': 'PKCS12']
        Map<String, String> before = properties.collectEntries { [it.key, System.getProperty(it.key)] }
        properties.each { System.setProperty(it.key, it.value) }
        GroovyErsatzServer secure = new GroovyErsatzServer({
            https()
            keystore(keyStoreFile.toURI().toURL(), 'changeit')
            decoder('application/octet-stream', Decoders.passthrough)
        })
        // started now, so that an expectation can name the server's own locations
        secure.start()
        HttpTransport trusting = new HttpTransport(settings)
        try {
            test.call(secure, trusting)
        } finally {
            trusting.close()
            secure.close()
            before.each { String key, String value -> value == null ? System.clearProperty(key) : System.setProperty(key, value) }
            directory.deleteDir()
        }
    }

    def 'an https repository is uploaded to with its credentials, trusting the configured trust store'() {
        expect:
        withHttpsServer { GroovyErsatzServer tls, HttpTransport trusting ->
            List<ClientRequest> requests = new CopyOnWriteArrayList<>()
            tls.expectations {
                PUT('/repo/file.txt') {
                    secure(true)
                    listener { ClientRequest received -> requests << received }
                    responder { code(201) }
                }
            }
            HttpResult result = trusting.putBytes(URI.create(tls.httpsUrl('/repo/file.txt')), HttpCredentials.basic('deployer', 's3cret'), 'content'.bytes)
            assert result.status == 201
            assert requests.first().headers['Authorization'].first == 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
        }
    }

    def 'an https request that is redirected to plain http is not sent on'() {
        expect:
        withHttpsServer { GroovyErsatzServer tls, HttpTransport trusting ->
            List<String> reached = new CopyOnWriteArrayList<>()
            tls.expectations {
                PUT('/repo/file.txt') {
                    secure(true)
                    responder {
                        code(302)
                        header('Location', tls.httpUrl('/elsewhere/file.txt'))
                    }
                }
                PUT('/elsewhere/file.txt') {
                    listener { ClientRequest received -> reached << received.path }
                    responder { code(201) }
                }
            }
            try {
                trusting.putBytes(URI.create(tls.httpsUrl('/repo/file.txt')), HttpCredentials.basic('deployer', 's3cret'), 'content'.bytes)
                assert false: 'the redirect to http was followed'
            } catch (HttpFailureException e) {
                assert e.message.contains('which is not https')
            }
            assert reached.empty
        }
    }

    def 'a redirect from http to https on another port is followed without the credentials, which were given for the first location'() {
        expect:
        withHttpsServer { GroovyErsatzServer tls, HttpTransport trusting ->
            List<ClientRequest> requests = new CopyOnWriteArrayList<>()
            tls.expectations {
                GET('/repo/file.txt') {
                    secure(false)
                    responder {
                        code(302)
                        header('Location', tls.httpsUrl('/repo/file.txt'))
                    }
                }
                GET('/repo/file.txt') {
                    secure(true)
                    listener { ClientRequest received -> requests << received }
                    responder { body('content', 'text/plain') }
                }
            }
            HttpResult result = trusting.get(URI.create(tls.httpUrl('/repo/file.txt')), HttpCredentials.basic('deployer', 's3cret'))
            assert result.status == 200
            assert result.text == 'content'
            assert requests.size() == 1
            assert !requests.first().headers['Authorization']
        }
    }

    def 'credentials stay with the same host when it asks for https in place of http on the standard ports'() {
        expect:
        HttpTransport.sameOrigin(URI.create(first), URI.create(second)) == same

        where:
        first                         | second                           | same
        'http://nexus.example/a'      | 'https://nexus.example/a'        | true
        'http://nexus.example/a'      | 'https://nexus.example:443/a'    | true
        'https://nexus.example/a'     | 'https://nexus.example:443/b'    | true
        'https://Nexus.Example/a'     | 'https://nexus.example/b'        | true
        'http://nexus.example:8081/a' | 'https://nexus.example/a'        | false
        'http://nexus.example/a'      | 'https://nexus.example:8443/a'   | false
        'https://nexus.example/a'     | 'https://storage.example/a'      | false
        'https://nexus.example/a'     | 'https://nexus.example:8443/a'   | false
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
