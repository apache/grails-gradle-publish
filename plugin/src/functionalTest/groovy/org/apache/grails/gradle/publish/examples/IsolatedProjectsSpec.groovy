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
 * Publishes a multi-project build with Gradle's Isolated Projects enabled, where no project may reach into another:
 * the {@code multi-project-isolated} example, whose root project applies the root plugin and whose subprojects decide
 * for themselves whether they are published. Gradle fails a build that violates Isolated Projects, so a passing
 * build is one without violations.
 */
class IsolatedProjectsSpec extends ExampleProjectSpecification {

    static final String EXAMPLE = 'multi-project-isolated'
    static final List<String> PUBLISHED = ['core', 'extras']
    static final List<String> SUFFIXES = ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module']

    /** The tasks that ran, leaving out the skipped ones */
    private static List<String> executed(BuildResult result) {
        result.tasks.findAll { it.outcome != TaskOutcome.SKIPPED }*.path
    }

    private static List<String> publishedModules(Path repository) {
        File group = repository.resolve(EXAMPLE_GROUP_PATH).toFile()
        group.directory ? group.listFiles().findAll { it.directory }*.name.sort() : []
    }

    def "the example enables Isolated Projects"() {
        expect:
        EXAMPLES_DIR.resolve(EXAMPLE).resolve('gradle.properties').text.contains('org.gradle.unsafe.isolated-projects=true')
    }

    def "a snapshot of the projects applying the plugin is published, and the build is stored and reused"() {
        given:
        Path repository = createTempRepository('isolated-snapshots')
        GradleRunner runner = withEnvironment(setupExample(EXAMPLE), [MAVEN_PUBLISH_URL: repository.toUri().toString()])

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':core:publishMavenPublicationToGrailsStagingRepository').outcome == TaskOutcome.SUCCESS
        result.task(':extras:publishMavenPublicationToGrailsStagingRepository').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        result.output.contains('Configuration cache entry stored.')

        and: 'the project that does not apply the plugin is built, as a dependency, but not published or staged'
        publishedModules(repository) == PUBLISHED
        !result.tasks*.path.any { it.startsWith(':internal:publish') || it == ':internal:stagePublications' }

        and: 'a project dependency is published with the version of the other project'
        normalizedXml(publishedArtifact(moduleDirectory(repository, 'extras', '1.0.0-SNAPSHOT'), 'extras', '1.0.0-SNAPSHOT', '.pom'))
                .contains('<dependency><groupId>org.grails.example</groupId><artifactId>core</artifactId><version>1.0.0-SNAPSHOT</version><scope>compile</scope></dependency>')

        when:
        BuildResult reused = run(runner, 'publish')

