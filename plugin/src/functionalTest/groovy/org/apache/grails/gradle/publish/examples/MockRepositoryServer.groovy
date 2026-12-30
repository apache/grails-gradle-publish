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

import io.github.cjstehno.ersatz.GroovyErsatzServer
import io.github.cjstehno.ersatz.cfg.Expectations
import io.github.cjstehno.ersatz.encdec.Decoders
import io.github.cjstehno.ersatz.encdec.DecodingContext
import io.github.cjstehno.ersatz.server.ClientRequest
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.hamcrest.CustomMatcher
import org.hamcrest.Matcher

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

import static io.github.cjstehno.ersatz.match.PathMatcher.anyPath
import static org.hamcrest.Matchers.notNullValue
import static org.hamcrest.Matchers.startsWith

/**
 * Base of the local endpoints the example projects publish to: a real HTTP server (Ersatz) over TLS, with a
 * certificate generated for the instance, that records the files uploaded to its Maven repositories and every
 * request that matched none of its expectations (for example because it lacked the credentials).
 */
abstract class MockRepositoryServer implements AutoCloseable {

    /** Host names the server's certificate is valid for: the tests, and a container reaching the host */
    static final List<String> HOST_NAMES = ['localhost', 'host.testcontainers.internal']
    static final String STORE_PASSWORD = 'grails-publish-tests'
    /** The password of the JDK's cacerts, which the trust store extends */
    static final String TRUST_STORE_PASSWORD = 'changeit'

    protected GroovyErsatzServer server

    /**
     * A trust store for the builds that publish here: the JDK's default CA certificates (so Maven Central still
     * resolves) plus this server's self-signed certificate
     */
    final File trustStore
    private final File keyStore

    /** Uploaded files by repository root, then by path below the root */
    protected final Map<String, Map<String, byte[]>> uploadsByRoot = new ConcurrentHashMap<>()
    /** Not private: the closures of the expectations run with a subclass instance */
    protected final List<String> unmatched = new CopyOnWriteArrayList<>()
    /** Every request that matched an expectation, as `METHOD path`, in order */
    /** Named so as not to clash with a property of the Ersatz objects the expectation closures delegate to */
    final List<String> receivedRequests = new CopyOnWriteArrayList<>()

    protected MockRepositoryServer() {
        File directory = File.createTempDir('mock-repository')
        keyStore = new File(directory, 'server-keystore.jks')
        trustStore = new File(directory, 'server-truststore.p12')
    }

    /** Starts serving over TLS, like a real repository manager does (behind https) */
    protected void startServer(Closure expectations) {
        generateCertificate()
        URL keyStoreLocation = keyStore.toURI().toURL()
        server = new GroovyErsatzServer({
            https()
            keystore(keyStoreLocation, STORE_PASSWORD)
            // Gradle's daemon and a parallel upload open several connections at once
            serverThreads(4, 32)
            decoder('application/octet-stream', Decoders.passthrough)
            decoder('application/json') { byte[] content, DecodingContext context -> content }
            decoder('multipart/form-data') { byte[] content, DecodingContext context -> content }
        })
        server.expectations { Expectations expect ->
            expectations.delegate = expect
            expectations.resolveStrategy = Closure.DELEGATE_FIRST
            expectations.call(expect)
            // whatever matched nothing above: recorded, and answered like a server refusing the request
            expect.ANY(anyPath()) {
                listener { ClientRequest request -> unmatched << "${request.method.value} ${request.path}".toString() }
                responder { code(404).body('no such resource, or missing credentials', 'text/plain') }
            }
        }
        server.start()
    }

    /**
     * An expectation for a Maven repository below the root: uploads (PUT) are recorded, and nothing has been
     * published before, so lookups (GET) find nothing.
     *
     * @param authorization the value the Authorization header must have, or null to accept requests without one
     */
    protected void mavenRepository(Expectations expect, String root, String authorization) {
        Map<String, byte[]> uploads = uploadsByRoot.computeIfAbsent(root) { new ConcurrentHashMap<String, byte[]>() }
        expect.PUT(startsWith(root + '/')) {
            if (authorization != null) {
                header 'Authorization', authorization
            }
            // matching the body makes Ersatz read it, which storing the upload relies on
            body(notNullValue(), 'application/octet-stream')
            matcher(act('PUT', root + '/', authorization, { true }) { ClientRequest request ->
                receivedRequests << "PUT ${request.path}".toString()
                uploads[request.path.substring(root.length() + 1)] = request.body
            })
            responder { code(201) }
        }
        expect.GET(startsWith(root + '/')) {
            if (authorization != null) {
                header 'Authorization', authorization
            }
            listener { ClientRequest request -> receivedRequests << "GET ${request.path}".toString() }
            responder { code(404) }
        }
    }

    /** The live map of the files in a repository, for a server that moves or deletes them */
    protected Map<String, byte[]> files(String root) {
        uploadsByRoot.computeIfAbsent(root) { new ConcurrentHashMap<String, byte[]>() }
    }

    /** A request matcher deciding on the request itself, e.g. on its query parameters */
    protected static Matcher<ClientRequest> request(String description, Closure<Boolean> condition) {
        new CustomMatcher<ClientRequest>(description) {
            @Override
            boolean matches(Object actual) {
                condition.call(actual as ClientRequest)
            }
        }
    }

