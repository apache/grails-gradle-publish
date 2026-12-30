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
 * Publishes example projects to the Maven Central Publisher Portal ({@code CENTRAL_PUBLISH}): upload as one bundle,
 * validation, the explicit release, and the undo (drop) of a release that must not go out.
 */
class CentralPublishSpec extends ExampleProjectSpecification {

    static final String ARTIFACT_ID = 'simple-library'
    static final String RELEASE_VERSION = '1.2.3'
    static final List<String> PUBLISHED_SUFFIXES = ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module']

    TestSigningKey key = TestSigningKey.generate()

    /** A runner for a signed release of the example to the mock Portal */
    private GradleRunner release(String example, MockCentral central, String version = RELEASE_VERSION, Map<String, String> environment = [:]) {
        File keyring = key.writeSecretKeyRing(createTempRepository('keyring').resolve('secring.gpg').toFile())
        GradleRunner runner = withFastPolling(setupExample(example))
        runner = setGradleProperty('projectVersion', version, runner)
        runner = setGradleProperty('releasePublishType', 'CENTRAL_PUBLISH', runner)
        withEnvironment(runner, central.environment + [
                SIGNING_KEY       : key.keyId,
                SIGNING_KEYRING   : keyring.absolutePath,
                SIGNING_PASSPHRASE: key.passphrase,
        ] + environment)
    }