        then:
        reused.output.contains('Configuration cache entry reused.')
        reused.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
    }

    def "a signed release is staged in Nexus 2, closed, and released by a later build"() {
        given:
        TestSigningKey key = TestSigningKey.generate(null)
        MockNexus nexus = startNexus("${EXAMPLE}:2.0.0")
        GradleRunner runner = withFastPolling(setGradleProperty('projectVersion', '2.0.0', setupExample(EXAMPLE)))
        runner = withEnvironment(runner, nexus.environment + [
                SIGNING_SECRET_KEY: key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
        ])

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        nexus.stagingRepositoryState == 'closed'
        nexus.unmatchedRequests.isEmpty()
        Map<String, byte[]> uploads = nexus.stagingUploads
        uploads.keySet().collect { it.split('/')[3] }.unique().sort() == PUBLISHED
        PUBLISHED.every { String name ->
            SUFFIXES.every { String suffix ->
                String path = "${EXAMPLE_GROUP_PATH}/${name}/2.0.0/${name}-2.0.0${suffix}"
                uploads.containsKey(path) && key.verifies(uploads[path], uploads["${path}.asc" as String])
            }
        }

        when:
        BuildResult release = run(runner, 'releasePublications')

        then: 'by the root project; the tasks of the projects, which the root covers, are skipped'
        executed(release) == [':releasePublications']
        nexus.stagingRepositoryState == 'released'
    }

    def "a signed release goes to #target, is reported on and dropped"() {
        given:
        TestSigningKey key = TestSigningKey.generate(null)
        GradleRunner runner = withFastPolling(setGradleProperty('projectVersion', '2.0.0', setupExample(EXAMPLE)))
        runner = setGradleProperty('releasePublishType', type, runner)
        Map<String, String> environment
        Closure<Boolean> dropped
        if (type == 'CENTRAL_PUBLISH') {
            MockCentral central = startCentral()
            environment = central.environment
            dropped = { central.deploymentState == 'dropped' && central.bundleFiles.keySet().any { it.endsWith('core-2.0.0.jar.asc') } }
        } else {
            MockNexus3 nexus3 = new MockNexus3().start()
            registerServer(nexus3)
            environment = nexus3.environment
            dropped = { nexus3.stagingFiles.keySet().every { !it.contains('/2.0.0/') } && nexus3.releaseFiles.isEmpty() && nexus3.createdTags.size() == 1 }
        }
        runner = withEnvironment(runner, environment + [
                SIGNING_SECRET_KEY: key.writeArmoredSecretKey(createTempRepository('key').resolve('key.asc').toFile()).text,
        ])

        when:
        run(runner, 'publish')
        BuildResult status = run(runner, 'publicationStatus')
        BuildResult drop = run(runner, 'dropPublications')

        then:
        executed(status) == [':publicationStatus']
        executed(drop) == [':dropPublications']
        dropped()

        where:
        target          | type
        'Maven Central' | 'CENTRAL_PUBLISH'
        'Nexus 3'       | 'NEXUS3_PUBLISH'
    }

    def "publishToMavenLocal works without the root project being involved"() {
        given:
        Path mavenLocal = createTempRepository('isolated-maven-local')
        GradleRunner runner = setupExample(EXAMPLE)

        when:
        BuildResult result = run(runner, 'publishToMavenLocal', "-Dmaven.repo.local=${mavenLocal}")

        then:
        result.task(':core:publishToMavenLocal').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications') == null
        publishedModules(mavenLocal) == PUBLISHED
    }

    def "one project is published on its own"() {
        given:
        Path repository = createTempRepository('isolated-snapshots')
        GradleRunner runner = withEnvironment(setupExample(EXAMPLE), [MAVEN_PUBLISH_URL: repository.toUri().toString()])

        when:
        BuildResult result = run(runner, ':core:publish')

        then:
        result.task(':core:uploadPublications').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications') == null
        publishedModules(repository) == ['core']

        when: 'the whole build is published, the projects leave the upload to the root project'
        BuildResult all = run(runner, 'publish')

        then:
        all.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        all.task(':core:uploadPublications').outcome == TaskOutcome.SKIPPED
        all.task(':extras:uploadPublications').outcome == TaskOutcome.SKIPPED
        publishedModules(repository) == PUBLISHED
    }

    def "a project that sets grailsPublish.enabled to false stays out of the build's publishing - #example"() {
        given: 'a project applying the plugin, as by a convention, without any of its settings'
        Path repository = createTempRepository('enabled-false')
        Path mavenLocal = createTempRepository('enabled-false-maven-local')
        GradleRunner runner = withEnvironment(setupExample(example), [MAVEN_PUBLISH_URL: repository.toUri().toString()])
        File buildFile = new File(runner.projectDir, 'extras/build.gradle')
        buildFile.text = buildFile.text.replaceAll(/(?s)grailsPublish \{.*?\n\}/, 'grailsPublish {\n    enabled = false\n}')
        assert !buildFile.text.contains('githubSlug')

        when:
        BuildResult result = run(runner, 'publish')

        then: 'the rest of the build is published'
        result.output.contains('Project :extras is not published: grailsPublish.enabled is false')
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publishedModules(repository) == ['core']

        when: 'the project itself is asked to publish'
        BuildResult own = run(runner, ':extras:publish', ':extras:publishToMavenLocal', "-Dmaven.repo.local=${mavenLocal}")

        then: 'nothing happens, without an error'
        own.task(':extras:uploadPublications').outcome == TaskOutcome.SKIPPED
        publishedModules(repository) == ['core']
        publishedModules(mavenLocal) == []

        where:
        example << ['multi-project-per-subproject', 'multi-project-isolated']
    }

    def "a build that does not apply the root plugin is told that every project is uploaded on its own"() {
        given:
        Path repository = createTempRepository('isolated-snapshots')
        GradleRunner runner = withEnvironment(setupExample(EXAMPLE), [MAVEN_PUBLISH_URL: repository.toUri().toString()])
        File buildFile = new File(runner.projectDir, 'build.gradle')
        assert buildFile.text.contains("id 'org.apache.grails.gradle.grails-publish-root'")
        buildFile.text = buildFile.text.replace("id 'org.apache.grails.gradle.grails-publish-root'", "id 'org.apache.grails.gradle.grails-publish-root' apply false")

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.output.contains('the root project does not apply the plugin org.apache.grails.gradle.grails-publish-root')
        result.task(':uploadPublications') == null
        result.task(':core:uploadPublications').outcome == TaskOutcome.SUCCESS
        result.task(':extras:uploadPublications').outcome == TaskOutcome.SUCCESS
        publishedModules(repository) == PUBLISHED
    }
}
