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
package org.apache.grails.gradle.publish.internal

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import io.github.cjstehno.ersatz.GroovyErsatzServer
import io.github.cjstehno.ersatz.encdec.Decoders
import io.github.cjstehno.ersatz.encdec.DecodingContext
import io.github.cjstehno.ersatz.server.ClientRequest
import org.apache.grails.gradle.publish.PublishType
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpSettings
import org.apache.grails.gradle.publish.internal.upload.MavenMetadataMerger
import org.apache.grails.gradle.publish.internal.upload.PublishState
import org.apache.grails.gradle.publish.internal.upload.UploadFailedException
import org.gradle.api.InvalidUserDataException
import org.hamcrest.CustomMatcher
import org.hamcrest.Matcher
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream

import static org.hamcrest.Matchers.notNullValue
import static org.hamcrest.Matchers.startsWith

/**
 * Complete publish, release and drop sequences against a real HTTP server standing in for a Maven repository, Nexus
 * and Maven Central: the requests made, in which order, and what is left behind when something fails.
 */
class RemotePublisherSpec extends Specification {

    static final String BASIC = 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
    static final String BEARER = 'Bearer ' + 'deployer:s3cret'.bytes.encodeBase64()
    static final String REPOSITORY_ID = 'orgexample-1042'
    static final String DEPLOYMENT_ID = '28570f16-da32-4c14-bd2e-c1acc0782365'

    StagedFixture staged = new StagedFixture()
    Path work = Files.createTempDirectory('publish-work')

