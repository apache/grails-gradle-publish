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

import org.apache.grails.gradle.publish.examples.MockNexus
import org.apache.grails.gradle.publish.examples.TestSigningKey
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Shared

/**
 * Publishes every multi-project layout the plugin supports, end to end: which projects of a build are published is
 * decided by where the plugin is applied, and exactly those projects, no others, reach the repository. Each layout
 * exists with the plugin applied the legacy way ({@code apply plugin:}) and through a {@code plugins} block, and is
 * published as a snapshot to a Maven repository and as a signed release to Nexus staging.
 */
class MultiProjectPublishSpec extends GradleSpecification {

    static final String GROUP_PATH = 'org/grails/example'

    /** layout, the directory to run in (for a nested build), and the artifact ids it publishes */
    static final List<List> LAYOUTS = [
            ['child-project-with-unrelated-parent', ['subproject1']],
            ['multi-project-no-subproject-build-gradle-publish-all', ['subproject1', 'subproject2']],
            ['multi-project-no-subproject-build-gradle-publish-per-project', ['subproject1']],
            ['multi-project-parent-child-setup-per-project-child-published', ['subproject2']],
            ['multi-project-parent-child-setup-per-project-parent-published', ['subproject1']],
            ['multi-project-with-subproject-gradle', ['subproject2']],
    ]

    @Shared
    TestSigningKey key

    @Shared
    File keyring

    List<File> toCleanup = []
    List<MockNexus> servers = []

    void setupSpec() {
        key = TestSigningKey.generate(null)
        keyring = key.writeSecretKeyRing(new File(File.createTempDir('multi-project-signing'), 'secring.gpg'))
    }

    void cleanup() {
        servers*.close()
        toCleanup.each { it.deleteDir() }
    }

    void cleanupSpec() {
        keyring.parentFile.deleteDir()
    }

    private static boolean exists(String style, String layout) {
        new File("src/functionalTest/resources/publish-projects/${style}/${layout}").directory
    }

    /** The artifact ids found in a repository directory */
    private static List<String> publishedModules(File repository) {
        File group = new File(repository, GROUP_PATH)
        group.directory ? group.listFiles().findAll { it.directory }*.name.sort() : []
    }

