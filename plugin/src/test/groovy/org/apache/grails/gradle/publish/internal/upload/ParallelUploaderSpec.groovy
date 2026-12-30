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
package org.apache.grails.gradle.publish.internal.upload

import io.github.cjstehno.ersatz.GroovyErsatzServer
import io.github.cjstehno.ersatz.encdec.Decoders
import io.github.cjstehno.ersatz.server.ClientRequest
import org.apache.grails.gradle.publish.internal.StagedFixture
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpSettings
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

import static org.hamcrest.Matchers.startsWith

class ParallelUploaderSpec extends Specification {

    StagedFixture fixture = new StagedFixture()

    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('application/octet-stream', Decoders.passthrough)
    })

    @AutoCleanup
    HttpTransport transport = new HttpTransport(new HttpSettings(maxAttempts: 3, retryDelay: Duration.ofMillis(10)))

    def cleanup() {
        fixture.delete()
    }

    def 'a file is uploaded before its checksums, and the repository metadata last'() {
        given: 'files listed with the checksums and the metadata first'
        RecordingRepository repository = new RecordingRepository(writeMillis: 5)
        List<String> names = (1..6).collect { "org/example/lib/1.0/lib-1.0-${it}.jar" as String }
        List<StagedFile> files = []
        files << new StagedFile('org/example/lib/maven-metadata.xml.sha1', 'm'.bytes)
        files << new StagedFile('org/example/lib/maven-metadata.xml', 'm'.bytes)
        names.each { files << new StagedFile(it + '.sha1', 'c'.bytes) << new StagedFile(it + '.md5', 'c'.bytes) }
        names.each { files << new StagedFile(it, 'j'.bytes) << new StagedFile(it + '.asc', 's'.bytes) }

        when:
        new ParallelUploader(repository, 4).upload(files)

        then:
        List<String> written = repository.written
        written.size() == files.size()
        names.every { written.indexOf(it) < written.indexOf(it + '.sha1') && written.indexOf(it) < written.indexOf(it + '.md5') }
        written[-2] == 'org/example/lib/maven-metadata.xml'
        written[-1] == 'org/example/lib/maven-metadata.xml.sha1'
    }

    /** A repository that records what happens to it */
    static class RecordingRepository implements RepositoryAccess {
        final List<String> written = new CopyOnWriteArrayList<>()
        final AtomicInteger active = new AtomicInteger()
        final AtomicInteger peak = new AtomicInteger()
        Set<String> failing = [] as Set
        long writeMillis = 0

        @Override
        byte[] read(String path) { null }

        @Override
        void write(StagedFile file) {
            int now = active.incrementAndGet()
            peak.accumulateAndGet(now) { int a, int b -> Math.max(a, b) }
            try {
                if (writeMillis) {
                    Thread.sleep(writeMillis)
                }
                if (file.path in failing) {
                    throw new IllegalStateException("HTTP 500 for ${file.path}")
                }
                written << file.path
            } finally {
                active.decrementAndGet()
            }
        }

        @Override
        String describe() { 'recording repository' }
    }

    def 'every staged file is uploaded exactly once over HTTP, with its content and credentials'() {
        given:
        fixture.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        Map<String, AtomicInteger> received = new ConcurrentHashMap<>()
        server.expectations {
            PUT(startsWith('/repo/')) {
                called files.size()
                header 'Authorization', 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
                listener { ClientRequest request -> received.computeIfAbsent(request.path) { new AtomicInteger() }.incrementAndGet() }
                responder { code(201) }
            }
        }

        when:
        int uploaded = new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo'), HttpCredentials.basic('deployer', 's3cret')), 8).upload(files)

        then:
        uploaded == files.size()
        server.verify()
        received.keySet() == files.collect { '/repo/' + it.path } as Set
        received.values().every { it.get() == 1 }
    }

    def 'the content of a file arrives unchanged'() {
        given:
        fixture.file('org/example/core/1.0.0/core-1.0.0.jar', 'the jar')
        StagedFile jar = StagedRepository.scan([fixture.toFile()]).files.find { it.name == 'core-1.0.0.jar' }
        server.expectations {
            PUT('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                called 1
                body('the jar'.bytes, 'application/octet-stream')
                responder { code(201) }
            }
        }

        when:
        new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo/'), null), 1).upload([jar])

        then:
        server.verify()
    }

    def 'no more files are uploaded at the same time than configured (#parallelism)'() {
        given:
        fixture.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        RecordingRepository repository = new RecordingRepository(writeMillis: 15)

        when:
        new ParallelUploader(repository, parallelism).upload(files)

        then:
        repository.peak.get() <= parallelism
        repository.peak.get() == Math.min(parallelism, 4) || parallelism > 4
        repository.written.size() == files.size()

        where:
        parallelism << [1, 2, 4, 8]
    }

    def 'repository metadata is uploaded after every artifact'() {
        given:
        fixture.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        RecordingRepository repository = new RecordingRepository()

        when:
        new ParallelUploader(repository, 4).upload(files)

        then:
        int firstMetadata = repository.written.findIndexOf { it.contains('maven-metadata.xml') }
        firstMetadata > 0
        repository.written.subList(firstMetadata, repository.written.size()).every { it.contains('maven-metadata.xml') }
    }

    def 'a file that cannot be uploaded stops the upload and is named, with the reason'() {
        given:
        fixture.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        RecordingRepository repository = new RecordingRepository(failing: ['org/example/core/1.0.0/core-1.0.0-javadoc.jar'] as Set, writeMillis: 5)

        when:
        new ParallelUploader(repository, 1).upload(files)

        then:
        UploadFailedException e = thrown()
        e.failures.keySet() == ['org/example/core/1.0.0/core-1.0.0-javadoc.jar'] as Set
        e.message.contains('failed for 1 file')
        e.message.contains('HTTP 500 for org/example/core/1.0.0/core-1.0.0-javadoc.jar')

        and: 'files after the failed one were not started, and no metadata was uploaded'
        repository.written.size() < files.size() - 1
        !repository.written.any { it.contains('maven-metadata.xml') }
    }

    def 'an upload that failed continues where it stopped, and uploads a changed file again'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        File manifestFile = Files.createTempFile('uploaded', '.txt').toFile()
        manifestFile.delete()
        String failing = 'org/example/core/1.0.0/core-1.0.0.pom'
        RecordingRepository repository = new RecordingRepository(failing: [failing] as Set)

        when: 'the first attempt fails on one file'
        new ParallelUploader(repository, 1, new UploadManifest(manifestFile.toPath())).upload(files)

        then:
        thrown(UploadFailedException)
        List<String> first = new ArrayList<>(repository.written)
        !first.empty

        when: 'a file already uploaded changes, and the upload is run again'
        fixture.file('org/example/core/1.0.0/core-1.0.0-sources.jar', 'changed sources')
        files = StagedRepository.scan([fixture.toFile()]).files
        RecordingRepository second = new RecordingRepository()
        int uploaded = new ParallelUploader(second, 1, new UploadManifest(manifestFile.toPath())).upload(files)

        then: 'only what was not uploaded, or changed, is sent'
        second.written.contains(failing)
        second.written.contains('org/example/core/1.0.0/core-1.0.0-sources.jar')
        second.written.contains('org/example/core/1.0.0/core-1.0.0-sources.jar.sha1')
        uploaded == second.written.size()
        (first - ['org/example/core/1.0.0/core-1.0.0-sources.jar'] - ['md5', 'sha1', 'sha256', 'sha512'].collect { "org/example/core/1.0.0/core-1.0.0-sources.jar.${it}" as String })
                .every { !second.written.contains(it) }
        (first + second.written).toSet().size() == files.size()

        cleanup:
        manifestFile.delete()
    }

    def 'an upload the server rejects fails with its answer, after the retries'() {
        given:
        fixture.file('org/example/core/1.0.0/core-1.0.0.jar', 'the jar')
        StagedFile jar = StagedRepository.scan([fixture.toFile()]).files.find { it.name == 'core-1.0.0.jar' }
        server.expectations {
            PUT('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                called calls
                responder { code(status).body(message, 'text/plain') }
            }
        }

        when:
        new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo/'), null), 2).upload([jar])

        then:
        UploadFailedException e = thrown()
        e.message.contains("HTTP ${status}")
        e.message.contains(message)
        server.verify()

        where:
        status | calls | message
        400    | 1     | 'Repository does not allow updating assets'
        401    | 1     | 'Unauthorized'
        403    | 1     | 'Forbidden'
        503    | 3     | 'Service Unavailable'
    }

    def 'a refused upload of a file the repository already holds unchanged counts as uploaded (#status)'() {
        given: 'a repository that does not allow replacing files, and holds the file from an attempt whose response was lost'
        fixture.file('org/example/core/1.0.0/core-1.0.0.jar', 'the jar')
        StagedFile jar = StagedRepository.scan([fixture.toFile()]).files.find { it.name == 'core-1.0.0.jar' }
        server.expectations {
            PUT('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                called 1
                responder { code(status).body('Repository does not allow updating artifacts.', 'text/plain') }
            }
            GET('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                called 1
                responder { body('the jar'.bytes, 'application/octet-stream') }
            }
        }

        expect:
        new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo/'), null), 1).upload([jar]) == 1
        server.verify()

        where:
        status << [400, 409]
    }

    def 'a refused upload of a file the repository holds with other content fails, saying it cannot be replaced'() {
        given:
        fixture.file('org/example/core/1.0.0/core-1.0.0.jar', 'the rebuilt jar')
        StagedFile jar = StagedRepository.scan([fixture.toFile()]).files.find { it.name == 'core-1.0.0.jar' }
        server.expectations {
            PUT('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                responder { code(400).body('Repository does not allow updating artifacts.', 'text/plain') }
            }
            GET('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                responder { body('the jar'.bytes, 'application/octet-stream') }
            }
        }

        when:
        new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo/'), null), 1).upload([jar])

        then:
        UploadFailedException e = thrown()
        e.message.contains('is already in')
        e.message.contains('with other content, and the repository does not allow replacing it')
        e.message.contains('Drop what was uploaded and upload again, or publish a new version.')
    }

    def 'a refused upload of a file the repository does not hold fails with the answer of the repository'() {
        given:
        fixture.file('org/example/core/1.0.0/core-1.0.0.jar', 'the jar')
        StagedFile jar = StagedRepository.scan([fixture.toFile()]).files.find { it.name == 'core-1.0.0.jar' }
        server.expectations {
            PUT('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                responder { code(400).body('Repository version policy: RELEASE does not allow version: 1.0.0-SNAPSHOT', 'text/plain') }
            }
            GET('/repo/org/example/core/1.0.0/core-1.0.0.jar') {
                responder { code(404) }
            }
        }

        when:
        new ParallelUploader(new HttpRepositoryAccess(transport, server.httpUrl('/repo/'), null), 1).upload([jar])

        then:
        UploadFailedException e = thrown()
        e.message.contains('HTTP 400')
        e.message.contains('does not allow version: 1.0.0-SNAPSHOT')
    }

    def 'a local directory is a repository too'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')
        List<StagedFile> files = StagedRepository.scan([fixture.toFile()]).files
        File target = Files.createTempDirectory('file-repo').toFile()

        when:
        new ParallelUploader(new FileRepositoryAccess(target.toPath()), 4).upload(files)

        then:
        files.every { new File(target, it.path).bytes == it.file.bytes }

        cleanup:
        target.deleteDir()
    }
}
