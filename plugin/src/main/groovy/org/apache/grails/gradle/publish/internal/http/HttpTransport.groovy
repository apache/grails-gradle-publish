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

import groovy.transform.CompileStatic
import groovy.transform.PackageScope
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier

/**
 * Sends HTTP requests with the JDK's client: preemptive credentials, timeouts, and retries of requests that are safe
 * to repeat. Safe to use from several threads.
 */
@CompileStatic
class HttpTransport implements Closeable {

    private static final Logger LOG = Logging.getLogger(HttpTransport)

    /** Responses worth retrying: the server is overloaded, restarting, or a gateway in front of it timed out */
    private static final Set<Integer> RETRIED_STATUS = [408, 429, 500, 502, 503, 504] as Set<Integer>

    private final HttpSettings settings
    private final HttpClient client
    private final ExecutorService executor

    HttpTransport(HttpSettings settings = new HttpSettings()) {
        this.settings = settings
        AtomicInteger counter = new AtomicInteger()
        this.executor = Executors.newCachedThreadPool({ Runnable runnable ->
            Thread thread = new Thread(runnable, "grails-publish-http-${counter.incrementAndGet()}")
            thread.daemon = true
            thread
        } as ThreadFactory)
        HttpClient.Builder builder = HttpClient.newBuilder()
                // one request per connection at a time is what every repository manager handles reliably
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.connectTimeout)
                // redirects are followed here, so that credentials are never sent on to another host
                .followRedirects(HttpClient.Redirect.NEVER)
                .executor(executor)
        SSLContext sslContext = trustStoreContext()
        if (sslContext != null) {
            builder.sslContext(sslContext)
        }
        this.client = builder.build()
    }

    /**
     * Credentials for a proxy, from the system properties Gradle itself reads them from: {@code https.proxyUser} and
     * {@code https.proxyPassword} for an https repository, the {@code http.} ones for an http one. They are sent with
     * the request as a header, which the JDK passes to a proxy only, never to the repository, and leaves out when no
     * proxy is used. Note that the JDK does not send basic credentials to the proxy of an https connection unless
     * {@code jdk.http.auth.tunneling.disabledSchemes} is set to an empty value.
     */
    private static String proxyAuthorization(URI uri) {
        String scheme = uri.scheme == 'https' ? 'https' : 'http'
        String user = System.getProperty("${scheme}.proxyUser")
        if (!user) {
            return null
        }
        String password = System.getProperty("${scheme}.proxyPassword") ?: ''
        'Basic ' + Base64.encoder.encodeToString("${user}:${password}".getBytes(StandardCharsets.UTF_8))
    }

    HttpSettings getSettings() {
        settings
    }

    /**
     * The JDK caches its default SSL context for the lifetime of the JVM, and a Gradle daemon outlives a build. So a
     * trust store configured with the standard system properties is read for every transport instead.
     */
    private static SSLContext trustStoreContext() {
        String location = System.getProperty('javax.net.ssl.trustStore')
        if (!location || location == 'NONE') {
            return null
        }
        Path file = Path.of(location)
        if (!Files.isRegularFile(file)) {
            return null
        }
        String password = System.getProperty('javax.net.ssl.trustStorePassword')
        KeyStore trustStore = KeyStore.getInstance(System.getProperty('javax.net.ssl.trustStoreType') ?: KeyStore.defaultType)
        file.withInputStream { InputStream stream ->
            trustStore.load(stream, password?.toCharArray())
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.defaultAlgorithm)
        factory.init(trustStore)
        SSLContext context = SSLContext.getInstance('TLS')
        context.init(null, factory.trustManagers, null)
        context
    }

    HttpResult get(URI uri, HttpCredentials credentials, Map<String, String> headers = [:]) {
        execute('GET', uri, credentials, headers, null, true)
    }

    HttpResult delete(URI uri, HttpCredentials credentials, Map<String, String> headers = [:]) {
        execute('DELETE', uri, credentials, headers, null, true)
    }

    /** Uploads a file; repeating the request replaces the same file, so it is retried */
    HttpResult putFile(URI uri, HttpCredentials credentials, Path file, Map<String, String> headers = [:]) {
        execute('PUT', uri, credentials, binary(headers), { HttpRequest.BodyPublishers.ofFile(file) } as Supplier<HttpRequest.BodyPublisher>, true)
    }

    HttpResult putBytes(URI uri, HttpCredentials credentials, byte[] content, Map<String, String> headers = [:]) {
        execute('PUT', uri, credentials, binary(headers), { HttpRequest.BodyPublishers.ofByteArray(content) } as Supplier<HttpRequest.BodyPublisher>, true)
    }

    private static Map<String, String> binary(Map<String, String> headers) {
        Map<String, String> all = ['Content-Type': 'application/octet-stream'] as Map<String, String>
        all.putAll(headers)
        all
    }

    /**
     * Posts a JSON document.
     *
     * @param retry whether sending the request twice is harmless; most posts change state and are sent once
     */
    HttpResult postJson(URI uri, HttpCredentials credentials, String json, boolean retry, Map<String, String> headers = [:]) {
        Map<String, String> all = ['Content-Type': 'application/json', 'Accept': 'application/json'] as Map<String, String>
        all.putAll(headers)
        execute('POST', uri, credentials, all,
                { HttpRequest.BodyPublishers.ofString(json ?: '', StandardCharsets.UTF_8) } as Supplier<HttpRequest.BodyPublisher>, retry)
    }

    /**
     * Sends the request, repeating it while it fails in a way that may be temporary, if it is safe to repeat.
     *
     * @return the response, whatever its status; the caller decides which statuses are acceptable
     * @throws HttpFailureException if no response was received
     */
    HttpResult execute(String method, URI uri, HttpCredentials credentials, Map<String, String> headers,
                       Supplier<HttpRequest.BodyPublisher> body, boolean retry, Duration timeout = null) {
        int attempts = retry ? Math.max(1, settings.maxAttempts) : 1
        Duration delay = settings.retryDelay
        for (int attempt = 1; ; attempt++) {
            boolean last = attempt >= attempts
            try {
                HttpResult result = send(method, uri, credentials, headers, body, timeout)
                if (last || !(result.status in RETRIED_STATUS)) {
                    return result
                }
                LOG.info('{} {} returned HTTP {}, retrying (attempt {} of {})', method, uri, result.status, attempt, attempts)
                delay = pause(delay, retryAfter(result))
            } catch (IOException e) {
                if (last) {
                    throw new HttpFailureException("${method} ${uri} failed after ${attempt} attempt${attempt == 1 ? '' : 's'}: ${e.class.simpleName}: ${e.message}", -1, e)
                }
                LOG.info('{} {} failed with {}, retrying (attempt {} of {})', method, uri, e.toString(), attempt, attempts)
                delay = pause(delay, null)
            }
        }
    }

    /** How many redirects are followed for one request */
    private static final int MAX_REDIRECTS = 5

    /**
     * Sends the request and follows redirects, keeping the method and the body (a repository behind a proxy or moved
     * to another path may redirect an upload). The credentials are only sent to the host they were given for: some repositories redirect a
     * download to a storage service, which must not receive them (and may reject a request carrying them).
     */
    private HttpResult send(String method, URI uri, HttpCredentials credentials, Map<String, String> headers,
                            Supplier<HttpRequest.BodyPublisher> body, Duration timeout) throws IOException {
        URI current = uri
        for (int redirects = 0; ; redirects++) {
            HttpResult result = sendOnce(method, current, sameOrigin(uri, current) ? credentials : null, headers, body, timeout)
            // as Gradle's own repository transport does, a redirect keeps the method and the body; only a 303, which
            // asks for a GET of another resource, is followed for downloads alone
            boolean redirect = result.status in [301, 302, 307, 308] || (method == 'GET' && result.status == 303)
            String location = result.headers.find { it.key.equalsIgnoreCase('Location') }?.value?.find()
            if (!redirect || !location || redirects >= MAX_REDIRECTS) {
                return result
            }
            URI next
            try {
                next = current.resolve(location)
            } catch (IllegalArgumentException e) {
                throw new HttpFailureException("${method} ${current} was redirected to `${location}`, which is not a valid location", result.status, e)
            }
            if (uri.scheme == 'https' && next.scheme != 'https') {
                throw new HttpFailureException("${method} ${current} was redirected to ${next}, which is not https: the request is not sent on", result.status, null)
            }
            current = next
            LOG.info('{} {} was redirected to {}', method, uri, current)
        }
    }

    @PackageScope
    static boolean sameOrigin(URI first, URI second) {
        if (first.host == null || !first.host.equalsIgnoreCase(second.host)) {
            return false
        }
        if (first.scheme == second.scheme) {
            return port(first) == port(second)
        }
        // the same host asking for https in place of http, on the standard ports
        first.scheme == 'http' && second.scheme == 'https' && port(first) == 80 && port(second) == 443
    }

    private static int port(URI uri) {
        uri.port != -1 ? uri.port : (uri.scheme == 'https' ? 443 : 80)
    }

    private HttpResult sendOnce(String method, URI uri, HttpCredentials credentials, Map<String, String> headers,
                                Supplier<HttpRequest.BodyPublisher> body, Duration timeout) throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(timeout ?: settings.requestTimeout)
                .header('User-Agent', settings.userAgent)
        if (credentials != null) {
            request.header('Authorization', credentials.authorization)
        }
        String proxyAuthorization = proxyAuthorization(uri)
        if (proxyAuthorization != null) {
            request.header('Proxy-Authorization', proxyAuthorization)
        }
        headers?.each { String name, String value -> request.header(name, value) }
        request.method(method, body != null ? body.get() : HttpRequest.BodyPublishers.noBody())
        try {
            HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray())
            return new HttpResult(method, uri, response.statusCode(), response.body(), response.headers().map())
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new HttpFailureException("${method} ${uri} was interrupted", -1, e)
        }
    }

    /** The pause a server asked for with a {@code Retry-After} header given in seconds */
    private static Duration retryAfter(HttpResult result) {
        String value = result.headers.find { it.key.equalsIgnoreCase('Retry-After') }?.value?.find()
        if (value ==~ /\d{1,4}/) {
            return Duration.ofSeconds(value as long)
        }
        null
    }

    /** Sleeps before a retry and returns the delay to use for the next one */
    private Duration pause(Duration delay, Duration requested) {
        Duration actual = requested != null && requested.compareTo(settings.maxRetryDelay) <= 0 ? requested : delay
        try {
            Thread.sleep(actual.toMillis())
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new HttpFailureException('Interrupted while waiting to retry a request', -1, e)
        }
        Duration next = delay.multipliedBy(2)
        next.compareTo(settings.maxRetryDelay) > 0 ? settings.maxRetryDelay : next
    }

    @Override
    void close() {
        executor.shutdownNow()
    }
}