    /** Paths of the requests received, in order, as `METHOD path` */
    List<String> received = new CopyOnWriteArrayList<>()
    Map<String, String> authorization = new ConcurrentHashMap<>()
    List<byte[]> multipartBodies = new CopyOnWriteArrayList<>()

    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('application/octet-stream', Decoders.passthrough)
        decoder('application/json') { byte[] content, DecodingContext context -> content.length ? new JsonSlurper().parse(content) : [:] }
        decoder('multipart/form-data') { byte[] content, DecodingContext context ->
            multipartBodies << content
            content
        }
    })

    def setup() {
        server.start()
    }

    def cleanup() {
        staged.delete()
        work.toFile().deleteDir()
    }

    Closure record = { ClientRequest request ->
        received << "${request.method.value} ${request.path}".toString()
        authorization[request.path] = request.headers['Authorization']?.first ?: ''
    }

    RemoteConfiguration configuration(Map overrides = [:]) {
        RemoteConfiguration configuration = new RemoteConfiguration(
                mavenUrl: server.httpUrl('/maven/'),
                nexusUrl: server.httpUrl('/service/local/'),
                nexusSnapshotUrl: server.httpUrl('/snapshots/'),
                nexusUsername: 'deployer',
                nexusPassword: 's3cret',
                nexusStagingProfileId: 'p1',
                nexusDescription: 'example:1.0.0',
                nexus3Url: server.httpUrl,
                nexus3Username: 'deployer',
                nexus3Password: 's3cret',
                nexus3StagingRepository: 'maven-staging',
                nexus3ReleaseRepository: 'maven-releases',
                nexus3SnapshotRepository: 'maven-snapshots',
                nexus3Tag: 'example-1.0.0',
                centralUrl: server.httpUrl,
                centralSnapshotUrl: server.httpUrl('/central-snapshots/'),
                centralUsername: 'deployer',
                centralPassword: 's3cret',
                buildName: 'example',
                parallelism: 4,
                http: new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10)),
                transitionTimeout: Duration.ofSeconds(10),
                pollInterval: Duration.ofMillis(20),
                stateFile: work.resolve('publish-state.json'),
                workDirectory: work)
        overrides.each { key, value -> configuration[key as String] = value }
        configuration
    }

    private void publish(RemoteConfiguration configuration, Closure action) {
        RemotePublisher publisher = new RemotePublisher(configuration)
        try {
            action(publisher)
        } finally {
            publisher.close()
        }
    }

    private static String json(Object value) {
        JsonOutput.toJson(value)
    }

    private static Matcher<Object> bytesWhere(String description, Closure<Boolean> check) {
        new CustomMatcher<Object>(description) {
            @Override
            boolean matches(Object actual) {
                actual instanceof byte[] && check.call(actual)
            }
        }
    }

    private List<String> uploadedPaths(String prefix) {
        received.findAll { it.startsWith("PUT ${prefix}") }.collect { it.substring("PUT ${prefix}".length()) }.sort()
    }

    private List<String> stagedPaths(Collection<String> without = []) {
        Files.walk(staged.directory).withCloseable { stream ->
            stream.filter { Files.isRegularFile(it) }
                    .collect { staged.directory.relativize(it).toString().replace(File.separatorChar, '/' as char) }
                    .findAll { String path -> !without.any { path.endsWith('.' + it) } }
                    .sort()
        }
    }

    // ------------------------------------------------------------------ plain Maven repositories

    def 'a snapshot is uploaded to a Maven repository, keeping the versions it already lists'() {
        given:
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        server.expectations {
            GET('/maven/org/example/core/maven-metadata.xml') {
                called 1
                header 'Authorization', BASIC
                listener record
                responder { body(StagedFixture.metadataXml('org.example', 'core', ['1.0.0'], '1.0.0', '20250101000000'), 'application/xml') }
            }
            PUT('/maven/org/example/core/maven-metadata.xml') {
                called 1
                body(bytesWhere('metadata listing both versions') { byte[] content ->
                    MavenMetadataMerger.read(content, 'metadata').versioning.versions == ['1.0.0', '1.1.0-SNAPSHOT']
                }, 'application/octet-stream')
                listener record
                responder { code(201) }
            }
            PUT(startsWith('/maven/')) {
                header 'Authorization', BASIC
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration(mavenUsername: 'deployer', mavenPassword: 's3cret')) { it.upload([staged.toFile()]) }

        then: 'everything staged is uploaded, except the sha256 and sha512 checksums'
        server.verify()
        uploadedPaths('/maven/') == stagedPaths(['sha256', 'sha512'])

        and: 'only the list of versions was read from the repository'
        received.findAll { it.startsWith('GET ') } == ['GET /maven/org/example/core/maven-metadata.xml']

        and: 'the repository metadata is uploaded after the artifacts'
        int firstMetadata = received.findIndexOf { it.startsWith('PUT ') && it.contains('maven-metadata.xml') }
        received.subList(firstMetadata, received.size()).every { it.contains('maven-metadata.xml') }

        and: 'no record of a release is kept: there is nothing to release or drop'
        !Files.exists(work.resolve('publish-state.json'))
    }

    def 'a release to a Maven repository is complete once uploaded'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        server.expectations {
            GET('/maven/org/example/core/maven-metadata.xml') {
                responder { code(404) }
            }
            PUT(startsWith('/maven/')) {
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.MAVEN_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        uploadedPaths('/maven/') == stagedPaths(['sha256', 'sha512'])
        uploadedPaths('/maven/').contains('org/example/core/1.0.0/core-1.0.0.jar.asc')

        and: 'without configured credentials, none are sent'
        authorization.values().every { it == '' }
    }

    def 'an upload that is complete once done discards the record of an earlier staged release, so that it cannot be released by mistake'() {
        given: 'the record of a release that was staged and is waiting'
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), phase: PublishState.UPLOADED)
                .write(work.resolve('publish-state.json'))
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        server.expectations {
            GET('/maven/org/example/core/maven-metadata.xml') {
                responder { code(404) }
            }
            PUT(startsWith('/maven/')) {
                listener record
                responder { code(201) }
            }
        }

        when: 'a snapshot is published, and then a release is asked for'
        publish(configuration()) { it.upload([staged.toFile()]) }
        publish(configuration()) { it.release() }

        then: 'there is nothing to release: the earlier one is not touched'
        InvalidUserDataException e = thrown()
        e.message.contains('this build has no record of one')
        !Files.exists(work.resolve('publish-state.json'))
        received.every { it.startsWith('PUT /maven/') }
    }

    def 'an empty sources or javadoc jar is refused before anything is sent, whatever the target - #type'() {
        given:
        staged.release('org.example', 'core', '1.1.0')
        staged.jar('org/example/core/1.1.0/core-1.1.0-sources.jar', ['META-INF/MANIFEST.MF', 'org/example/Core.groovy'])
        staged.jar('org/example/core/1.1.0/core-1.1.0-javadoc.jar', ['META-INF/MANIFEST.MF'])

        when:
        publish(configuration(releasePublishType: type)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.startsWith('Nothing is uploaded: this jar has nothing in it:\n  org/example/core/1.1.0/core-1.1.0-javadoc.jar\n')
        received.isEmpty()

        where:
        type << PublishType.values().toList()
    }

    def 'a Maven repository in a local directory is published to as well'() {
        given:
        staged.release('org.example', 'core', '1.1.0')
        Path repository = Files.createTempDirectory('local-repo')
        new StagedFixture(repository).metadata('org.example', 'core', ['1.0.0'], '1.0.0')

        when:
        publish(configuration(releasePublishType: PublishType.MAVEN_PUBLISH, mavenUrl: repository.toUri().toString())) { it.upload([staged.toFile()]) }

        then:
        Files.exists(repository.resolve('org/example/core/1.1.0/core-1.1.0.jar'))
        Files.exists(repository.resolve('org/example/core/1.1.0/core-1.1.0.jar.sha1'))
        !Files.exists(repository.resolve('org/example/core/1.1.0/core-1.1.0.jar.sha512'))
        MavenMetadataMerger.read(repository.resolve('org/example/core/maven-metadata.xml').bytes, 'metadata').versioning.versions == ['1.0.0', '1.1.0']

        cleanup:
        repository.toFile().deleteDir()
    }

    def 'snapshots of #type go to its snapshot repository as plain files'() {
        given:
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        server.expectations {
            GET("${root}org/example/core/maven-metadata.xml") {
                responder { code(404) }
            }
            PUT(startsWith(root)) {
                header 'Authorization', BASIC
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration(snapshotPublishType: type)) { it.upload([staged.toFile()]) }

        then:
        uploadedPaths(root) == stagedPaths()
        !received.any { it.startsWith('POST') }

        where:
        type                        | root
        PublishType.NEXUS_PUBLISH   | '/snapshots/'
        PublishType.CENTRAL_PUBLISH | '/central-snapshots/'
    }

    // ------------------------------------------------------------------ Nexus staging

    private void expectNexusUpload(Map options = [:]) {
        String description = options.description ?: 'example:1.0.0'
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                called(options.starts == null ? 1 : options.starts as int)
                header 'Authorization', BASIC
                body([data: [description: description]], 'application/json')
                listener record
                responder { code(201).body(json([data: [stagedRepositoryId: REPOSITORY_ID, description: description]]), 'application/json') }
            }
            PUT(startsWith("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/")) {
                header 'Authorization', BASIC
                listener record
                responder { code(201) }
            }
            POST('/service/local/staging/bulk/close') {
                called 1
                header 'Authorization', BASIC
                body([data: [stagedRepositoryIds: [REPOSITORY_ID], description: description]], 'application/json')
                listener record
                responder { code(201) }
            }
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                header 'Authorization', BASIC
                listener record
                responder { body(json([repositoryId: REPOSITORY_ID, profileId: 'p1', type: 'open', transitioning: true, description: description]), 'application/json') }
                responder { body(json([repositoryId: REPOSITORY_ID, profileId: 'p1', type: 'closed', transitioning: false, description: description]), 'application/json') }
            }
        }
    }

    def 'a release is uploaded into a new Nexus staging repository, which is then closed'() {
        given:
        staged.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        expectNexusUpload()

        when:
        publish(configuration()) { it.upload([staged.toFile()]) }

        then: 'every staged file is in the staging repository, all four checksums included'
        server.verify()
        uploadedPaths("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/") == stagedPaths()

        and: 'the repository is created first, and closed after the last upload'
        received.first() == 'POST /service/local/staging/profiles/p1/start'
        received.indexOf('POST /service/local/staging/bulk/close') > received.findLastIndexOf { it.startsWith('PUT ') }
        received.last() == "GET /service/local/staging/repository/${REPOSITORY_ID}"

        and: 'the build remembers the repository, to release or drop it later'
        PublishState state = PublishState.read(work.resolve('publish-state.json'))
        state.type == PublishState.NEXUS
        state.id == REPOSITORY_ID
        state.url == server.httpUrl('/service/local/')
        state.description == 'example:1.0.0'
        state.profileId == 'p1'
        state.phase == PublishState.UPLOADED
    }

    def 'the staging profile is looked up by the group ids when none is configured'() {
        given:
        staged.release('org.example.plugins', 'web', '1.0.0')
        server.expectations {
            GET('/service/local/staging/profiles') {
                called 1
                header 'Authorization', BASIC
                responder { body(json([data: [[id: 'other', name: 'com.acme'], [id: 'p1', name: 'org.example']]]), 'application/json') }
            }
        }
        expectNexusUpload(description: 'org.example.plugins:web:1.0.0')

        when:
        publish(configuration(nexusStagingProfileId: null, nexusDescription: null)) { it.upload([staged.toFile()]) }

        then: 'the single module names the repository, since no description is configured'
        server.verify()
        PublishState.read(work.resolve('publish-state.json')).description == 'org.example.plugins:web:1.0.0'
    }

    def 'the sha256 and sha512 checksums can be left out of a Nexus release'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        expectNexusUpload()

        when:
        publish(configuration(nexusSha2Checksums: false)) { it.upload([staged.toFile()]) }

        then:
        uploadedPaths("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/") == stagedPaths(['sha256', 'sha512'])
    }

    def 'a release the Nexus rules reject fails with what Nexus reported, and can be dropped'() {
        given:
        staged.release('org.example', 'core', '1.0.0', false)
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                responder { code(201).body(json([data: [stagedRepositoryId: REPOSITORY_ID]]), 'application/json') }
            }
            PUT(startsWith("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/")) {
                responder { code(201) }
            }
            POST('/service/local/staging/bulk/close') {
                responder { code(201) }
            }
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'open', transitioning: false]), 'application/json') }
            }
            GET("/service/local/staging/repository/${REPOSITORY_ID}/activity") {
                responder {
                    body(json([[name: 'close', events: [[name: 'ruleFailed', severity: 1, properties: [
                            [name: 'failureMessage', value: "Missing Signature: '/org/example/core/1.0.0/core-1.0.0.jar.asc' does not exist for 'core-1.0.0.jar'."]]]]]]), 'application/json')
                }
            }
            POST('/service/local/staging/bulk/drop') {
                called 1
                body([data: [stagedRepositoryIds: [REPOSITORY_ID], description: 'example:1.0.0']], 'application/json')
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration()) { it.upload([staged.toFile()]) }

        then:
        HttpFailureException e = thrown()
        e.message.contains("Missing Signature: '/org/example/core/1.0.0/core-1.0.0.jar.asc'")

        when: 'the rejected repository is dropped'
        publish(configuration()) { it.drop() }

        then:
        server.verify()
        received.contains('POST /service/local/staging/bulk/drop')
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.DROPPED
    }

    def 'an upload to Nexus that failed half way continues in the same staging repository'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        String failing = "/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/org/example/core/1.0.0/core-1.0.0.pom"
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                called 1
                listener record
                responder { code(201).body(json([data: [stagedRepositoryId: REPOSITORY_ID]]), 'application/json') }
            }
            PUT(failing) {
                listener record
                responder { code(500).body('disk full', 'text/plain') }
                responder { code(500).body('disk full', 'text/plain') }
                responder { code(201) }
            }
            PUT(startsWith("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/")) {
                listener record
                responder { code(201) }
            }
            POST('/service/local/staging/bulk/close') {
                called 1
                responder { code(201) }
            }
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'open', transitioning: false]), 'application/json') }
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'closed', transitioning: false]), 'application/json') }
            }
        }

        when: 'the first attempt gives up on one file'
        publish(configuration(parallelism: 1)) { it.upload([staged.toFile()]) }

        then:
        UploadFailedException e = thrown()
        e.message.contains('disk full')
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.UPLOADING
        List<String> firstAttempt = uploadedPaths("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/")

        when: 'the upload is run again'
        received.clear()
        publish(configuration(parallelism: 1)) { it.upload([staged.toFile()]) }
        List<String> secondAttempt = uploadedPaths("/service/local/staging/deployByRepositoryId/${REPOSITORY_ID}/")

        then: 'no second repository is created, and only the files that were missing are uploaded'
        server.verify()
        !received.contains('POST /service/local/staging/profiles/p1/start')
        secondAttempt.contains('org/example/core/1.0.0/core-1.0.0.pom')
        (firstAttempt - ['org/example/core/1.0.0/core-1.0.0.pom']).every { !secondAttempt.contains(it) }
        (firstAttempt + secondAttempt).toSet() == stagedPaths().toSet()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.UPLOADED
    }

    def 'a closed Nexus staging repository is released, and Nexus dropping it afterwards is fine'() {
        given:
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), description: 'example:1.0.0',
                profileId: 'p1', phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                header 'Authorization', BASIC
                listener record
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'closed', transitioning: false, description: 'example:1.0.0']), 'application/json') }
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'closed', transitioning: true]), 'application/json') }
                responder { code(404) }
            }
            POST('/service/local/staging/bulk/promote') {
                called 1
                header 'Authorization', BASIC
                body([data: [stagedRepositoryIds: [REPOSITORY_ID], description: 'example:1.0.0', autoDropAfterRelease: true]], 'application/json')
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration()) { it.release() }

        then:
        server.verify()
        received == ["GET /service/local/staging/repository/${REPOSITORY_ID}", 'POST /service/local/staging/bulk/promote',
                     "GET /service/local/staging/repository/${REPOSITORY_ID}", "GET /service/local/staging/repository/${REPOSITORY_ID}"]*.toString()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.RELEASED
    }

    def 'a Nexus staging repository that is #state cannot be released'() {
        given:
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), phase: PublishState.UPLOADING)
                .write(work.resolve('publish-state.json'))
        server.expectations {
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                responder response
            }
        }

        when:
        publish(configuration()) { it.release() }

        then: 'nothing was asked of Nexus but its state'
        InvalidUserDataException e = thrown()
        e.message.contains(message)

        where:
        state     | message                              | response
        'open'    | 'only a closed repository can'       | { body(json([repositoryId: REPOSITORY_ID, type: 'open', transitioning: false]), 'application/json') }
        'closing' | 'only a closed repository can'       | { body(json([repositoryId: REPOSITORY_ID, type: 'closed', transitioning: true]), 'application/json') }
        'gone'    | 'may have been released or dropped'  | { code(404) }
    }

    def 'a Nexus staging repository named explicitly is dropped without a record of an upload'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/orgexample-7') {
                responder { body(json([repositoryId: 'orgexample-7', type: 'closed', transitioning: false, description: 'old run']), 'application/json') }
            }
            POST('/service/local/staging/bulk/drop') {
                called 1
                body([data: [stagedRepositoryIds: ['orgexample-7'], description: 'example:1.0.0']], 'application/json')
                responder { code(201) }
            }
        }

        when:
        publish(configuration(deploymentId: 'orgexample-7')) { it.drop() }

        then:
        server.verify()
    }

    def 'a released Nexus staging repository cannot be dropped, and one that is gone needs no drop'() {
        given:
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), phase: PublishState.UPLOADED)
                .write(work.resolve('publish-state.json'))
        server.expectations {
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'released', transitioning: false]), 'application/json') }
                responder { code(404) }
            }
        }

        when:
        publish(configuration()) { it.drop() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('is released and can no longer be dropped')

        when:
        publish(configuration()) { it.drop() }

        then:
        noExceptionThrown()
    }

    def 'the state of a Nexus staging repository is reported'() {
        given:
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), phase: PublishState.UPLOADED)
                .write(work.resolve('publish-state.json'))
        server.expectations {
            GET("/service/local/staging/repository/${REPOSITORY_ID}") {
                responder { body(json([repositoryId: REPOSITORY_ID, type: 'closed', transitioning: false, description: 'example:1.0.0']), 'application/json') }
                responder { code(404) }
            }
        }

        expect:
        new RemotePublisher(configuration()).withCloseable { it.status() } == "Nexus staging repository ${REPOSITORY_ID}: closed (example:1.0.0)"
        new RemotePublisher(configuration()).withCloseable { it.status() }.contains('does not exist')
    }

    // ------------------------------------------------------------------ Nexus 3 staging

    private static String search(int count) {
        json([items: (0..<count).collect { [name: "component${it}"] }, continuationToken: null])
    }

    private void expectNexus3Upload(List<String> artifactIds) {
        server.expectations {
            GET('/service/rest/v1/tags/example-1.0.0') {
                called 1
                header 'Authorization', BASIC
                listener record
                responder { code(404) }
            }
            POST('/service/rest/v1/tags') {
                called 1
                header 'Authorization', BASIC
                body(bytesOrMapWhere { Map tag -> tag.name == 'example-1.0.0' }, 'application/json')
                listener record
                responder { code(200).body(json([name: 'example-1.0.0', attributes: [:]]), 'application/json') }
            }
            GET(startsWith('/repository/maven-staging/')) {
                responder { code(404) }
            }
            PUT(startsWith('/repository/maven-staging/')) {
                header 'Authorization', BASIC
                listener record
                responder { code(201) }
            }
            artifactIds.each { String artifactId ->
                POST('/service/rest/v1/tags/associate/example-1.0.0') {
                    called 1
                    header 'Authorization', BASIC
                    query 'repository', 'maven-staging'
                    query 'maven.groupId', 'org.example'
                    query 'maven.artifactId', artifactId
                    query 'maven.baseVersion', '1.0.0'
                    listener record
                    responder { body(json([status: 200, message: 'Association successful', data: ['components associated': [[name: artifactId]]]]), 'application/json') }
                }
            }
        }
    }

    private static Matcher<Object> bytesOrMapWhere(Closure<Boolean> check) {
        new CustomMatcher<Object>('a JSON document') {
            @Override
            boolean matches(Object actual) {
                actual instanceof Map && check.call(actual)
            }
        }
    }

    def 'a release is uploaded into the Nexus 3 staging repository and tagged, module by module'() {
        given:
        staged.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        expectNexus3Upload(['core', 'web'])

        when:
        publish(configuration(releasePublishType: PublishType.NEXUS3_PUBLISH)) { it.upload([staged.toFile()]) }

        then: 'the tag is created before anything is uploaded, and the modules are tagged once everything is uploaded'
        server.verify()
        received[0] == 'GET /service/rest/v1/tags/example-1.0.0'
        received[1] == 'POST /service/rest/v1/tags'
        received.findIndexOf { it.startsWith('POST /service/rest/v1/tags/associate/') } > received.findLastIndexOf { it.startsWith('PUT ') }
        received.count { it == 'POST /service/rest/v1/tags/associate/example-1.0.0' } == 2

        and: 'everything staged is in the staging repository, as for any Maven repository'
        uploadedPaths('/repository/maven-staging/') == stagedPaths(['sha256', 'sha512'])

        and: 'nothing was moved: the release is not released'
        !received.any { it.contains('/staging/move/') }

        and: 'the build remembers the tag and the repositories'
        PublishState state = PublishState.read(work.resolve('publish-state.json'))
        state.type == PublishState.NEXUS3
        state.id == 'example-1.0.0'
        state.stagingRepository == 'maven-staging'
        state.releaseRepository == 'maven-releases'
        state.phase == PublishState.UPLOADED
    }

    def 'a tag is made up from the build, the version and the time when none is configured'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        List<String> tags = new CopyOnWriteArrayList<>()
        server.expectations {
            GET(startsWith('/service/rest/v1/tags/')) {
                listener { ClientRequest request -> tags << request.path.substring('/service/rest/v1/tags/'.length()) }
                responder { code(404) }
            }
            POST('/service/rest/v1/tags') {
                responder { code(200) }
            }
            GET(startsWith('/repository/maven-staging/')) {
                responder { code(404) }
            }
            PUT(startsWith('/repository/maven-staging/')) {
                responder { code(201) }
            }
            POST(startsWith('/service/rest/v1/tags/associate/')) {
                responder { body(json([status: 200, data: ['components associated': [[name: 'core']]]]), 'application/json') }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.NEXUS3_PUBLISH, nexus3Tag: null, buildName: 'my example')) { it.upload([staged.toFile()]) }

        then:
        tags.first() ==~ /my-example-1\.0\.0-\d{14}/
        PublishState.read(work.resolve('publish-state.json')).id == tags.first()
    }

    def 'a tag already used by a release is refused before anything is uploaded'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        server.expectations {
            GET('/service/rest/v1/tags/example-1.0.0') {
                responder { body(json([name: 'example-1.0.0']), 'application/json') }
            }
            GET('/service/rest/v1/search') {
                listener record
                responder { body(search(2), 'application/json') }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.NEXUS3_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('The Nexus tag example-1.0.0 is already used')
        !received.any { it.startsWith('PUT ') }
    }

    def 'an invalid tag, or one repository for both staging and releases, is refused before anything is sent'() {
        given:
        staged.release('org.example', 'core', '1.0.0')

        when:
        publish(configuration([releasePublishType: PublishType.NEXUS3_PUBLISH] + overrides)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains(message)
        received.empty

        where:
        overrides                                    | message
        [nexus3Tag: '.hidden']                       | 'is not a valid Nexus tag'
        [nexus3Tag: 'has spaces']                    | 'is not a valid Nexus tag'
        [nexus3ReleaseRepository: 'maven-staging']   | 'staging and release repositories are both `maven-staging`'
    }

    def 'a staged Nexus 3 release is released by moving what carries its tag to the release repository'() {
        given:
        new PublishState(type: PublishState.NEXUS3, id: 'example-1.0.0', url: server.httpUrl, stagingRepository: 'maven-staging',
                releaseRepository: 'maven-releases', phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/service/rest/v1/staging/move/maven-releases') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'example-1.0.0'
                listener record
                responder { body(json([status: 200, message: 'Move Successful', data: [destination: 'maven-releases', 'components moved': [[name: 'core'], [name: 'web']]]]), 'application/json') }
            }
        }

        when:
        publish(configuration()) { it.release() }

        then:
        server.verify()
        received == ['POST /service/rest/v1/staging/move/maven-releases']
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.RELEASED
    }

    def 'a Nexus 3 release whose upload did not complete is not released, since only part of it is tagged'() {
        given:
        new PublishState(type: PublishState.NEXUS3, id: 'example-1.0.0', url: server.httpUrl, stagingRepository: 'maven-staging',
                releaseRepository: 'maven-releases', phase: PublishState.UPLOADING).write(work.resolve('publish-state.json'))

        when:
        publish(configuration()) { it.release() }

        then: 'nothing is asked of Nexus'
        InvalidUserDataException e = thrown()
        e.message.contains('The upload of the release tagged example-1.0.0 did not complete, so it is not released')
        e.message.contains('dropPublications')
        received.empty
    }

    def 'a staged Nexus 3 release is dropped by deleting what carries its tag from the staging repository, and the tag'() {
        given:
        new PublishState(type: PublishState.NEXUS3, id: 'example-1.0.0', url: server.httpUrl, stagingRepository: 'maven-staging',
                releaseRepository: 'maven-releases', phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/service/rest/v1/staging/delete') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'example-1.0.0'
                listener record
                responder { body(json([status: 200, message: 'Delete Successful', data: ['components deleted': [[name: 'core']]]]), 'application/json') }
            }
            DELETE('/service/rest/v1/tags/example-1.0.0') {
                called 1
                listener record
                responder { code(204) }
            }
        }

        when:
        publish(configuration()) { it.drop() }

        then:
        server.verify()
        received == ['POST /service/rest/v1/staging/delete', 'DELETE /service/rest/v1/tags/example-1.0.0']
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.DROPPED
    }

    def 'a released Nexus 3 release is not dropped: nothing is deleted from the release repository'() {
        given:
        new PublishState(type: PublishState.NEXUS3, id: 'example-1.0.0', url: server.httpUrl, stagingRepository: 'maven-staging',
                releaseRepository: 'maven-releases', phase: PublishState.RELEASED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/service/rest/v1/staging/delete') {
                called 1
                query 'repository', 'maven-staging'
                listener record
                responder { code(404).body('{"status":404,"message":"No components found"}', 'application/json') }
            }
            GET('/service/rest/v1/search') {
                query 'repository', 'maven-releases'
                query 'tag', 'example-1.0.0'
                listener record
                responder { body(search(2), 'application/json') }
            }
        }

        when:
        publish(configuration()) { it.drop() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('is in the Nexus repository maven-releases (2 components): it is released and is not dropped')
        server.verify()
        !received.any { it.startsWith('DELETE') }
    }

    def 'a Nexus 3 release named by its tag is released without a record of an upload'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/move/maven-releases') {
                called 1
                query 'repository', 'maven-staging'
                query 'tag', 'another-tag'
                responder { body(json([status: 200, data: ['components moved': [[name: 'core']]]]), 'application/json') }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.NEXUS3_PUBLISH, deploymentId: 'another-tag')) { it.release() }

        then:
        server.verify()
    }

    def 'the state of a Nexus 3 release is where the components carrying its tag are'() {
        given:
        new PublishState(type: PublishState.NEXUS3, id: 'example-1.0.0', url: server.httpUrl, stagingRepository: 'maven-staging',
                releaseRepository: 'maven-releases', phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            GET('/service/rest/v1/search') {
                query 'repository', 'maven-staging'
                responder { body(search(2), 'application/json') }
            }
            GET('/service/rest/v1/search') {
                query 'repository', 'maven-releases'
                responder { body(search(0), 'application/json') }
            }
        }

        expect:
        new RemotePublisher(configuration()).withCloseable { it.status() } == 'Nexus tag example-1.0.0: 2 components staged in maven-staging, 0 released in maven-releases'
    }

    def 'snapshots of NEXUS3_PUBLISH go to its snapshot repository as plain files'() {
        given:
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        server.expectations {
            GET('/repository/maven-snapshots/org/example/core/maven-metadata.xml') {
                responder { code(404) }
            }
            PUT(startsWith('/repository/maven-snapshots/')) {
                header 'Authorization', BASIC
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration(snapshotPublishType: PublishType.NEXUS3_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        uploadedPaths('/repository/maven-snapshots/') == stagedPaths(['sha256', 'sha512'])
        !received.any { it.startsWith('POST') }
    }

    // ------------------------------------------------------------------ Maven Central

    private static String deployment(String state, Map extra = [:]) {
        json([deploymentId: DEPLOYMENT_ID, deploymentName: 'example:1.0.0', deploymentState: state, purls: []] + extra)
    }

    private List<String> bundleEntries() {
        byte[] body = multipartBodies.first()
        String text = new String(body, 'ISO-8859-1')
        int start = text.indexOf('\r\n\r\n') + 4
        int end = text.lastIndexOf('\r\n--')
        List<String> entries = []
        new ZipInputStream(new ByteArrayInputStream(body, start, end - start)).withCloseable { ZipInputStream zip ->
            for (def entry = zip.nextEntry; entry != null; entry = zip.nextEntry) {
                entries << entry.name
            }
        }
        entries
    }

    def 'a release is uploaded to Maven Central as one bundle, validated, and left for an explicit release'() {
        given:
        staged.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        server.expectations {
            POST('/api/v1/publisher/upload') {
                called 1
                header 'Authorization', BEARER
                query 'name', 'example:1.0.0'
                query 'publishingType', 'USER_MANAGED'
                body(notNullValue(), 'multipart/form-data')
                listener record
                responder { code(201).body(DEPLOYMENT_ID, 'text/plain') }
            }
            POST('/api/v1/publisher/status') {
                called 3
                header 'Authorization', BEARER
                query 'id', DEPLOYMENT_ID
                listener record
                responder { body(deployment('PENDING'), 'application/json') }
                responder { body(deployment('VALIDATING'), 'application/json') }
                responder { body(deployment('VALIDATED'), 'application/json') }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH, centralDescription: 'example:1.0.0')) { it.upload([staged.toFile()]) }

        then:
        server.verify()
        received == ['POST /api/v1/publisher/upload'] + ['POST /api/v1/publisher/status'] * 3

        and: 'the bundle holds every staged file in Maven layout, without the repository metadata and the checksums of signatures'
        bundleEntries() == stagedPaths().findAll { !it.contains('maven-metadata.xml') && !(it ==~ /.*\.asc\.(md5|sha1|sha256|sha512)$/) }
        !bundleEntries().any { it.contains('.asc.') }
        bundleEntries().contains('org/example/core/1.0.0/core-1.0.0.jar.sha512')
        bundleEntries().contains('org/example/core/1.0.0/core-1.0.0.jar.asc')
        bundleEntries().contains('org/example/web/1.0.0/web-1.0.0.pom.md5')

        and: 'the build remembers the deployment'
        PublishState state = PublishState.read(work.resolve('publish-state.json'))
        state.type == PublishState.CENTRAL
        state.id == DEPLOYMENT_ID
        state.phase == PublishState.UPLOADED
    }

    def 'an automatic Maven Central deployment is awaited until it is being published'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        server.expectations {
            POST('/api/v1/publisher/upload') {
                called 1
                query 'publishingType', 'AUTOMATIC'
                query 'name', 'org.example:core:1.0.0'
                responder { code(201).body(DEPLOYMENT_ID, 'text/plain') }
            }
            POST('/api/v1/publisher/status') {
                responder { body(deployment('VALIDATING'), 'application/json') }
                responder { body(deployment('PUBLISHING'), 'application/json') }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH, centralPublishingType: 'AUTOMATIC')) { it.upload([staged.toFile()]) }

        then:
        server.verify()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.RELEASED
    }

    def 'an unsigned release is refused before anything is sent to Maven Central'() {
        given:
        staged.release('org.example', 'core', '1.0.0', false)

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('Maven Central only accepts signed releases')
        e.message.contains('5 staged files have no signature')
        multipartBodies.empty
        !Files.exists(work.resolve('publish-state.json'))
    }

    def 'a release that does not meet the requirements of Maven Central is refused before anything is sent, with every problem'() {
        given:
        staged.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        Files.delete(staged.directory.resolve('org/example/core/1.0.0/core-1.0.0-javadoc.jar'))
        Files.delete(staged.directory.resolve('org/example/core/1.0.0/core-1.0.0-javadoc.jar.asc'))
        staged.file('org/example/web/1.0.0/web-1.0.0.pom', StagedFixture.pom('org.example', 'web', '1.0.0').replaceAll('<name>web</name>', ''))

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('Maven Central would reject this release; nothing was uploaded. 2 problems:')
        e.message.contains('org.example:core:1.0.0: core-1.0.0-javadoc.jar is missing')
        e.message.contains('org.example:web:1.0.0: the pom has no <name>')
        multipartBodies.empty
        received.empty
    }

    def 'a deployment Maven Central rejects fails with its errors, and can be dropped'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        server.expectations {
            POST('/api/v1/publisher/upload') {
                responder { code(201).body(DEPLOYMENT_ID, 'text/plain') }
            }
            POST('/api/v1/publisher/status') {
                responder { body(deployment('VALIDATING'), 'application/json') }
                responder { body(deployment('FAILED', [errors: ['pkg:maven/org.example/core@1.0.0': ['Invalid signature for file: core-1.0.0.jar']]]), 'application/json') }
            }
            DELETE("/api/v1/publisher/deployment/${DEPLOYMENT_ID}") {
                called 1
                header 'Authorization', BEARER
                listener record
                responder { code(204) }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH)) { it.upload([staged.toFile()]) }

        then:
        HttpFailureException e = thrown()
        e.message.contains('Invalid signature for file: core-1.0.0.jar')

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH)) { it.drop() }

        then:
        server.verify()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.DROPPED
    }

    def 'a validated Maven Central deployment is published'() {
        given:
        new PublishState(type: PublishState.CENTRAL, id: DEPLOYMENT_ID, url: server.httpUrl, phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/api/v1/publisher/status') {
                listener record
                responder { body(deployment('VALIDATED'), 'application/json') }
                responder { body(deployment('PUBLISHING'), 'application/json') }
            }
            POST("/api/v1/publisher/deployment/${DEPLOYMENT_ID}") {
                called 1
                header 'Authorization', BEARER
                listener record
                responder { code(204) }
            }
        }

        when:
        publish(configuration()) { it.release() }

        then:
        server.verify()
        received == ['POST /api/v1/publisher/status', "POST /api/v1/publisher/deployment/${DEPLOYMENT_ID}", 'POST /api/v1/publisher/status']*.toString()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.RELEASED
    }

    def 'a Maven Central deployment that is #state is not published'() {
        given:
        new PublishState(type: PublishState.CENTRAL, id: DEPLOYMENT_ID, url: server.httpUrl, phase: PublishState.UPLOADING).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/api/v1/publisher/status') {
                listener record
                responder { body(deployment(state, [errors: errors]), 'application/json') }
            }
        }

        when:
        publish(configuration()) { it.release() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains("is ${state}; only a VALIDATED deployment can be published")
        received == ['POST /api/v1/publisher/status']

        where:
        state        | errors
        'PENDING'    | [:]
        'VALIDATING' | [:]
        'FAILED'     | ['pkg:maven/org.example/core@1.0.0': ['Missing javadoc']]
    }

    def 'a validated Maven Central deployment is dropped'() {
        given:
        new PublishState(type: PublishState.CENTRAL, id: DEPLOYMENT_ID, url: server.httpUrl, phase: PublishState.UPLOADED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/api/v1/publisher/status') {
                listener record
                responder { body(deployment('VALIDATED'), 'application/json') }
            }
            DELETE("/api/v1/publisher/deployment/${DEPLOYMENT_ID}") {
                called 1
                header 'Authorization', BEARER
                listener record
                responder { code(204) }
            }
        }

        when:
        publish(configuration()) { it.drop() }

        then:
        server.verify()
        received == ['POST /api/v1/publisher/status', "DELETE /api/v1/publisher/deployment/${DEPLOYMENT_ID}"]*.toString()
        PublishState.read(work.resolve('publish-state.json')).phase == PublishState.DROPPED
    }

    def 'a Maven Central deployment that is #state can no longer be dropped, and no drop is attempted'() {
        given:
        new PublishState(type: PublishState.CENTRAL, id: DEPLOYMENT_ID, url: server.httpUrl, phase: PublishState.RELEASED).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/api/v1/publisher/status') {
                listener record
                responder { body(deployment(state), 'application/json') }
            }
        }

        when:
        publish(configuration()) { it.drop() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('can no longer be dropped')
        e.message.contains('permanent')
        received == ['POST /api/v1/publisher/status']

        where:
        state << ['PUBLISHING', 'PUBLISHED']
    }

    def 'a Maven Central deployment named explicitly is dropped without a record of an upload'() {
        given:
        server.expectations {
            POST('/api/v1/publisher/status') {
                query 'id', 'another-deployment'
                responder { body(json([deploymentId: 'another-deployment', deploymentState: 'FAILED']), 'application/json') }
            }
            DELETE('/api/v1/publisher/deployment/another-deployment') {
                called 1
                responder { code(204) }
            }
        }

        when:
        publish(configuration(releasePublishType: PublishType.CENTRAL_PUBLISH, deploymentId: 'another-deployment')) { it.drop() }

        then:
        server.verify()
    }

    def 'the state of a Maven Central deployment is reported, with its errors'() {
        given:
        new PublishState(type: PublishState.CENTRAL, id: DEPLOYMENT_ID, url: server.httpUrl, phase: PublishState.UPLOADING).write(work.resolve('publish-state.json'))
        server.expectations {
            POST('/api/v1/publisher/status') {
                responder { body(deployment('FAILED', [errors: ['pkg:maven/org.example/core@1.0.0': ['Missing javadoc']]]), 'application/json') }
            }
        }

        when:
        String report = new RemotePublisher(configuration()).withCloseable { it.status() }

        then:
        report.startsWith("Maven Central deployment ${DEPLOYMENT_ID}: FAILED (example:1.0.0)")
        report.contains('pkg:maven/org.example/core@1.0.0: Missing javadoc')
    }

    // ------------------------------------------------------------------ what is published where

    def 'GRAILS_PUBLISH_RELEASE decides between snapshot and release when set, whatever the versions'() {
        given:
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        expectNexusUpload()

        when: 'a snapshot version is published as a release'
        publish(configuration(release: true)) { it.upload([staged.toFile()]) }

        then:
        received.first() == 'POST /service/local/staging/profiles/p1/start'
    }

    def 'a release version is published as a snapshot when GRAILS_PUBLISH_RELEASE is false'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        server.expectations {
            GET('/maven/org/example/core/maven-metadata.xml') {
                responder { code(404) }
            }
            PUT(startsWith('/maven/')) {
                listener record
                responder { code(201) }
            }
        }

        when:
        publish(configuration(release: false)) { it.upload([staged.toFile()]) }

        then:
        received.every { it.startsWith('PUT /maven/') }
    }

    def 'snapshot and release versions are not published together'() {
        given:
        staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT').release('org.example', 'web', '1.0.0')

        when:
        publish(configuration()) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('mix snapshot and release versions')
        e.message.contains('org.example:core:1.1.0-SNAPSHOT')
        e.message.contains('org.example:web:1.0.0')
    }

    def 'an upload that fails before it has a record of its own discards the record of an earlier staged release too'() {
        given: 'the record of a release that was staged and is waiting'
        new PublishState(type: PublishState.NEXUS, id: REPOSITORY_ID, url: server.httpUrl('/service/local/'), phase: PublishState.UPLOADED)
                .write(work.resolve('publish-state.json'))

        when: 'the next upload fails at once, as nothing is staged'
        publish(configuration()) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException failed = thrown()
        failed.message.contains('Nothing is staged for upload')
        !Files.exists(work.resolve('publish-state.json'))

        when: 'a release is asked for in the same build (--continue)'
        publish(configuration()) { it.release() }

        then: 'the earlier release is not touched'
        InvalidUserDataException e = thrown()
        e.message.contains('this build has no record of one')
    }

    def 'an upload of nothing is no error when the only projects are not published'() {
        given: 'what a project with grailsPublish.enabled = false leaves in its staging directory'
        Files.createDirectories(staged.toFile().toPath())
        new File(staged.toFile(), '.grails-publish-not-published').text = ''

        when:
        publish(configuration()) { it.upload([staged.toFile()]) }

        then:
        noExceptionThrown()
    }

    def 'nothing staged is an error that says what to run'() {
        when:
        publish(configuration()) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('Nothing is staged for upload')
        e.message.contains('stagePublications')
    }

    def 'a location is never assumed: #type without #variable fails before anything is sent'() {
        given:
        if (snapshot) {
            staged.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        } else {
            staged.release('org.example', 'core', '1.0.0')
        }
        Map overrides = [snapshotPublishType: type, releasePublishType: type]
        overrides[property] = null

        when:
        publish(configuration(overrides)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains("${type} needs ${variable}")
        e.message.contains('never chooses a location to publish to by itself')
        received.empty

        where:
        type                        | snapshot | property           | variable
        PublishType.MAVEN_PUBLISH   | true     | 'mavenUrl'         | 'MAVEN_PUBLISH_URL'
        PublishType.MAVEN_PUBLISH   | false    | 'mavenUrl'         | 'MAVEN_PUBLISH_URL'
        PublishType.NEXUS_PUBLISH   | true     | 'nexusSnapshotUrl' | 'NEXUS_PUBLISH_SNAPSHOT_URL'
        PublishType.NEXUS_PUBLISH   | false    | 'nexusUrl'         | 'NEXUS_PUBLISH_URL'
        PublishType.NEXUS_PUBLISH   | false    | 'nexusUsername'    | 'NEXUS_PUBLISH_USERNAME'
        PublishType.NEXUS_PUBLISH   | false    | 'nexusPassword'    | 'NEXUS_PUBLISH_PASSWORD'
        PublishType.NEXUS3_PUBLISH  | false    | 'nexus3Url'               | 'NEXUS3_PUBLISH_URL'
        PublishType.NEXUS3_PUBLISH  | false    | 'nexus3Username'          | 'NEXUS3_PUBLISH_USERNAME'
        PublishType.NEXUS3_PUBLISH  | false    | 'nexus3Password'          | 'NEXUS3_PUBLISH_PASSWORD'
        PublishType.NEXUS3_PUBLISH  | false    | 'nexus3StagingRepository' | 'NEXUS3_PUBLISH_STAGING_REPOSITORY'
        PublishType.NEXUS3_PUBLISH  | false    | 'nexus3ReleaseRepository' | 'NEXUS3_PUBLISH_RELEASE_REPOSITORY'
        PublishType.NEXUS3_PUBLISH  | true     | 'nexus3SnapshotRepository' | 'NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY'
        PublishType.CENTRAL_PUBLISH | false    | 'centralUsername'  | 'CENTRAL_PUBLISH_USERNAME'
        PublishType.CENTRAL_PUBLISH | false    | 'centralPassword'  | 'CENTRAL_PUBLISH_PASSWORD'
        PublishType.CENTRAL_PUBLISH | true     | 'centralUsername'  | 'CENTRAL_PUBLISH_USERNAME'
    }

    def 'Maven Central is the location of CENTRAL_PUBLISH unless another is configured'() {
        expect:
        new RemoteConfiguration().centralUrl == 'https://central.sonatype.com'
        new RemoteConfiguration().centralSnapshotUrl == 'https://central.sonatype.com/repository/maven-snapshots/'

        and: 'no other target has a location of its own'
        new RemoteConfiguration().mavenUrl == null
        new RemoteConfiguration().nexusUrl == null
        new RemoteConfiguration().nexusSnapshotUrl == null
        new RemoteConfiguration().nexus3Url == null
        new RemoteConfiguration().nexus3StagingRepository == null
        new RemoteConfiguration().nexus3ReleaseRepository == null
    }

    def 'plain http is refused for #url unless explicitly allowed'() {
        given:
        staged.release('org.example', 'core', '1.0.0')

        when:
        publish(configuration(releasePublishType: PublishType.MAVEN_PUBLISH, mavenUrl: url)) { it.upload([staged.toFile()]) }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains(message)

        where:
        url                                | message
        'http://repo.example.com/releases' | 'Refusing to publish to http://repo.example.com/releases over http'
        'ftp://repo.example.com/releases'  | 'Other transports, such as ftp, are not supported'
        's3://bucket/maven'                | 'Other transports, such as s3, are not supported'
    }

    def 'a repository given as a path is a directory, relative to the root project when it is not absolute'() {
        given:
        staged.release('org.example', 'core', '1.0.0')
        Path base = Files.createTempDirectory('root-project')

        when:
        publish(configuration(releasePublishType: PublishType.MAVEN_PUBLISH, mavenUrl: location(base), baseDirectory: base)) { it.upload([staged.toFile()]) }

        then:
        Files.exists(base.resolve('build/repo/org/example/core/1.0.0/core-1.0.0.jar'))

        cleanup:
        base.toFile().deleteDir()

        where:
        location << [{ Path root -> 'build/repo' }, { Path root -> root.resolve('build/repo').toString() }, { Path root -> root.resolve('build/repo').toUri().toString() }]
    }

    def 'releasing, dropping and reporting need an uploaded release'() {
        when:
        publish(configuration()) { it."${action}"() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('this build has no record of one')
        e.message.contains('GRAILS_PUBLISH_DEPLOYMENT_ID')

        where:
        action << ['release', 'drop', 'status']
    }

    def 'a release published with MAVEN_PUBLISH has nothing to release or drop'() {
        when:
        publish(configuration(releasePublishType: PublishType.MAVEN_PUBLISH, deploymentId: 'anything')) { it.drop() }

        then:
        InvalidUserDataException e = thrown()
        e.message.contains('are complete once uploaded')
    }
}