    def "a release is uploaded to Maven Central as one signed bundle, validated, and not published"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central)

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':signMavenPublication').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        result.output.contains("Maven Central created the deployment ${MockCentral.DEPLOYMENT_ID}")
        result.output.contains('is validated and ready to be verified')

        and: 'one bundle was uploaded, named after the module, for a release managed by the user'
        central.uploadCount == 1
        central.uploadParameters == [name: "org.grails.example:${ARTIFACT_ID}:${RELEASE_VERSION}", publishingType: 'USER_MANAGED']
        central.deploymentState == 'VALIDATED'
        central.unmatchedRequests.isEmpty()

        and: 'the bundle holds every artifact with its signature and the checksums Maven Central requires, in Maven layout'
        Map<String, byte[]> files = central.bundleFiles
        String prefix = "org/grails/example/${ARTIFACT_ID}/${RELEASE_VERSION}/${ARTIFACT_ID}-${RELEASE_VERSION}"
        PUBLISHED_SUFFIXES.every { String suffix ->
            ['', '.asc', '.md5', '.sha1'].every { String sidecar -> files.containsKey("${prefix}${suffix}${sidecar}" as String) }
        }
        PUBLISHED_SUFFIXES.every { String suffix -> key.verifies(files["${prefix}${suffix}" as String], files["${prefix}${suffix}.asc" as String]) }

        and: 'without repository metadata, which Maven Central maintains itself, and without checksums of signatures'
        !files.keySet().any { it.contains('maven-metadata.xml') }
        !files.keySet().any { it.contains('.asc.') }

        and: 'the pom carries what Maven Central requires of one'
        String pom = normalizedXml(new String(files["${prefix}.pom" as String], 'UTF-8'))
        pom.contains('<name>Simple Library</name>')
        pom.contains('<description>')
        pom.contains('<url>https://github.com/apache/grails-gradle-publish</url>')
        pom.contains('<licenses><license><name>')
        pom.contains('<developers><developer>')
        pom.contains('<scm><connection>')
    }

    def "a validated release is published to Maven Central by a later build"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central)
        run(runner, 'publish')
        assert central.deploymentState == 'VALIDATED'

        when:
        BuildResult status = run(runner, 'publicationStatus')

        then:
        status.tasks*.path == [':publicationStatus']
        status.output.contains("Maven Central deployment ${MockCentral.DEPLOYMENT_ID}: VALIDATED")

        when:
        BuildResult release = run(runner, 'releasePublications')

        then: 'nothing is built or uploaded again'
        release.tasks*.path == [':releasePublications']
        release.output.contains('This cannot be undone.')
        central.deploymentState in ['PUBLISHING', 'PUBLISHED']
        central.uploadCount == 1
        central.unmatchedRequests.isEmpty()

        when: 'a published release can no longer be dropped'
        BuildResult drop = runAndFail(runner, 'dropPublications')

        then:
        drop.output.contains('can no longer be dropped')
        central.deploymentState in ['PUBLISHING', 'PUBLISHED']
        !central.receivedRequests.any { it.startsWith('DELETE') }
    }

    def "a release uploaded by mistake is dropped from Maven Central, and can then be uploaded again"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central)
        run(runner, 'publish')
        assert central.deploymentState == 'VALIDATED'

        when:
        BuildResult drop = run(runner, 'dropPublications')

        then:
        drop.tasks*.path == [':dropPublications']
        drop.output.contains("The Maven Central deployment ${MockCentral.DEPLOYMENT_ID} is dropped")
        central.deploymentState == 'dropped'
        central.receivedRequests.contains("DELETE /api/v1/publisher/deployment/${MockCentral.DEPLOYMENT_ID}" as String)
        central.unmatchedRequests.isEmpty()

        when: 'a dropped release cannot be released'
        BuildResult release = runAndFail(runner, 'releasePublications')

        then:
        release.output.contains('may have been dropped')
    }

    def "a release dropped from another CI job only needs the deployment id"() {
        given: 'a release uploaded by one build'
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central)
        run(runner, 'publish')

        and: 'another checkout of the project, without the record of that upload'
        assert new File(runner.projectDir, 'build').deleteDir()

        when:
        BuildResult withoutId = runAndFail(runner, 'dropPublications')

        then:
        withoutId.output.contains('There is no uploaded release to drop')
        withoutId.output.contains('GRAILS_PUBLISH_DEPLOYMENT_ID')

        when:
        runner = withEnvironment(runner, [GRAILS_PUBLISH_DEPLOYMENT_ID: MockCentral.DEPLOYMENT_ID])
        run(runner, 'dropPublications')

        then:
        central.deploymentState == 'dropped'
    }

    def "a release Maven Central rejects fails the build with its errors, and is dropped"() {
        given:
        MockCentral central = new MockCentral(validationErrors: ['pkg:maven/org.grails.example/simple-library@1.2.3': ['Invalid signature for file: simple-library-1.2.3.jar']]).start()
        registerServer(central)
        GradleRunner runner = release(ARTIFACT_ID, central)

        when:
        BuildResult result = runAndFail(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.FAILED
        result.output.contains("Maven Central rejected the deployment ${MockCentral.DEPLOYMENT_ID}")
        result.output.contains('pkg:maven/org.grails.example/simple-library@1.2.3: Invalid signature for file: simple-library-1.2.3.jar')
        central.deploymentState == 'FAILED'

        when:
        run(runner, 'dropPublications')

        then:
        central.deploymentState == 'dropped'
    }

    def "an unsigned release is refused before anything is sent to Maven Central"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central, RELEASE_VERSION, [GRAILS_PUBLISH_SIGN: 'false'])

        when:
        BuildResult result = runAndFail(runner, 'publish')

        then:
        result.output.contains('Signing is disabled (GRAILS_PUBLISH_SIGN=false): the release is published unsigned.')
        result.task(':uploadPublications').outcome == TaskOutcome.FAILED
        result.output.contains('Maven Central only accepts signed releases')
        central.uploadCount == 0
        central.receivedRequests.isEmpty()
        central.unmatchedRequests.isEmpty()
    }

    def "an automatic release is published by Maven Central as soon as it is validated"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central, RELEASE_VERSION, [CENTRAL_PUBLISH_PUBLISHING_TYPE: 'AUTOMATIC', CENTRAL_PUBLISH_DESCRIPTION: 'simple library release'])

        when:
        BuildResult result = run(runner, 'publish')

        then:
        central.uploadParameters == [name: 'simple library release', publishingType: 'AUTOMATIC']
        central.deploymentState in ['PUBLISHING', 'PUBLISHED']
        result.output.contains('It can no longer be dropped.')
    }

    def "a snapshot goes to the snapshot repository of Maven Central as plain files, unsigned"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = withFastPolling(setupExample(ARTIFACT_ID))
        runner = setGradleProperty('snapshotPublishType', 'CENTRAL_PUBLISH', runner)
        runner = withEnvironment(runner, central.environment)

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        central.uploadCount == 0
        central.deploymentState == 'not created'
        central.unmatchedRequests.isEmpty()

        and:
        Set<String> uploads = central.snapshotUploads.keySet()
        PUBLISHED_SUFFIXES.every { suffix -> hasUploadedArtifact(uploads, ARTIFACT_ID, '1.0.0-SNAPSHOT', suffix) }
        uploads.contains('org/grails/example/simple-library/1.0.0-SNAPSHOT/maven-metadata.xml')
        uploads.contains('org/grails/example/simple-library/maven-metadata.xml')
        !uploads.any { it.endsWith('.asc') }
    }

    def "the wrong token is refused by Maven Central and the build says so, without printing it"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central, RELEASE_VERSION, [CENTRAL_PUBLISH_PASSWORD: 'not-the-token'])

        when:
        BuildResult result = runAndFail(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.FAILED
        result.output.contains('upload the bundle to Maven Central')
        !result.output.contains('not-the-token')
        central.uploadCount == 0
    }

    def "every project of a multi-project build goes to Maven Central in one deployment - #example"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release(example, central, '2.0.0', environment)

        when:
        BuildResult result = run(runner, 'publish')

        then: 'one bundle, so the release is validated, published or dropped as a whole'
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        central.uploadCount == 1
        central.deploymentState == 'VALIDATED'
        central.unmatchedRequests.isEmpty()

        and:
        Map<String, byte[]> files = central.bundleFiles
        modules.every { String name ->
            String path = "org/grails/example/${name}/2.0.0/${name}-2.0.0.pom"
            assert files.containsKey(path): "missing ${path} in ${files.keySet()}"
            key.verifies(files[path], files["${path}.asc" as String])
        }

        and: 'the deployment is named after the build, since it holds several modules'
        central.uploadParameters.name == "${example}:2.0.0"

        where:
        example                            | environment                      | modules
        'multi-project-per-subproject'     | [:]                              | ['core', 'extras']
        'multi-project-root-configured'    | [:]                              | ['core', 'web']
    }

    def "a build with a dependency-only project that publishes no sources and javadoc jars is refused as a whole"() {
        given: 'the grails-core layout, whose starter disables its sources and javadoc jars'
        MockCentral central = startCentral()
        GradleRunner runner = release('multi-project-grails-core-layout', central, '2.0.0', [GRAILS_PUBLISH_RELEASE: 'true'])

        when:
        BuildResult result = runAndFail(runner, 'publish')

        then: 'Maven Central requires both next to every jar, so nothing of the build is uploaded'
        result.task(':uploadPublications').outcome == TaskOutcome.FAILED
        result.output.contains('Maven Central would reject this release; nothing was uploaded. 2 problems:')
        result.output.contains('org.grails.example:acme-starter:2.0.0: acme-starter-2.0.0-sources.jar is missing; Maven Central requires it next to the jar')
        result.output.contains('org.grails.example:acme-starter:2.0.0: acme-starter-2.0.0-javadoc.jar is missing; Maven Central requires it next to the jar')
        central.uploadCount == 0
    }

    def "a Gradle plugin and its marker meet the requirements of Maven Central"() {
        given:
        MockCentral central = startCentral()
        GradleRunner runner = release('gradle-plugin', central, '2.0.0')

        when:
        run(runner, 'publish')

        then:
        central.deploymentState == 'VALIDATED'
        Map<String, byte[]> files = central.bundleFiles

        and: 'the marker of the plugin carries the description of the project, which Gradle does not write for a marker'
        String markerPath = files.keySet().find { it.endsWith('.gradle.plugin-2.0.0.pom') }
        markerPath != null
        String marker = normalizedXml(new String(files[markerPath], 'UTF-8'))
        marker.contains('<url>https://github.com/apache/grails-gradle-publish</url>')
        marker.contains('<licenses><license><name>The Apache Software License, Version 2.0</name><url>https://www.apache.org/licenses/LICENSE-2.0.txt</url>')
        marker.contains('<developers><developer><id>jdaugherty</id><name>James Daugherty</name></developer></developers>')
        marker.contains('<scm><connection>scm:git@github.com:apache/grails-gradle-publish.git</connection>')
        marker.contains('<name>')
        marker.contains('<description>')
        key.verifies(files[markerPath], files["${markerPath}.asc" as String])
    }

    def "a release Maven Central would reject is refused before anything is uploaded, naming every problem"() {
        given: 'a project that disables its sources and javadoc jars, which drops them from the publication'
        MockCentral central = startCentral()
        GradleRunner runner = release(ARTIFACT_ID, central)
        new File(runner.projectDir, 'build.gradle') << '''
            // by type: the plugin adds the two tasks once the project is evaluated, unless the build has them already
            tasks.withType(Jar).configureEach {
                if (name in ['javadocJar', 'sourcesJar']) {
                    enabled = false
                }
            }
        '''.stripIndent()

        when:
        BuildResult result = runAndFail(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.FAILED
        result.output.contains('Maven Central would reject this release; nothing was uploaded. 2 problems:')
        result.output.contains("org.grails.example:${ARTIFACT_ID}:${RELEASE_VERSION}: ${ARTIFACT_ID}-${RELEASE_VERSION}-sources.jar is missing; Maven Central requires it next to the jar")
        result.output.contains("org.grails.example:${ARTIFACT_ID}:${RELEASE_VERSION}: ${ARTIFACT_ID}-${RELEASE_VERSION}-javadoc.jar is missing; Maven Central requires it next to the jar")
        central.uploadCount == 0
        central.receivedRequests.isEmpty()
    }
}