    /**
     * A request matcher that changes the state of the server when, and only when, its expectation matches. Ersatz
     * runs listeners after the response is sent, which is too late: a fast client would send its next request before
     * the state it depends on is there. A matcher runs before the response; as the last matcher of an expectation it
     * is only reached once the others matched, and since Ersatz also evaluates matchers to report an unmatched
     * request, it checks the method, the path and the credentials itself.
     *
     * @param precondition whether the state of the server lets the expectation apply to the request
     * @param action the state change
     */
    protected Matcher<ClientRequest> act(String method, String pathPrefix, String authorization, Closure<Boolean> precondition, Closure action) {
        // what this matcher decided for a request, so that evaluating it twice changes nothing twice; kept per matcher,
        // since several expectations for the same request each have their own
        Map<ClientRequest, Boolean> acted = Collections.synchronizedMap(new IdentityHashMap<ClientRequest, Boolean>())
        new CustomMatcher<ClientRequest>("${method} ${pathPrefix}, changing the state of the server") {
            @Override
            boolean matches(Object actual) {
                ClientRequest request = actual as ClientRequest
                if (acted.containsKey(request)) {
                    return acted.get(request)
                }
                if (request.method.value != method || !request.path.startsWith(pathPrefix) ||
                        (authorization != null && request.headers['Authorization']?.peekFirst() != authorization)) {
                    return false
                }
                boolean applies = precondition.call(request)
                if (applies) {
                    action.call(request)
                }
                acted.put(request, applies)
                applies
            }
        }
    }

    protected static String parameter(ClientRequest request, String name) {
        request.queryParams[name]?.peekFirst()
    }

    protected Map<String, byte[]> uploads(String root) {
        new TreeMap<String, byte[]>(uploadsByRoot.getOrDefault(root, [:]))
    }

    /** A request matcher that holds while the condition does, to make an expectation depend on the server's state */
    protected static Matcher<ClientRequest> when(String description, Closure<Boolean> condition) {
        new CustomMatcher<ClientRequest>(description) {
            @Override
            boolean matches(Object actual) {
                condition.call()
            }
        }
    }

    protected static String basic(String username, String password) {
        'Basic ' + "${username}:${password}".bytes.encodeBase64()
    }

    @Override
    void close() {
        server?.stop()
        [keyStore, trustStore].each { it.delete() }
        keyStore.parentFile.delete()
    }

    /** The JVM arguments that make a build trust this server's certificate */
    List<String> getTrustArguments() {
        trustArgumentsFor(trustStore.absolutePath)
    }

    static List<String> trustArgumentsFor(String trustStorePath) {
        [
                "-Djavax.net.ssl.trustStore=${trustStorePath}" as String,
                "-Djavax.net.ssl.trustStorePassword=${TRUST_STORE_PASSWORD}" as String,
                '-Djavax.net.ssl.trustStoreType=PKCS12',
        ]
    }

    /** Requests that matched no expectation (for example because they lacked credentials) */
    List<String> getUnmatchedRequests() {
        new ArrayList<String>(unmatched)
    }

    /** The port this server listens on (for exposing it to a container) */
    int getPort() {
        server.httpsPort
    }

    protected String getBaseUrl() {
        "https://localhost:${port}"
    }

    /**
     * Generates a self-signed certificate for the test host names and writes the server key store and the trust
     * store for the builds, in process (no keytool or other external command).
     */
    private void generateCertificate() {
        KeyPairGenerator generator = KeyPairGenerator.getInstance('RSA')
        generator.initialize(2048)
        KeyPair keyPair = generator.generateKeyPair()

        X500Name subject = new X500Name('CN=localhost, O=Grails Publish Functional Tests')
        Date notBefore = new Date(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(5))
        Date notAfter = new Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(2))
        GeneralName[] names = HOST_NAMES.collect { new GeneralName(GeneralName.dNSName, it) } + [new GeneralName(GeneralName.iPAddress, '127.0.0.1')]
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject, BigInteger.valueOf(System.nanoTime()), notBefore, notAfter, subject, keyPair.public)
                .addExtension(Extension.subjectAlternativeName, false, new GeneralNames(names))
                .addExtension(Extension.basicConstraints, true, new BasicConstraints(false))
        ContentSigner signer = new JcaContentSignerBuilder('SHA256withRSA').build(keyPair.private)
        X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(builder.build(signer))

        KeyStore serverKeys = KeyStore.getInstance('JKS')
        serverKeys.load(null, null)
        serverKeys.setKeyEntry('server', keyPair.private, STORE_PASSWORD.toCharArray(), [certificate] as Certificate[])
        keyStore.withOutputStream { serverKeys.store(it, STORE_PASSWORD.toCharArray()) }

        // start from the JDK's own CA certificates so that the build can still reach Maven Central
        KeyStore trusted = KeyStore.getInstance('PKCS12')
        new File(System.getProperty('java.home'), 'lib/security/cacerts').withInputStream { trusted.load(it, TRUST_STORE_PASSWORD.toCharArray()) }
        trusted.setCertificateEntry('server', certificate)
        trustStore.withOutputStream { trusted.store(it, TRUST_STORE_PASSWORD.toCharArray()) }
    }
}