    def "a snapshot of exactly the projects applying the plugin is published - #style - #layout"() {
        given:
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        GradleRunner runner = setupTestResourceProject(style, layout)
        runner = setGradleProperty('projectVersion', '0.0.1-SNAPSHOT', runner)
        runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), runner)

        when:
        BuildResult result = executeTask('publish', runner)

        then: 'the root project uploads, whichever project applied the plugin'
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS

        and: 'only the projects that apply the plugin are published'
        publishedModules(repository) == modules
        modules.every { String module ->
            File version = new File(repository, "${GROUP_PATH}/${module}/0.0.1-SNAPSHOT")
            ['.jar', '.pom', '.module', '-sources.jar', '-javadoc.jar'].every { String suffix ->
                version.listFiles().any { it.name ==~ /${module}-0\.0\.1-\d{8}\.\d{6}-1${suffix.replace('.', '\\.')}/ }
            } && new File(version, 'maven-metadata.xml').file && new File(version.parentFile, 'maven-metadata.xml').file
        }

        and: 'projects that do not apply the plugin are not even staged'
        !result.tasks*.path.any { String path -> path.endsWith(':stagePublications') && !modules.any { path == ":${it}:stagePublications" || path == ':stagePublications' } }

        where:
        [style, layout, modules] << ['legacy-apply', 'plugins-block'].collectMany { String candidate ->
            LAYOUTS.findAll { exists(candidate, it[0] as String) }.collect { [candidate, it[0], it[1]] }
        }
    }

    def "a signed release of exactly the projects applying the plugin is staged in Nexus and closed - #style - #layout"() {
        given:
        MockNexus nexus = new MockNexus("${layout}:0.0.1").start()
        servers << nexus
        GradleRunner runner = setupTestResourceProject(style, layout)
        runner = setGradleProperty('projectVersion', '0.0.1', runner)
        runner = setGradleProperty('grailsPublishPollIntervalMillis', '50', runner)
        runner = setGradleProperty('grailsPublishTransitionTimeoutSeconds', '60', runner)
        (nexus.environment + [SIGNING_KEY: key.keyId, SIGNING_KEYRING: keyring.absolutePath]).each { String name, String value ->
            runner = addEnvironmentVariable(name, value, runner)
        }

        when:
        BuildResult result = executeTask('publish', nexus.trustArguments, runner)

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        nexus.createdStagingRepositoryDescriptions == ["${layout}:0.0.1" as String]
        nexus.stagingRepositoryState == 'closed'
        nexus.unmatchedRequests.isEmpty()

        and: 'only the projects that apply the plugin are in the staging repository, signed'
        Map<String, byte[]> uploads = nexus.stagingUploads
        uploads.keySet().collect { it.split('/')[3] }.unique().sort() == modules
        modules.every { String module ->
            ['.jar', '.pom', '.module', '-sources.jar', '-javadoc.jar'].every { String suffix ->
                String path = "${GROUP_PATH}/${module}/0.0.1/${module}-0.0.1${suffix}"
                assert uploads.containsKey(path): "missing ${path}"
                key.verifies(uploads[path], uploads["${path}.asc" as String])
            }
        }

        when: 'the release is released by a later build'
        BuildResult release = executeTask('releasePublications', nexus.trustArguments, runner)

        then:
        release.task(':releasePublications').outcome == TaskOutcome.SUCCESS
        nexus.stagingRepositoryState == 'released'

        where:
        [style, layout, modules] << ['legacy-apply', 'plugins-block'].collectMany { String candidate ->
            LAYOUTS.findAll { exists(candidate, it[0] as String) }.collect { [candidate, it[0], it[1]] }
        }
    }

    def "one project of a build is published on its own with its own publish task - #style"() {
        given:
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        GradleRunner runner = setupTestResourceProject(style, 'multi-project-no-subproject-build-gradle-publish-all')
        runner = setGradleProperty('projectVersion', '0.0.1-SNAPSHOT', runner)
        runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), runner)

        when: 'one of the two published projects is published'
        BuildResult result = executeTask(':subproject2:publish', runner)

        then: 'only that project is staged and uploaded, by its own task; the root project is not involved'
        result.task(':subproject2:uploadPublications').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications') == null
        !result.tasks*.path.any { it.startsWith(':subproject1:') && it.contains('ublish') }
        publishedModules(repository) == ['subproject2']

        when: 'the whole build is published'
        BuildResult all = executeTask('publish', runner)

        then: 'the root project uploads everything together, and the projects do not upload a second time'
        all.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        all.task(':subproject1:uploadPublications').outcome == TaskOutcome.SKIPPED
        all.task(':subproject2:uploadPublications').outcome == TaskOutcome.SKIPPED
        publishedModules(repository) == ['subproject1', 'subproject2']

        and: 'subproject2 was uploaded twice in total, subproject1 once'
        new File(repository, "${GROUP_PATH}/subproject2/0.0.1-SNAPSHOT").listFiles().count { it.name ==~ /subproject2-0\.0\.1-[0-9.]+-\d+\.pom/ } == 2
        new File(repository, "${GROUP_PATH}/subproject1/0.0.1-SNAPSHOT").listFiles().count { it.name ==~ /subproject1-0\.0\.1-[0-9.]+-\d+\.pom/ } == 1

        where:
        style << ['legacy-apply']
    }

    def "one project of a build is released, reported on and dropped on its own"() {
        given:
        MockNexus nexus = new MockNexus('org.grails.example:subproject2:0.0.1').start()
        servers << nexus
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')
        runner = setGradleProperty('projectVersion', '0.0.1', runner)
        runner = setGradleProperty('grailsPublishPollIntervalMillis', '50', runner)
        runner = setGradleProperty('grailsPublishTransitionTimeoutSeconds', '60', runner)
        (nexus.environment - [NEXUS_PUBLISH_DESCRIPTION: nexus.repositoryDescription] + [SIGNING_KEY: key.keyId, SIGNING_KEYRING: keyring.absolutePath]).each { String name, String value ->
            runner = addEnvironmentVariable(name, value, runner)
        }

        when:
        BuildResult publish = executeTask(':subproject2:publish', nexus.trustArguments, runner)

        then: 'the staging repository holds that project only, and is named after it'
        publish.task(':subproject2:uploadPublications').outcome == TaskOutcome.SUCCESS
        publish.task(':uploadPublications') == null
        nexus.createdStagingRepositoryDescriptions == ['org.grails.example:subproject2:0.0.1']
        nexus.stagingUploads.keySet().collect { it.split('/')[3] }.unique() == ['subproject2']
        nexus.stagingRepositoryState == 'closed'

        when: 'its state is asked for, by the project'
        BuildResult status = executeTask(':subproject2:publicationStatus', nexus.trustArguments, runner)

        then:
        status.output.contains("Nexus staging repository ${MockNexus.STAGING_REPOSITORY_ID}: closed")

        when: 'the root project knows of no release'
        BuildResult rootStatus = gradleFails(runner, [':publicationStatus'] + nexus.trustArguments)

        then:
        rootStatus.output.contains('There is no uploaded release to report on')

        when:
        executeTask(':subproject2:dropPublications', nexus.trustArguments, runner)

        then:
        nexus.stagingRepositoryState == 'dropped'
        nexus.unmatchedRequests.isEmpty()
    }

    private static BuildResult gradleFails(GradleRunner runner, List<String> arguments) {
        runner.withArguments(arguments + ['--stacktrace']).forwardOutput().buildAndFail()
    }

    def "a project with several source sets publishes the classes and the sources of all of them"() {
        given:
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'multiple-source-sets')
        runner = setGradleProperty('projectVersion', '0.0.1-SNAPSHOT', runner)
        runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), runner)

        when:
        BuildResult result = executeTask('publish', runner)

        then:
        result.task(':compileOtherGroovy').outcome == TaskOutcome.SUCCESS
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publishedModules(repository) == ['multiple-source-sets']

        and: 'the jar holds the classes of the main and of the other source set'
        File[] published = new File(repository, "${GROUP_PATH}/multiple-source-sets/0.0.1-SNAPSHOT").listFiles()
        File jar = published.find { it.name ==~ /multiple-source-sets-0\.0\.1-[0-9.]+-\d+\.jar/ }
        ['org/grails/example/MyProject.class', 'org/grails/example/Library.class', 'TestJava.class', 'another/TestOtherJava.class']
                .every { findJarFileEntry(it, jar) }

        and: 'the sources jar holds the sources of both'
        File sourcesJar = published.find { it.name.endsWith('-sources.jar') }
        ['org/grails/example/MyProject.groovy', 'org/grails/example/Library.groovy', 'TestJava.java', 'another/TestOtherJava.java']
                .every { findJarFileEntry(it, sourcesJar) }
    }

    def "a root project that registers its own publish task keeps it, and it uploads the build - registered #when the plugin is applied"() {
        given:
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')
        runner = setGradleProperty('projectVersion', '0.0.1-SNAPSHOT', runner)
        runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), runner)
        File buildFile = new File(runner.projectDir, 'build.gradle')
        String ownTask = """
tasks.register('publish') {
    doLast { println 'the publish task of the root build script' }
}
"""
        if (when == 'after') {
            buildFile << ownTask
        } else {
            assert buildFile.text.contains('subprojects {')
            buildFile.text = buildFile.text.replaceFirst(/subprojects \{/, java.util.regex.Matcher.quoteReplacement(ownTask + '\nsubprojects {'))
        }

        when:
        BuildResult result = executeTask('publish', runner)

        then:
        result.output.contains('the publish task of the root build script')
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publishedModules(repository) == ['subproject1', 'subproject2']

        where:
        when << ['before', 'after']
    }

    def "subprojects that each load the plugin in a class loader of their own publish together"() {
        given: 'a root project without the plugin, and two subprojects with different buildscript classpaths'
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        File projectDir = createProjectDir('separate-class-loaders').toFile()
        new File(projectDir, 'settings.gradle').text = "rootProject.name = 'separate-class-loaders'\ninclude 'first', 'second'\n"
        new File(projectDir, 'build.gradle').text = '// the root project applies nothing\n'
        new File(projectDir, 'gradle.properties').text = 'projectVersion=0.0.1-SNAPSHOT\n'
        [first: 'commons-io:commons-io:2.16.1', second: 'org.apache.commons:commons-lang3:3.17.0'].each { String name, String extra ->
            File directory = new File(projectDir, name)
            new File(directory, 'src/main/java/org/grails/example').mkdirs()
            new File(directory, "src/main/java/org/grails/example/${name.capitalize()}.java").text =
                    "package org.grails.example;\n\npublic class ${name.capitalize()} {}\n"
            new File(directory, 'build.gradle').text = """
                buildscript {
                    repositories {
                        maven { url = System.getenv('LOCAL_MAVEN_PATH') }
                        mavenCentral()
                    }
                    dependencies {
                        classpath "org.apache.grails.gradle:grails-publish:\$grailsGradlePluginVersion"
                        // a classpath of its own, so that Gradle gives this project a class loader of its own
                        classpath '${extra}'
                    }
                }
                apply plugin: 'java-library'
                apply plugin: 'org.apache.grails.gradle.grails-publish'

                version = projectVersion
                group = 'org.grails.example'

                grailsPublish {
                    githubSlug = 'apache/grails-core'
                    license {
                        name = 'Apache-2.0'
                    }
                    title = 'Separate class loaders - ${name}'
                    desc = 'A project loading the plugin in its own class loader'
                    developers = [jdaugherty: 'James Daugherty']
                }
            """.stripIndent()
        }
        GradleRunner runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), setupProject(projectDir.toPath()))

        when: 'the whole build is published, then one project on its own'
        BuildResult all = executeTask('publish', runner)
        BuildResult one = executeTask(':second:publish', runner)

        then: 'the root project uploads once for both, and the second project can still publish itself'
        all.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        all.task(':first:uploadPublications').outcome == TaskOutcome.SKIPPED
        all.task(':second:uploadPublications').outcome == TaskOutcome.SKIPPED
        one.task(':second:uploadPublications').outcome == TaskOutcome.SUCCESS
        one.task(':uploadPublications') == null
        publishedModules(repository) == ['first', 'second']
    }

    def "a staging directory only ever holds what the current build staged"() {
        given:
        File repository = File.createTempDir('multi-project-repository')
        toCleanup << repository
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-with-subproject-gradle')
        runner = addEnvironmentVariable('MAVEN_PUBLISH_URL', repository.toURI().toString(), runner)

        when: 'one version is published, then another'
        executeTask('publish', setGradleProperty('projectVersion', '0.0.1-SNAPSHOT', runner))
        executeTask('publish', setGradleProperty('projectVersion', '0.0.2-SNAPSHOT', runner))

        then: 'the second build did not upload the first version again'
        new File(runner.projectDir, "subproject2/build/grails-publish/staging/${GROUP_PATH}/subproject2").listFiles().findAll { it.directory }*.name == ['0.0.2-SNAPSHOT']

        and: 'the repository lists both versions'
        String metadata = new File(repository, "${GROUP_PATH}/subproject2/maven-metadata.xml").text
        metadata.contains('<version>0.0.1-SNAPSHOT</version>')
        metadata.contains('<version>0.0.2-SNAPSHOT</version>')
        new File(repository, "${GROUP_PATH}/subproject2/0.0.1-SNAPSHOT").listFiles().count { it.name.endsWith('.jar') && !it.name.contains('-sources') && !it.name.contains('-javadoc') } == 1
    }
}
