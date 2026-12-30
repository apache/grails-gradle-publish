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

/**
 * Publishes example projects to Sonatype Nexus Repository 3 with staging ({@code NEXUS3_PUBLISH}): upload into the
 * staging repository under a tag, promotion by moving what carries the tag to the release repository, and the undo.
 */
class Nexus3PublishSpec extends ExampleProjectSpecification {

    static final String ARTIFACT_ID = 'simple-library'
    static final String RELEASE_VERSION = '1.2.3'
    static final List<String> PUBLISHED_SUFFIXES = ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module']

    TestSigningKey key = TestSigningKey.generate(null)

    private MockNexus3 startNexus3() {
        MockNexus3 nexus = new MockNexus3().start()
        registerServer(nexus)
        nexus
    }

    private GradleRunner release(String example, MockNexus3 nexus, String version = RELEASE_VERSION, Map<String, String> environment = [:]) {
        GradleRunner runner = withFastPolling(setupExample(example))
        runner = setGradleProperty('projectVersion', version, runner)
        runner = setGradleProperty('releasePublishType', 'NEXUS3_PUBLISH', runner)
        withEnvironment(runner, nexus.environment + [
                SIGNING_SECRET_KEY: key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
        ] + environment)
    }

    private static String prefix(String artifactId = ARTIFACT_ID, String version = RELEASE_VERSION) {
        "org/grails/example/${artifactId}/${version}/${artifactId}-${version}"
    }

    def "a release is uploaded into the staging repository of Nexus 3 under a tag, and not released"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(ARTIFACT_ID, nexus, RELEASE_VERSION, [NEXUS3_PUBLISH_TAG: 'simple-library-1.2.3-rc1'])

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        result.output.contains('is staged in the Nexus repository maven-staging with the tag simple-library-1.2.3-rc1')
        nexus.createdTags == ['simple-library-1.2.3-rc1']
        nexus.unmatchedRequests.isEmpty()

        and: 'every artifact, signed, is in the staging repository, and nothing is in the release repository'
        Map<String, byte[]> staged = nexus.stagingFiles
        PUBLISHED_SUFFIXES.every { String suffix ->
            ['', '.asc', '.md5', '.sha1'].every { String sidecar -> staged.containsKey("${prefix()}${suffix}${sidecar}" as String) }
        }
        PUBLISHED_SUFFIXES.every { String suffix -> key.verifies(staged["${prefix()}${suffix}" as String], staged["${prefix()}${suffix}.asc" as String]) }
        nexus.releaseFiles.isEmpty()

        when: 'a later build asks where the release is'
        BuildResult status = run(runner, 'publicationStatus')

