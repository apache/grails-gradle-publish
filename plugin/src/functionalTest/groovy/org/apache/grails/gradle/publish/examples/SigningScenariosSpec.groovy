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

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

import java.nio.file.Path

/**
 * Every way a release can be signed (or deliberately not signed), each proven by verifying the published signatures
 * against the public key. Signing with the local gpg command is covered by ContainerizedReleaseSpec, in a container.
 */
class SigningScenariosSpec extends ExampleProjectSpecification {

    static final String ARTIFACT_ID = 'simple-library'
    static final String RELEASE_VERSION = '1.2.3'
    static final List<String> PUBLISHED_SUFFIXES = ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module']

    private GradleRunner release(Path repository, Map<String, String> environment, String example = ARTIFACT_ID) {
        GradleRunner runner = setupExample(example)
        runner = setGradleProperty('projectVersion', RELEASE_VERSION, runner)
        runner = setGradleProperty('releasePublishType', 'MAVEN_PUBLISH', runner)
        withEnvironment(runner, [MAVEN_PUBLISH_URL: repository.toUri().toString()] + environment)
    }

    private boolean everyFileIsSigned(Path repository, TestSigningKey key, String artifactId = ARTIFACT_ID) {
        Path module = moduleDirectory(repository, artifactId, RELEASE_VERSION)
        PUBLISHED_SUFFIXES.every { String suffix ->
            File file = module.resolve("${artifactId}-${RELEASE_VERSION}${suffix}").toFile()
            File signature = new File(file.path + '.asc')
            assert file.file: "${file} was not published"
            assert signature.file: "${file} has no signature"
            key.verifies(file, signature)
        }
    }

    def "an armored key from the environment signs in process - #description"() {
        given:
        TestSigningKey key = TestSigningKey.generate(passphrase)
        String armored = key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text
        Path repository = createTempRepository('signed-release')
        Map<String, String> environment = [SIGNING_SECRET_KEY: armored]
        if (passphrase != null) {
            environment.SIGNING_PASSPHRASE = passphrase
        }
        if (withKeyId) {
            environment.SIGNING_KEY = key.keyId
        }

        when:
        BuildResult result = run(release(repository, environment), 'publish')

        then: 'no gpg command and no keyring file are involved'
        result.output.contains('A signing key (SIGNING_SECRET_KEY) has been specified. Using java to sign.')
        !result.output.contains('gpgCommand')
        result.task(':signMavenPublication').outcome == TaskOutcome.SUCCESS
        everyFileIsSigned(repository, key)

        and: 'the key is not printed'
        !result.output.contains('BEGIN PGP PRIVATE KEY BLOCK')

        where:
        description                              | passphrase       | withKeyId
        'with a passphrase and the key id'       | 'correct horse'  | true
        'with a passphrase, without the key id'  | 'correct horse'  | false
        'without a passphrase, with the key id'  | null             | true
        'without a passphrase or key id'         | null             | false
    }

    def "a keyring file signs in process - #description"() {
        given:
        TestSigningKey key = TestSigningKey.generate(passphrase)
        File keyring = key.writeSecretKeyRing(createTempRepository('keyring').resolve('secring.gpg').toFile())
        Path repository = createTempRepository('signed-release')
        Map<String, String> environment = [SIGNING_KEY: key.keyId, SIGNING_KEYRING: keyring.absolutePath]
        if (passphrase != null) {
            environment.SIGNING_PASSPHRASE = passphrase
        }

        when:
        BuildResult result = run(release(repository, environment), 'publish')

        then:
        result.output.contains('Keyring file has been specified. Using java to sign.')
        result.task(':signMavenPublication').outcome == TaskOutcome.SUCCESS
        everyFileIsSigned(repository, key)

        where:
        description            | passphrase
        'with a passphrase'    | 'correct horse'
        'without a passphrase' | null
    }

    def "an armored key takes precedence over a keyring file"() {
        given:
        TestSigningKey armoredKey = TestSigningKey.generate(null)
        TestSigningKey keyringKey = TestSigningKey.generate(null)
        File keyring = keyringKey.writeSecretKeyRing(createTempRepository('keyring').resolve('secring.gpg').toFile())
        Path repository = createTempRepository('signed-release')

        when:
        run(release(repository, [
                SIGNING_SECRET_KEY: armoredKey.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
                SIGNING_KEYRING   : keyring.absolutePath,
                SIGNING_KEY       : armoredKey.keyId,
        ]), 'publish')

        then:
        everyFileIsSigned(repository, armoredKey)
    }

