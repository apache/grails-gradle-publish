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
package org.apache.grails.gradle.publish

import org.apache.commons.io.FileUtils
import org.apache.grails.gradle.publish.examples.ExampleProjectSpecification
import org.apache.grails.gradle.publish.examples.MockNexus
import org.apache.grails.gradle.publish.examples.TestSigningKey
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

import java.nio.file.Files
import java.nio.file.Path

/**
 * This repository publishes the plugin with the plugin itself: the plugin project only stages its publications, and
 * the build in {@code release/} includes the plugin build, so that Gradle builds the plugin from its sources, and
 * uploads what was staged with the root plugin.
 *
 * The build files and the sources of the plugin are copied to a scratch directory and released from there, to a mock
 * Nexus, so the release build of this repository is proven before a real release needs it.
 */
class SelfReleaseSpec extends ExampleProjectSpecification {

    static final Path REPOSITORY = Path.of('..').toAbsolutePath().normalize()
    static final String GROUP_PATH = 'org/apache/grails/gradle'
    static final String VERSION = '9.8.7'

    /** What a build of the plugin needs: the build files and the main sources, without tests, examples or build output */
    private Path copyOfThisRepository() {
        Path checkout = createProjectDir('grails-gradle-publish-checkout')
        ['settings.gradle', 'build.gradle', 'gradle.properties'].each { String file ->
            Files.copy(REPOSITORY.resolve(file), checkout.resolve(file))
        }
        FileFilter withoutBuildOutput = { File file -> !(file.directory && file.name in ['build', '.gradle']) } as FileFilter
        ['gradle', 'buildSrc', 'release'].each { String directory ->
            FileUtils.copyDirectory(REPOSITORY.resolve(directory).toFile(), checkout.resolve(directory).toFile(), withoutBuildOutput)
        }
        Files.createDirectories(checkout.resolve('plugin/src'))
        Files.copy(REPOSITORY.resolve('plugin/build.gradle'), checkout.resolve('plugin/build.gradle'))
        FileUtils.copyDirectory(REPOSITORY.resolve('plugin/src/main').toFile(), checkout.resolve('plugin/src/main').toFile())
        checkout
    }

    /** The release build, run without the plugin of this test run on its classpath: it must build the plugin itself */
    private BuildResult release(Path checkout, MockNexus nexus, Map<String, String> environment, String... tasks) {
        GradleRunner.create()
                .withTestKitDir(testKitDirectory.toFile())
                .withProjectDir(checkout.resolve('release').toFile())
                .withEnvironment(nexus.environment + environment + [
                        GRAILS_PUBLISH_RELEASE                                        : 'true',
                        ORG_GRADLE_PROJECT_projectVersion                             : VERSION,
                        ORG_GRADLE_PROJECT_grailsPublishPollIntervalMillis            : '50',
                        ORG_GRADLE_PROJECT_grailsPublishRetryDelayMillis              : '50',
                        ORG_GRADLE_PROJECT_grailsPublishTransitionTimeoutSeconds      : '60',
                ])
                // the build of this repository is not run with the configuration cache
                .withArguments(tasks.toList() + ['--stacktrace', '--no-configuration-cache', '--no-build-cache'] + nexus.trustArguments)
                .forwardOutput()
                .build()
    }

    def "the plugin is released by the release build of this repository, built from its sources and signed in process"() {
        given: 'a key without a passphrase, as the release of this repository uses'
        TestSigningKey key = TestSigningKey.generate(null)
        String armoredKey = key.writeArmoredSecretKey(createTempRepository('release-key').resolve('release-key.asc').toFile()).text
        String description = "grails-gradle-publish:${VERSION}"
        MockNexus nexus = startNexus(description)
        Path checkout = copyOfThisRepository()

        when: 'the release is published'
        BuildResult publish = release(checkout, nexus, [SIGNING_SECRET_KEY: armoredKey], 'publish')

        then: 'the plugin was built from the sources, staged by its own build, and uploaded by the root plugin'
        publish.task(':grails-gradle-publish:grails-publish:compileGroovy').outcome == TaskOutcome.SUCCESS
        publish.task(':grails-gradle-publish:grails-publish:publishAllPublicationsToStagingRepository').outcome == TaskOutcome.SUCCESS
        publish.task(':uploadPublications').outcome == TaskOutcome.SUCCESS

        and: 'one staging repository holds the plugin and the marker of each plugin id, signed, and is closed'
        nexus.createdStagingRepositoryDescriptions == [description]
        nexus.stagingRepositoryState == 'closed'
        Map<String, byte[]> uploads = nexus.stagingUploads
        List<String> expected = ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module'].collect { String suffix ->
            "${GROUP_PATH}/grails-publish/${VERSION}/grails-publish-${VERSION}${suffix}" as String
        } + ['org.apache.grails.gradle.grails-publish', 'org.apache.grails.gradle.grails-publish-root'].collect { String id ->
            "${id.replace('.', '/')}/${id}.gradle.plugin/${VERSION}/${id}.gradle.plugin-${VERSION}.pom" as String
        }
        expected.every { String path ->
            assert uploads.containsKey(path): "missing upload ${path} in ${uploads.keySet()}"
            key.verifies(uploads[path], uploads["${path}.asc" as String])
        }
        nexus.unmatchedRequests.isEmpty()

        when: 'the staged release is released by a later build, which needs no key'
        BuildResult released = release(checkout, nexus, [:], 'releasePublications')

        then:
        released.task(':releasePublications').outcome == TaskOutcome.SUCCESS
        nexus.stagingRepositoryState == 'released'
    }

    def "a staged release of the plugin is dropped by the release build"() {
        given:
        TestSigningKey key = TestSigningKey.generate(null)
        String armoredKey = key.writeArmoredSecretKey(createTempRepository('release-key').resolve('release-key.asc').toFile()).text
        MockNexus nexus = startNexus("grails-gradle-publish:${VERSION}")
        Path checkout = copyOfThisRepository()
        release(checkout, nexus, [SIGNING_SECRET_KEY: armoredKey], 'publish')

        when:
        BuildResult dropped = release(checkout, nexus, [:], 'dropPublications')

        then:
        dropped.task(':dropPublications').outcome == TaskOutcome.SUCCESS
        nexus.stagingRepositoryState == 'dropped'
    }
}