        then:
        status.tasks*.path == [':publicationStatus']
        status.output.contains('Nexus tag simple-library-1.2.3-rc1: 1 component staged in maven-staging, 0 released in maven-releases')
    }

    def "a staged release is promoted by a later build: everything with its tag moves to the release repository"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(ARTIFACT_ID, nexus)
        run(runner, 'publish')
        Set<String> stagedPaths = nexus.stagingFiles.keySet().findAll { it.contains("/${RELEASE_VERSION}/") }
        assert !stagedPaths.empty

        when:
        BuildResult release = run(runner, 'releasePublications')

        then: 'nothing is built or uploaded again'
        release.tasks*.path == [':releasePublications']
        release.output.contains('to the Nexus repository maven-releases')

        and: 'the files of the release left the staging repository for the release repository'
        nexus.releaseFiles.keySet() == stagedPaths
        !nexus.stagingFiles.keySet().any { it.contains("/${RELEASE_VERSION}/") }
        PUBLISHED_SUFFIXES.every { String suffix -> key.verifies(nexus.releaseFiles["${prefix()}${suffix}" as String], nexus.releaseFiles["${prefix()}${suffix}.asc" as String]) }
        nexus.unmatchedRequests.isEmpty()

        when: 'a released release is not dropped'
        BuildResult drop = runAndFail(runner, 'dropPublications')

        then:
        drop.output.contains('it is released and is not dropped')
        nexus.releaseFiles.keySet() == stagedPaths

        when: 'and cannot be released twice'
        BuildResult again = runAndFail(runner, 'releasePublications')

        then:
        again.output.contains('It may have been released or dropped already')
    }

    def "a staged release is dropped: everything with its tag is deleted from the staging repository"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(ARTIFACT_ID, nexus)
        run(runner, 'publish')
        String tag = nexus.createdTags.first()

        when:
        BuildResult drop = run(runner, 'dropPublications')

        then:
        drop.tasks*.path == [':dropPublications']
        drop.output.contains("tagged ${tag} from the Nexus repository maven-staging")
        !nexus.stagingFiles.keySet().any { it.contains("/${RELEASE_VERSION}/") }
        nexus.releaseFiles.isEmpty()
        nexus.tags.isEmpty()
        nexus.unmatchedRequests.isEmpty()

        when: 'the same version can then be staged again'
        run(runner, 'publish')

        then:
        nexus.stagingFiles.containsKey("${prefix()}.jar" as String)
    }

    def "a release staged by one CI job is released by another that only knows the tag"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(ARTIFACT_ID, nexus)
        run(runner, 'publish')
        String tag = nexus.createdTags.first()

        and: 'another checkout of the project, without the record of that upload'
        assert new File(runner.projectDir, 'build').deleteDir()

        when:
        BuildResult withoutTag = runAndFail(runner, 'releasePublications')

        then:
        withoutTag.output.contains('There is no uploaded release to release')

        when:
        runner = withEnvironment(runner, [GRAILS_PUBLISH_DEPLOYMENT_ID: tag])
        run(runner, 'releasePublications')

        then:
        nexus.releaseFiles.containsKey("${prefix()}.jar" as String)
        !nexus.stagingFiles.containsKey("${prefix()}.jar" as String)
    }

    def "the tag is made up from the build, the version and the time when none is configured"() {
        given:
        MockNexus3 nexus = startNexus3()

        when:
        run(release(ARTIFACT_ID, nexus), 'publish')

        then:
        nexus.createdTags.size() == 1
        nexus.createdTags.first() ==~ /simple-library-1\.2\.3-\d{14}/
    }

    def "a tag that already identifies a staged release is refused before anything is uploaded"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(ARTIFACT_ID, nexus, RELEASE_VERSION, [NEXUS3_PUBLISH_TAG: 'the-release'])
        run(runner, 'publish')
        int uploads = nexus.receivedRequests.count { it.startsWith('PUT ') }

        when:
        BuildResult second = runAndFail(runner, 'publish')

        then:
        second.output.contains('The Nexus tag the-release is already used')
        nexus.receivedRequests.count { it.startsWith('PUT ') } == uploads
    }

    def "a snapshot goes to the snapshot repository of Nexus 3 as plain files, untagged"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = withFastPolling(setupExample(ARTIFACT_ID))
        runner = setGradleProperty('snapshotPublishType', 'NEXUS3_PUBLISH', runner)
        runner = withEnvironment(runner, nexus.environment)

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        nexus.createdTags.isEmpty()
        nexus.stagingFiles.isEmpty()
        nexus.unmatchedRequests.isEmpty()
        Set<String> uploads = nexus.snapshotFiles.keySet()
        PUBLISHED_SUFFIXES.every { suffix -> hasUploadedArtifact(uploads, ARTIFACT_ID, '1.0.0-SNAPSHOT', suffix) }
        uploads.contains('org/grails/example/simple-library/maven-metadata.xml')
    }

    def "every project of a multi-project build is staged under one tag and promoted together - #example"() {
        given:
        MockNexus3 nexus = startNexus3()
        GradleRunner runner = release(example, nexus, '2.0.0', environment)

        when:
        run(runner, 'publish')

        then: 'one tag for the whole release'
        nexus.createdTags.size() == 1
        modules.every { String name -> nexus.stagingFiles.containsKey("${prefix(name, '2.0.0')}.pom" as String) }
        nexus.unmatchedRequests.isEmpty()

        when:
        run(runner, 'releasePublications')

        then: 'every module moved, signed'
        modules.every { String name ->
            String pom = "${prefix(name, '2.0.0')}.pom"
            nexus.releaseFiles.containsKey(pom) && !nexus.stagingFiles.containsKey(pom) &&
                    key.verifies(nexus.releaseFiles[pom], nexus.releaseFiles["${pom}.asc" as String])
        }

        where:
        example                            | environment                      | modules
        'multi-project-per-subproject'     | [:]                              | ['core', 'extras']
        'multi-project-grails-core-layout' | [GRAILS_PUBLISH_RELEASE: 'true'] | ['acme-core', 'acme-bom', 'acme-starter', 'acme-gradle-plugin']
    }
}