    def "the wrong passphrase fails the build before anything is published - #description"() {
        given:
        TestSigningKey key = TestSigningKey.generate('correct horse')
        Path repository = createTempRepository('signed-release')
        Map<String, String> environment = [SIGNING_KEY: key.keyId, SIGNING_PASSPHRASE: 'battery staple']
        if (armored) {
            environment.SIGNING_SECRET_KEY = key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text
        } else {
            environment.SIGNING_KEYRING = key.writeSecretKeyRing(createTempRepository('keyring').resolve('secring.gpg').toFile()).absolutePath
        }

        when:
        BuildResult result = runAndFail(release(repository, environment), 'publish')

        then:
        result.task(':uploadPublications') == null
        !repository.toFile().list()
        !result.output.contains('battery staple')

        where:
        description      | armored
        'armored key'    | true
        'keyring file'   | false
    }

    def "GRAILS_PUBLISH_SIGN=false publishes a release unsigned, without any key"() {
        given:
        Path repository = createTempRepository('unsigned-release')

        when:
        BuildResult result = run(release(repository, [GRAILS_PUBLISH_SIGN: 'false']), 'publish')

        then:
        result.output.contains('Signing is disabled (GRAILS_PUBLISH_SIGN=false): the release is published unsigned.')
        result.task(':signMavenPublication').outcome == TaskOutcome.SKIPPED
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS

        and:
        List<String> files = publishedFileNames(moduleDirectory(repository, ARTIFACT_ID, RELEASE_VERSION))
        PUBLISHED_SUFFIXES.every { suffix -> files.contains("${ARTIFACT_ID}-${RELEASE_VERSION}${suffix}" as String) }
        !files.any { it.endsWith('.asc') }
    }

    def "a release without any signing key fails with what to configure, before anything is published"() {
        given:
        Path repository = createTempRepository('unsigned-release')

        when:
        BuildResult result = runAndFail(release(repository, [:]), 'publish')

        then:
        result.output.contains('A signing key is required to sign a release.')
        result.output.contains('SIGNING_SECRET_KEY')
        result.output.contains('GRAILS_PUBLISH_SIGN=false')
        result.task(':uploadPublications') == null
        !repository.toFile().list()
    }

    def "a build that configures its own signatory is left alone"() {
        given: 'a build choosing its key itself, with Gradle\'s own signing configuration'
        TestSigningKey key = TestSigningKey.generate(null)
        TestSigningKey ignored = TestSigningKey.generate(null)
        Path repository = createTempRepository('signed-release')
        GradleRunner runner = release(repository, [
                // what the plugin would otherwise sign with
                SIGNING_SECRET_KEY: ignored.writeArmoredSecretKey(createTempRepository('key').resolve('ignored.asc').toFile()).text,
                BUILD_SIGNING_KEY : key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
        ])
        new File(runner.projectDir, 'build.gradle') << '''
            pluginManager.withPlugin('signing') {
                signing {
                    useInMemoryPgpKeys(providers.environmentVariable('BUILD_SIGNING_KEY').get(), '')
                }
            }
        '''.stripIndent()

        when:
        run(runner, 'publish')

        then:
        everyFileIsSigned(repository, key)
    }

    def "every publication of every project is signed with the same key - #example"() {
        given:
        TestSigningKey key = TestSigningKey.generate(null)
        Path repository = createTempRepository('signed-release')
        GradleRunner runner = release(repository, [
                SIGNING_SECRET_KEY    : key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
                GRAILS_PUBLISH_RELEASE: 'true',
        ], example)

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.output.count('A signing key (SIGNING_SECRET_KEY) has been specified. Using java to sign.') == 1
        List<File> published = []
        repository.toFile().eachFileRecurse { File file ->
            if (file.file && !file.name.startsWith('maven-metadata') && !(file.name ==~ /.*\.(asc|md5|sha1|sha256|sha512)$/)) {
                published << file
            }
        }
        published.size() >= minimumFiles
        published.findAll { File file -> !new File(file.path + '.asc').file || !key.verifies(file, new File(file.path + '.asc')) } == []

        where:
        example                            | minimumFiles
        'multi-project-per-subproject'     | 10
        'multi-project-grails-core-layout' | 14
        'additional-publication'           | 8
        'gradle-plugin'                    | 6
    }
}
