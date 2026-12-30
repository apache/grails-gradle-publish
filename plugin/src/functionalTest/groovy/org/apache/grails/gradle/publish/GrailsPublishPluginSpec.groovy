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

import groovy.json.JsonSlurper
import groovy.xml.XmlSlurper
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.gradle.testkit.runner.UnexpectedBuildFailure
import spock.lang.PendingFeature

import java.nio.file.Files
import java.nio.file.Path

class GrailsPublishPluginSpec extends GradleSpecification {

    List<File> toCleanup = []

    def cleanup() {
        for (File file : toCleanup) {
            try {
                file.deleteDir()
            }
            catch (ignored) {
            }
        }
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - multi-project-no-subproject-build-gradle-publish-all"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')

        when:
        def result = executeTask("assemble", ["--info"], runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        !result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")
        result.output.contains("Project subproject1 will be a snapshot.")
        !result.output.contains("Project subproject1 will be a release.")
        result.output.contains("Project subproject2 will be a snapshot.")
        !result.output.contains("Project subproject2 will be a release.")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - multi-project-no-subproject-build-gradle-publish-per-project"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-per-project')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - multi-project-parent-child-setup-per-project-parent-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-parent-child-setup-per-project-parent-published')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - child-project-with-unrelated-parent - eval parent"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'child-project-with-unrelated-parent')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - child-project-with-unrelated-parent - eval child"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'child-project-with-unrelated-parent', 'otherProject')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - multi-project-parent-child-setup-per-project-child-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-parent-child-setup-per-project-child-published')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - legacy-apply - multi-project-with-subproject-gradle"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-with-subproject-gradle')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - plugins-block - multi-project-parent-child-setup-per-project-parent-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-parent-child-setup-per-project-parent-published')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject2 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
    }

    def "gradle config works when not publishing - snapshot - maven publish - plugins-block - child-project-with-unrelated-parent - eval parent"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject2 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
    }

    def "gradle config works when not publishing - snapshot - maven publish - plugins-block - child-project-with-unrelated-parent - eval child"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent', 'otherProject')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject2 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-SNAPSHOT.")
    }

    def "gradle config works when not publishing - snapshot - maven publish - plugins-block - multi-project-parent-child-setup-per-project-child-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-parent-child-setup-per-project-child-published')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - snapshot - maven publish - plugins-block - multi-project-with-subproject-gradle"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-with-subproject-gradle')

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - multi-project-no-subproject-build-gradle-publish-all"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - multi-project-no-subproject-build-gradle-publish-per-project"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-per-project')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - multi-project-parent-child-setup-per-project-parent-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-parent-child-setup-per-project-parent-published')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - child-project-with-unrelated-parent - eval parent"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'child-project-with-unrelated-parent')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - child-project-with-unrelated-parent - eval child"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'child-project-with-unrelated-parent', 'otherProject')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - multi-project-parent-child-setup-per-project-child-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-parent-child-setup-per-project-child-published')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - legacy-apply - multi-project-with-subproject-gradle"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-with-subproject-gradle')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - plugins-block - multi-project-parent-child-setup-per-project-parent-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-parent-child-setup-per-project-parent-published')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-M1.")
    }

    def "gradle config works when not publishing - milestone - maven publish - plugins-block - child-project-with-unrelated-parent - eval parent"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-M1.")
    }

    def "gradle config works when not publishing - milestone - maven publish - plugins-block - child-project-with-unrelated-parent - eval child"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent', 'otherProject')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("Project subproject1 does not have a version defined. Using the gradle property `projectVersion` to assume version is 0.0.1-M1.")
    }

    def "gradle config works when not publishing - milestone - maven publish - plugins-block - multi-project-parent-child-setup-per-project-child-published"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-parent-child-setup-per-project-child-published')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "gradle config works when not publishing - milestone - maven publish - plugins-block - multi-project-with-subproject-gradle"() {
        given:
        GradleRunner runner = setupTestResourceProject('plugins-block', 'multi-project-with-subproject-gradle')

        setGradleProperty(
                "projectVersion",
                "0.0.1-M1",
                runner
        )

        when:
        def result = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
    }

    def "a project that sets its version after applying the plugin is published by the version it ends up with - #description (Isolated Projects: #isolatedProjects)"() {
        given: 'a project applying the plugin in its plugins block, released with MAVEN_PUBLISH, which works with Isolated Projects'
        var runner = setGradleProperty('projectVersion', projectVersion, setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent'))
        runner = setGradleProperty('releasePublishType', 'MAVEN_PUBLISH', runner)
        final buildFile = new File(runner.projectDir, 'build.gradle')
        buildFile.text = buildFile.text.replace('version = projectVersion', versionAssignment)

        when:
        final result = executeTask('assemble', ['--info'] + (isolatedProjects ? ['-Dorg.gradle.unsafe.isolated-projects=true'] : []), runner)

        then: 'whether it is a release is read once its version is final, so the version it was given is what counts'
        assertTaskSuccess('assemble', result)
        result.output.contains("Project subproject1 will be a ${publishedAs}." as String)

        and: 'the projectVersion property plays no part'
        result.output.findAll(/Project subproject1 (does not have|has the version) .*/) == []

        where:
        description                      | projectVersion   | versionAssignment            | publishedAs
        'set to projectVersion'          | '0.0.1'          | 'version = projectVersion'   | 'release'
        'set to a snapshot in a release' | '0.0.1'          | "version = '0.0.2-SNAPSHOT'" | 'snapshot'
        'set to a release in a snapshot' | '0.0.1-SNAPSHOT' | "version = '0.0.1'"          | 'release'

        combined:
        isolatedProjects << [false, true]
    }

    def "a project that never sets its version is not published as unspecified - #description (Isolated Projects: #isolatedProjects)"() {
        given: 'a project that has the projectVersion property, but never sets its version'
        var runner = setGradleProperty('projectVersion', projectVersion, setupTestResourceProject('plugins-block', 'child-project-with-unrelated-parent'))
        runner = setGradleProperty('releasePublishType', 'MAVEN_PUBLISH', runner)
        if (releaseVariable != null) {
            runner = addEnvironmentVariable('GRAILS_PUBLISH_RELEASE', releaseVariable, runner)
        }
        final buildFile = new File(runner.projectDir, 'build.gradle')
        buildFile.text = buildFile.text.replace('version = projectVersion', '')

        when:
        final result = runner.withArguments(['assemble'] + (isolatedProjects ? ['-Dorg.gradle.unsafe.isolated-projects=true'] : [])).forwardOutput().buildAndFail()

        then: 'the build fails, whatever would have decided between a release and a snapshot'
        result.output.contains('Project subproject1 has an unspecified version: set `version` for the project.')

        where:
        description                          | projectVersion   | releaseVariable
        'a release projectVersion'           | '0.0.1'          | null
        'a snapshot projectVersion'          | '0.0.1-SNAPSHOT' | null
        'GRAILS_PUBLISH_RELEASE says release' | '0.0.1'          | 'true'
        'GRAILS_PUBLISH_RELEASE says snapshot' | '0.0.1'         | 'false'

        combined:
        isolatedProjects << [false, true]
    }

    def "project fails on maven publish without url"() {
        given:
        Path projectDir = createProjectDir("invalid-sources")

        GradleRunner runner = setupProject(projectDir)

        projectDir.resolve("settings.gradle").toFile().text = """
            rootProject.name = 'invalid-sources'
        """

        Path sourceDirectory = projectDir.resolve("src").resolve("main").resolve("groovy")
        sourceDirectory.toFile().mkdirs()

        sourceDirectory.resolve("Example.groovy").toFile().text = """
            class Example {
                String name
            }
        """

        projectDir.resolve('build.gradle').toFile().text = """
            buildscript {
                repositories {
                    maven { url = System.getenv('LOCAL_MAVEN_PATH') }
                    maven { url = 'https://repo.grails.org/grails/restricted' }
                    maven { url = 'https://repository.apache.org/content/groups/snapshots' }
                }
                dependencies {
                    classpath "org.apache.grails.gradle:grails-publish:\$grailsGradlePluginVersion"
                }
            }
            
            version = "0.0.1-SNAPSHOT"
            group = "org.grails.example"

            apply plugin: 'java-library'
            apply plugin: 'groovy'
        
            repositories {
                maven { url = 'https://repo.grails.org/grails/restricted' }
                maven { url = 'https://repository.apache.org/content/groups/snapshots' }
            }

            dependencies {
                implementation "org.apache.groovy:groovy:\$groovyVersion"
            }
        
            apply plugin: 'org.apache.grails.gradle.grails-publish'
            grailsPublish {
                githubSlug = 'apache/grails-cores'
                license {
                    name = 'Apache-2.0'
                }
                title = 'Grails Gradle Plugin - Example Project'
                desc = 'A testing project for the grails gradle plugin'
                developers = [
                        jdaugherty: 'James Daugherty',
                ]
            }
        """

        when:
        def assembleResult = executeTask("assemble", runner)

        then:
        assertTaskSuccess("assemble", assembleResult)
        assertBuildSuccess(assembleResult, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        when:
        runner = addEnvironmentVariable("MAVEN_PUBLISH_USERNAME", "publishUser", runner)
        runner = addEnvironmentVariable("MAVEN_PUBLISH_PASSWORD", "publishPassword", runner)

        executeTask("publish", runner)

        then:
        UnexpectedBuildFailure bf = thrown(UnexpectedBuildFailure)
        bf.buildResult.output.contains("MAVEN_PUBLISH needs MAVEN_PUBLISH_URL (or the property mavenPublishUrl), which is not set.")
    }

    def "project without java plugin fails grailsPublish apply"() {
        given:
        Path projectDir = createProjectDir("invalid-sources")

        GradleRunner runner = setupProject(projectDir)

        projectDir.resolve("settings.gradle").toFile().text = """
            rootProject.name = 'invalid-sources'
        """

        projectDir.resolve('build.gradle').toFile().text = """
            buildscript {
                repositories {
                    maven { url = System.getenv('LOCAL_MAVEN_PATH') }
                    maven { url = 'https://repo.grails.org/grails/restricted' }
                    maven { url = 'https://repository.apache.org/content/groups/snapshots' }
                }
                dependencies {
                    classpath "org.apache.grails.gradle:grails-publish:\$grailsGradlePluginVersion"
                }
            }
            
            version = "0.0.1"
            
            apply plugin: 'org.apache.grails.gradle.grails-publish'
        """

        when:
        executeTask("assemble", runner)

        then:
        UnexpectedBuildFailure bf = thrown(UnexpectedBuildFailure)
        bf.buildResult.output.contains("Grails Publish Plugin requires the Java Platform or Java Plugin to be applied to the project.")
    }

    @PendingFeature
    // because it could be valid to publish only dependencies, sources may not exist. disable this test for now
    def "project without sources fails grailsPublish apply"() {
        given:
        Path projectDir = createProjectDir("invalid-sources")

        GradleRunner runner = setupProject(projectDir)

        projectDir.resolve("settings.gradle").toFile().text = """
            rootProject.name = 'invalid-sources'
        """

        projectDir.resolve('build.gradle').toFile().text = """
            buildscript {
                repositories {
                    maven { url = System.getenv('LOCAL_MAVEN_PATH') }
                    maven { url = 'https://repo.grails.org/grails/restricted' }                    
                    maven { url = 'https://repository.apache.org/content/groups/snapshots' }
                }
                dependencies {
                    classpath "org.apache.grails.gradle:grails-publish:\$grailsGradlePluginVersion"
                }
            }
            
            version = "0.0.1"
            
            apply plugin: 'java'
            apply plugin: 'org.apache.grails.gradle.grails-publish'
        """

        when:
        executeTask("assemble", runner)

        then:
        UnexpectedBuildFailure bf = thrown(UnexpectedBuildFailure)
        bf.buildResult.output.contains("Cannot apply Grails Publish Plugin. Project invalid-sources does not have anything to publish.")
    }

    def "project with environment variable based snapshot or release detection - is snapshot"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')

        runner = setGradleProperty("projectVersion", "0.0.1-M1", runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("assemble", ["--info"], runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")
        result.output.contains("Project subproject1 will be a snapshot.")
        result.output.contains("Project subproject2 will be a snapshot.")
    }

    def "project with environment variable based snapshot or release detection - is release"() {
        given:
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "true", runner)

        when:
        def result = executeTask("assemble", ["--info"], runner)

        then:
        assertTaskSuccess("assemble", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")
        result.output.contains("Project subproject1 will be a release.")
        result.output.contains("Project subproject2 will be a release.")
    }

    def "a release of several projects says once, not for each project, how it is signed - #description"() {
        given: 'a build publishing two projects'
        GradleRunner runner = setupTestResourceProject('legacy-apply', 'multi-project-no-subproject-build-gradle-publish-all')
        runner = setGradleProperty('projectVersion', '0.0.1', runner)
        environment.each { String name, String value ->
            runner = addEnvironmentVariable(name, value, runner)
        }

        when: 'the release is built'
        def result = executeTask('assemble', runner)

        then: 'each message about the release is logged once'
        assertTaskSuccess('assemble', result)
        messages.collectEntries { [it, result.output.count(it)] } == messages.collectEntries { [it, 1] }

        where:
        description                        | environment                      | messages
        'with the gpg command'             | [:]                              | ['Signing is enabled due to release configuration.', 'No signing key (SIGNING_SECRET_KEY) or keyring file (SIGNING_KEYRING) has been specified. Assuming the use of local gpgCommand to sign instead.']
        'with a keyring file'              | [SIGNING_KEYRING: 'secring.gpg'] | ['Signing is enabled due to release configuration.', 'Keyring file has been specified. Using java to sign.']
        'released by environment variable' | [GRAILS_PUBLISH_RELEASE: 'true'] | ['Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.', 'Signing is enabled due to release configuration.']
    }

    def "a single project with Isolated Projects enabled logs how it is released - #description"() {
        given: 'a single project, since a build of several projects cannot apply the plugin with Isolated Projects'
        var runner = setGradleProperty('projectVersion', '0.0.1', setupTestResourceProject('other-artifacts', 'simple-project'))
        gradleProperties.each { String name, String value ->
            runner = setGradleProperty(name, value, runner)
        }
        environment.each { String name, String value ->
            runner = addEnvironmentVariable(name, value, runner)
        }

        when: 'the project is built with Isolated Projects'
        final result = executeTask('assemble', ['-Dorg.gradle.unsafe.isolated-projects=true'], runner)

        then: 'each message about the release is logged once'
        assertTaskSuccess('assemble', result)
        messages.collectEntries { [it, result.output.count(it)] } == messages.collectEntries { [it, 1] }

        where:
        description                                | gradleProperties                      | environment                       | messages
        'a release published with MAVEN_PUBLISH'   | [releasePublishType: 'MAVEN_PUBLISH'] | [:]                               | ['Signing is enabled due to release configuration.', 'No signing key (SIGNING_SECRET_KEY) or keyring file (SIGNING_KEYRING) has been specified. Assuming the use of local gpgCommand to sign instead.']
        'a snapshot set by GRAILS_PUBLISH_RELEASE' | [:]                                   | [GRAILS_PUBLISH_RELEASE: 'false'] | ['Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.']
    }

    def "organization in pom test"() {
        given:
        File tempDir = File.createTempDir("organization")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'organization')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info", "--stacktrace"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/organization/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        /*
        organization-0.0.1-20250212.043425-1.pom.sha1
        organization-0.0.1-20250212.043425-1.pom.md5
        organization-0.0.1-20250212.043425-1-javadoc.jar.sha1
        organization-0.0.1-20250212.043425-1.module.md5
        organization-0.0.1-20250212.043425-1-sources.jar.md5
        organization-0.0.1-20250212.043425-1.jar.md5
        maven-metadata.xml
        organization-0.0.1-20250212.043425-1.module
        organization-0.0.1-20250212.043425-1.pom
        organization-0.0.1-20250212.043425-1.jar.sha1
        organization-0.0.1-20250212.043425-1-javadoc.jar
        organization-0.0.1-20250212.043425-1-sources.jar
        organization-0.0.1-20250212.043425-1.jar
        organization-0.0.1-20250212.043425-1.module.sha1
        organization-0.0.1-20250212.043425-1-sources.jar.sha1
        maven-metadata.xml.md5
        organization-0.0.1-20250212.043425-1-javadoc.jar.md5
        maven-metadata.xml.sha1
         */

        File pomFile = artifacts.find { it.name.endsWith(".pom") }
        pomFile
        pomFile.text.replaceAll('\\n', '').replaceAll('\\s+', ' ').contains("<organization> <name>Apache Software Foundation</name> <url>https://www.apache.org/</url> </organization>")
    }

    def "source artifact test - simple project"() {
        given:
        File tempDir = File.createTempDir("simple-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'simple-project')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/simple-project/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        /*
        simple-project-0.0.1-20250212.043425-1.pom.sha1
        simple-project-0.0.1-20250212.043425-1.pom.md5
        simple-project-0.0.1-20250212.043425-1-javadoc.jar.sha1
        simple-project-0.0.1-20250212.043425-1.module.md5
        simple-project-0.0.1-20250212.043425-1-sources.jar.md5
        simple-project-0.0.1-20250212.043425-1.jar.md5
        maven-metadata.xml
        simple-project-0.0.1-20250212.043425-1.module
        simple-project-0.0.1-20250212.043425-1.pom
        simple-project-0.0.1-20250212.043425-1.jar.sha1
        simple-project-0.0.1-20250212.043425-1-javadoc.jar
        simple-project-0.0.1-20250212.043425-1-sources.jar
        simple-project-0.0.1-20250212.043425-1.jar
        simple-project-0.0.1-20250212.043425-1.module.sha1
        simple-project-0.0.1-20250212.043425-1-sources.jar.sha1
        maven-metadata.xml.md5
        simple-project-0.0.1-20250212.043425-1-javadoc.jar.md5
        maven-metadata.xml.sha1
         */

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("org/grails/example/MyProject.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
        findJarFileEntry("org/grails/example/MyProject.class", classesJar)
    }

    def "source artifact test - java already configured"() {
        given:
        File tempDir = File.createTempDir("java-already-configured")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'java-already-configured')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/java-already-configured/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("org/grails/example/MyProject.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
        findJarFileEntry("org/grails/example/MyProject.class", classesJar)
    }

    def "source artifact test - groovydoc disabled"() {
        given:
        File tempDir = File.createTempDir("groovy-doc-disabled")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'groovy-doc-disabled')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        executeTask("publish", ["--info"], runner)

        then:
        Exception e = thrown(Exception)
        e.message.contains("Groovydoc task is disabled. Please enable it to ensure javadoc can be published correctly with the Grails Publish Plugin.")
    }

    def "source artifact test - java only project"() {
        given:
        File tempDir = File.createTempDir("java-only-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'java-only-project')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertBuildSuccess(result, ["compileJava", "processResources", "classes", "jar", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/java-only-project/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("TestJava.html", javadocJar) // TODO: Unfortunately, groovydoc seems to always put this under DefaultPackage, while javadoc does not
        findJarFileEntry("another/TestOtherJava.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
    }

    def "source artifact test - non-groovy-java-sources are published"() {
        given:
        File tempDir = File.createTempDir("non-groovy-java-sources-included")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'non-groovy-java-sources-included')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertBuildSuccess(result, ["compileJava", "processResources", "classes", "jar", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        System.out.println(tempDir.list())
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/non-groovy-java-sources-included/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("Testing.txt", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
    }

    def "source artifact test - multi project plugins configured in child"() {
        given:
        File tempDir = File.createTempDir("multi-project-plugins-applied-child")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'multi-project-plugins-applied-child')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertBuildSuccess(result, ["compileJava", "processResources", "classes", "jar", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal", "uploadPublications"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path subproject2Path = tempDir.toPath().resolve("org/grails/example/subproject2/0.0.1-SNAPSHOT")
        !Files.exists(subproject2Path)

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/subproject1/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)
        findJarFileEntry("org/grails/example/SubProject1.html", javadocJar)
        !findJarFileEntry("org/grails/example/SubProject2.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("org/grails/example/SubProject1.groovy", sourcesJar)
        !findJarFileEntry("org/grails/example/SubProject2.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
        findJarFileEntry("org/grails/example/SubProject1.class", classesJar)
        !findJarFileEntry("org/grails/example/SubProject2.class", classesJar)
    }

    def "source artifact test - multi project plugins configured in parent"() {
        given:
        File tempDir = File.createTempDir("multi-project-plugins-applied-parent")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'multi-project-plugins-applied-parent')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertBuildSuccess(result, ["compileJava", "processResources", "classes", "jar", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal", "uploadPublications"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path subproject2Path = tempDir.toPath().resolve("org/grails/example/subproject2/0.0.1-SNAPSHOT")
        !Files.exists(subproject2Path)

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/subproject1/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)
        findJarFileEntry("org/grails/example/SubProject1.html", javadocJar)
        !findJarFileEntry("org/grails/example/SubProject2.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("org/grails/example/SubProject1.groovy", sourcesJar)
        !findJarFileEntry("org/grails/example/SubProject2.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
        findJarFileEntry("org/grails/example/SubProject1.class", classesJar)
        !findJarFileEntry("org/grails/example/SubProject2.class", classesJar)
    }

    def "source artifact test - explicit jar creation without gradle assistance"() {
        given:
        File tempDir = File.createTempDir("explicit-jar-creation-without-gradle-assistance")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'explicit-jar-creation-without-gradle-assistance')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/explicit-jar-creation-without-gradle-assistance/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)
        findJarFileEntry("another/TestOtherJava.html", javadocJar)
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("TestJava.java", sourcesJar)
        findJarFileEntry("org/grails/example/MyProject.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("TestJava.class", classesJar)
        findJarFileEntry("org/grails/example/MyProject.class", classesJar)
    }

    def "source artifact test - groovy only project"() {
        given:
        File tempDir = File.createTempDir("groovy-only-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'groovy-only-project')

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("sourcesJar", result)
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        !result.output.contains("does not have a version defined. Using the gradle property `projectVersion` to assume version is ")
        result.output.contains("Environment Variable `GRAILS_PUBLISH_RELEASE` detected - using variable instead of project version.")

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/groovy-only-project/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File[] artifacts = artifactDir.toFile().listFiles()

        File javadocJar = artifacts.find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)

        File sourcesJar = artifacts.find { it.name.endsWith("sources.jar") }
        sourcesJar
        findJarFileEntry("org/grails/example/MyProject.groovy", sourcesJar)

        File classesJar = artifacts.find { it.name.endsWith(".jar") && !it.name.endsWith("javadoc.jar") && !it.name.endsWith("sources.jar") }
        classesJar
        findJarFileEntry("org/grails/example/MyProject.class", classesJar)
    }

    def "source artifact test - stale javadoc output is kept out of the javadoc jar"() {
        given:
        File tempDir = File.createTempDir("stale-javadoc-output")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'stale-javadoc-output')

        and: 'the disabled javadoc task\'s destination directory still holds output from an earlier build'
        String staleMarker = 'stale javadoc left behind by an earlier build'
        File staleJavadocDir = new File(runner.projectDir, 'build/docs/javadoc')
        new File(staleJavadocDir, 'removed').mkdirs()
        // groovydoc generates a help-doc.html too, so this one collides
        new File(staleJavadocDir, 'help-doc.html').text = staleMarker
        // ... and this is a page for a class that no longer exists, which collides with nothing
        new File(staleJavadocDir, 'removed/DeletedClass.html').text = staleMarker

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then: 'the jar builds, even though a duplicate entry is a failure for it'
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)
        assertBuildSuccess(result, ["compileJava", "compileGroovy", "processResources", "classes", "jar", "groovydoc", "javadoc", "javadocJar", "sourcesJar", "grailsPublishValidation", "requireMavenPublishUrl", "generateMetadataFileForMavenPublication", "generatePomFileForMavenPublication", "publishMavenPublicationToMavenLocal", "publishToMavenLocal"])

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/stale-javadoc-output/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File javadocJar = artifactDir.toFile().listFiles().find { it.name.endsWith("javadoc.jar") }
        javadocJar

        and: 'the groovydoc is packaged'
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)
        findJarFileEntry("DefaultPackage/TestJava.html", javadocJar)

        and: 'nothing from the stale javadoc directory is'
        !findJarFileEntry("removed/DeletedClass.html", javadocJar)
        // groovydoc's own help-doc.html must still be there - asserting only that it is not the
        // stale one would pass just as well on a jar that lost the entry altogether
        readJarFileEntry("help-doc.html", javadocJar) != null
        readJarFileEntry("help-doc.html", javadocJar) != staleMarker
    }

    def "source artifact test - a javadoc destinationDir above the groovydoc still yields a groovydoc-only jar"() {
        given: 'a project that points javadoc at an ancestor of the groovydoc output directory'
        File tempDir = File.createTempDir("stale-javadoc-output-ancestor")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'stale-javadoc-output')
        new File(runner.projectDir, 'build.gradle') << """

tasks.named('javadoc', Javadoc) {
    destinationDir = file("\${layout.buildDirectory.get().asFile}/docs")
}
"""

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then:
        assertTaskSuccess("javadocJar", result)

        and: 'the groovydoc is still packaged rather than filtered out along with the javadoc'
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/stale-javadoc-output/0.0.1-SNAPSHOT")
        File javadocJar = artifactDir.toFile().listFiles().find { it.name.endsWith("javadoc.jar") }
        javadocJar
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)
        findJarFileEntry("help-doc.html", javadocJar)

        // the javadoc tree walks the groovydoc directory in this configuration; packaging its view of
        // those files too would duplicate the whole groovydoc under a `groovydoc/` prefix
        and: 'exactly once'
        !findJarFileEntry("groovydoc/help-doc.html", javadocJar)
        !findJarFileEntry("groovydoc/org/grails/example/MyProject.html", javadocJar)
    }

    def "source artifact test - stale javadoc output is kept out when withJavadocJar was already called"() {
        given: 'a project that called withJavadocJar() itself before applying the plugin'
        File tempDir = File.createTempDir("java-already-configured-stale")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'java-already-configured')

        and: 'output an earlier build left in the disabled javadoc task\'s destination directory'
        String staleMarker = 'stale javadoc left behind by an earlier build'
        File staleJavadocDir = new File(runner.projectDir, 'build/docs/javadoc')
        new File(staleJavadocDir, 'removed').mkdirs()
        new File(staleJavadocDir, 'help-doc.html').text = staleMarker
        new File(staleJavadocDir, 'removed/DeletedClass.html').text = staleMarker

        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask("publish", ["--info"], runner)

        then: 'the jar builds, even though a duplicate entry is a failure for it'
        assertTaskSuccess("javadocJar", result)
        assertTaskSuccess("groovydoc", result)

        and:
        Path artifactDir = tempDir.toPath().resolve("org/grails/example/java-already-configured/0.0.1-SNAPSHOT")
        Files.exists(artifactDir)
        File javadocJar = artifactDir.toFile().listFiles().find { it.name.endsWith("javadoc.jar") }
        javadocJar

        and: 'the groovydoc is packaged'
        findJarFileEntry("org/grails/example/MyProject.html", javadocJar)

        and: 'nothing from the stale javadoc directory is'
        !findJarFileEntry("removed/DeletedClass.html", javadocJar)
        readJarFileEntry("help-doc.html", javadocJar) != null
        readJarFileEntry("help-doc.html", javadocJar) != staleMarker
    }

    def "assemble builds the javadoc jar for a groovy project"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'stale-javadoc-output')
        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)

        when:
        def result = executeTask("assemble", runner)

        then: 'javadocJar is in the graph - `publish` alone would pass on the publication dependency'
        assertTaskSuccess("javadocJar", result)

        and: 'and it lands in build/libs, where consumers of the built artifacts look for it'
        new File(runner.projectDir, 'build/libs').listFiles().any { it.name.endsWith('-javadoc.jar') }

        when: 'the build runs again'
        // every build runs with the configuration cache (see GradleSpecification), so this build runs the jar's task
        // state - the exclude spec and the providers it reads - as loaded from the stored entry
        def cachedResult = executeTask("assemble", runner)

        then: 'the configuration cache entry is reusable'
        cachedResult.output.contains('Reusing configuration cache.')
    }

    def "testSourcesJar is compatible with the configuration cache"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'test-sources')

        when:
        def result = executeTask("testSourcesJar", runner)

        then: 'the onlyIf check runs without needing the project'
        assertTaskSuccess("testSourcesJar", result)
        findJarFileEntry("org/grails/example/MyProjectTest.class", new File(runner.projectDir, 'build/libs/test-sources-0.0.1-SNAPSHOT-tests.jar'))

        when: 'the build runs again'
        def cachedResult = executeTask("testSourcesJar", ["--rerun-tasks"], runner)

        then: 'the configuration cache entry is reusable'
        cachedResult.output.contains('Reusing configuration cache.')
        assertTaskSuccess("testSourcesJar", cachedResult)
    }

    def "publishing reuses the configuration cache entry and still writes the platform managed versions"() {
        given:
        File repository = File.createTempDir("platform-managed-versions")
        toCleanup << repository

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'platform-managed-versions')
        runner = setGradleProperty("mavenPublishUrl", repository.absolutePath, runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)
        String groovyVersion = System.getProperty('groovyVersion')

        when: 'the first build stores the configuration cache entry'
        def result = executeTask("publish", runner)

        then:
        result.output.contains('Configuration cache entry stored.')
        assertTaskSuccess("generatePomFileForMavenPublication", result)
        assertTaskSuccess("generateMetadataFileForMavenPublication", result)
        managedVersions(repository) == [pom: groovyVersion, module: groovyVersion, moduleRejects: ['1.0.0'], mainModule: groovyVersion, inceptionYear: '2025']

        when: 'the published files are removed and the build runs again from the stored entry'
        repository.deleteDir()
        repository.mkdirs()
        def cachedResult = executeTask("publish", ["--rerun-tasks"], runner)

        then: 'the pom and the module metadata are generated again, without the project'
        cachedResult.output.contains('Configuration cache entry reused.')
        assertTaskSuccess("generatePomFileForMavenPublication", cachedResult)
        assertTaskSuccess("generateMetadataFileForMavenPublication", cachedResult)

        and: 'the versions resolved when the entry was stored, and the pom customization, are in the published files'
        managedVersions(repository) == [pom: groovyVersion, module: groovyVersion, moduleRejects: ['1.0.0'], mainModule: groovyVersion, inceptionYear: '2025']

        and: 'the checksums of a Maven publish are still limited to md5 and sha1'
        !new File(repository, 'org/grails/example/platform-managed-versions/0.0.1-SNAPSHOT').list().any {
            it.endsWith('.sha256') || it.endsWith('.sha512')
        }
    }

    /**
     * The versions published for the test fixtures dependency on groovy-json, which only the plugin fills in (version
     * mapping reads the main runtime classpath alone), and for the main dependency on groovy.
     */
    private static Map<String, Object> managedVersions(File repository) {
        File[] files = new File(repository, 'org/grails/example/platform-managed-versions/0.0.1-SNAPSHOT').listFiles()
        File pomFile = files.find { it.name.endsWith('.pom') }
        File moduleFile = files.find { it.name.endsWith('.module') }

        def pom = new XmlSlurper().parse(pomFile)
        def module = new JsonSlurper().parse(moduleFile) as Map
        List<Map> variants = module.variants as List<Map>
        Map fixturesDependency = (variants.find { it.name == 'testFixturesApiElements' }.dependencies as List<Map>)
                .find { it.module == 'groovy-json' }
        Map mainDependency = (variants.find { it.name == 'runtimeElements' }.dependencies as List<Map>)
                .find { it.module == 'groovy' }
        [
                pom          : pom.dependencies.dependency.find { it.artifactId.text() == 'groovy-json' }.version.text(),
                module       : (fixturesDependency.version as Map)?.requires,
                moduleRejects: (fixturesDependency.version as Map)?.rejects,
                mainModule   : (mainDependency.version as Map)?.requires,
                inceptionYear: pom.inceptionYear.text(),
        ] as Map<String, Object>
    }

    def "a dependency that cannot be resolved fails storing the configuration cache entry, so a later build resolves it again"() {
        given: 'a repository that does not have a dependency yet'
        File repository = File.createTempDir("platform-managed-versions")
        File lateRepository = File.createTempDir("late-repository")
        toCleanup << repository << lateRepository

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'platform-managed-versions')
        runner = setGradleProperty("mavenPublishUrl", repository.absolutePath, runner)
        runner = setGradleProperty("lateRepositoryUrl", lateRepository.toURI().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        executeTask("generatePomFileForMavenPublication", runner)

        then: 'the build fails with the resolution failure, and stores no entry'
        UnexpectedBuildFailure failure = thrown(UnexpectedBuildFailure)
        failure.buildResult.output.contains('Could not resolve the versions to publish from configuration')
        failure.buildResult.output.contains('org.example:late:1.0')
        !failure.buildResult.output.contains('No version found')
        !failure.buildResult.output.contains('Configuration cache entry stored.')

        when: 'the repository has the dependency'
        File module = new File(lateRepository, 'org/example/late/1.0')
        module.mkdirs()
        new File(module, 'late-1.0.pom').text = """\
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>late</artifactId>
              <version>1.0</version>
              <packaging>pom</packaging>
            </project>""".stripIndent()
        def result = executeTask("generatePomFileForMavenPublication", runner)

        then: 'the next build configures again and generates the pom'
        result.output.contains('Configuration cache entry stored.')
        assertTaskSuccess("generatePomFileForMavenPublication", result)
        new File(runner.projectDir, 'build/publications/maven/pom-default.xml').text.contains('<artifactId>late</artifactId>')
    }

    def "gradle properties are used by the plugin applied in a subproject"() {
        given:
        File tempDir = File.createTempDir("properties-from-parent-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'properties-from-parent-project')
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        when:
        def result = executeTask(":subproject:publish", runner)

        then: 'mavenPublishUrl is read from ORG_GRADLE_PROJECT_mavenPublishUrl'
        assertTaskSuccess("publish", result)

        and: 'githubSlug is read from the root gradle.properties'
        File pom = tempDir.toPath().resolve("org/grails/example/subproject/0.0.1-SNAPSHOT").toFile()
                .listFiles().find { it.name.endsWith(".pom") }
        pom.text.contains("<url>https://github.com/apache/grails-from-gradle-properties</url>")
    }

    def "a publish type set only on a parent project is used, with a warning"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'properties-from-parent-project')
        runner = addEnvironmentVariable("SET_PUBLISH_TYPE_ON_PARENT", "true", runner)

        when: 'the task that uploads is set up, without running it'
        def result = executeTask(":subproject:uploadPublications", ["--dry-run"], runner)

        then: 'the parent value is honoured, and the build is told to declare it where Isolated Projects can read it'
        result.output.contains("Property `snapshotPublishType` of project ':subproject' was read from root project 'properties-from-parent-project'.")
        result.output.contains("parent project properties cannot be read with Isolated Projects")
    }

    def "a gradle plugin project publishes through the pluginMaven publication - java-gradle-plugin applied first: #javaGradlePluginFirst"() {
        given:
        File tempDir = File.createTempDir("gradle-plugin-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'gradle-plugin-project')
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)
        if (javaGradlePluginFirst) {
            runner = addEnvironmentVariable("APPLY_JAVA_GRADLE_PLUGIN_FIRST", "true", runner)
        }

        when:
        def result = executeTask("publish", runner)

        then: 'only the pluginMaven publication and the plugin marker are published, not a second copy of the artifacts'
        result.tasks*.path.findAll { it.startsWith(':publish') && it.endsWith('PublicationToGrailsStagingRepository') }.toSet() == [
                ':publishPluginMavenPublicationToGrailsStagingRepository',
                ':publishExamplePluginMarkerMavenPublicationToGrailsStagingRepository',
        ] as Set

        and: 'the pluginMaven publication is configured by the plugin'
        File pom = tempDir.toPath().resolve("org/grails/example/gradle-plugin-project/0.0.1-SNAPSHOT").toFile()
                .listFiles().find { it.name.endsWith(".pom") }
        pom.text.contains("<description>A testing project for the grails gradle plugin</description>")

        where:
        javaGradlePluginFirst << [true, false]
    }

    def "a gradle plugin project publishes its test sources through the pluginMaven publication"() {
        given:
        File tempDir = File.createTempDir("gradle-plugin-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'gradle-plugin-project')
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        and:
        File testSource = new File(runner.projectDir, 'src/test/groovy/org/grails/example/MyProjectTest.groovy')
        testSource.parentFile.mkdirs()
        testSource.text = 'package org.grails.example\n\nclass MyProjectTest {}\n'
        new File(runner.projectDir, 'build.gradle') << """
grailsPublish {
    publishTestSources = true
}
"""

        when:
        executeTask("publish", runner)

        then:
        File[] published = tempDir.toPath().resolve("org/grails/example/gradle-plugin-project/0.0.1-SNAPSHOT").toFile().listFiles()
        File testsJar = published.find { it.name.endsWith("-tests.jar") }
        testsJar
        findJarFileEntry("org/grails/example/MyProjectTest.class", testsJar)
    }

    def "a gradle plugin project fails clearly when it declares an additional publication"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'gradle-plugin-project')
        new File(runner.projectDir, 'build.gradle') << """
grailsPublish {
    additionalPublication('cli') {
    }
}
"""

        when:
        executeTask("assemble", runner)

        then:
        UnexpectedBuildFailure bf = thrown(UnexpectedBuildFailure)
        bf.buildResult.output.contains("Additional publications are not supported for project `gradle-plugin-project`, since the java-gradle-plugin adds the java component to its `pluginMaven` publication")
    }

    def "a publication created by the build with the same name is not reused"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'simple-project')
        new File(runner.projectDir, 'build.gradle') << """
publishing {
    publications {
        maven(MavenPublication) {
        }
    }
}
"""

        when:
        executeTask("assemble", runner)

        then:
        UnexpectedBuildFailure bf = thrown(UnexpectedBuildFailure)
        bf.buildResult.output.contains("Cannot add a Publication with name 'maven' as a Publication with that name already exists.")
    }

    def "publishing the grails-plugin.xml does not compile the tests"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'grails-plugin-project')
        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)

        and: 'a test class, and the grails-plugin.xml from an earlier build'
        File testSource = new File(runner.projectDir, 'src/test/groovy/org/grails/example/MyProjectTest.groovy')
        testSource.parentFile.mkdirs()
        testSource.text = 'package org.grails.example\n\nclass MyProjectTest {}\n'
        executeTask("classes", runner)

        when:
        def result = executeTask("publishToMavenLocal", ["--dry-run"], runner)

        then: 'the extra artifact is published'
        result.output.contains(":grailsPublishExtraArtifact SKIPPED")

        and: 'the tests are not compiled, as publishTestSources is off'
        !result.output.contains(":compileTestGroovy")
        !result.output.contains(":testClasses")
    }

    def "a build that defines its own install task after applying the plugin keeps it"() {
        given:
        File mavenLocal = File.createTempDir("own-install")
        toCleanup << mavenLocal
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'simple-project')
        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)
        new File(runner.projectDir, 'build.gradle') << """
tasks.register('install') {
    dependsOn(tasks.withType(PublishToMavenLocal))
    doLast { println 'the install task of the build' }
}
"""

        when:
        def result = executeTask("install", ["-Dmaven.repo.local=${mavenLocal.absolutePath}".toString()], runner)

        then:
        result.output.contains('the install task of the build')
        assertTaskSuccess("publishMavenPublicationToMavenLocal", result)
    }

    def "a publish type set on the root project is the one a subproject published on its own uploads with"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'properties-from-parent-project')
        runner = addEnvironmentVariable("SET_PUBLISH_TYPE_ON_PARENT", "true", runner)

        when: 'the subproject is published without the Nexus snapshot repository being configured'
        def result = runner.withArguments(":subproject:publish", "--stacktrace").forwardOutput().buildAndFail()

        then: 'the upload agrees with what the project logged: it wants the Nexus snapshot repository, not a Maven one'
        result.output.contains("NEXUS_PUBLISH needs NEXUS_PUBLISH_SNAPSHOT_URL")
        !result.output.contains("MAVEN_PUBLISH needs")
    }

    def "a task depending on every jar of the project does not compile the tests"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'simple-project')
        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)

        and: 'a test class, and a task depending on the jars, as the checksum tasks of grails-core do'
        File testSource = new File(runner.projectDir, 'src/test/groovy/org/grails/example/MyProjectTest.groovy')
        testSource.parentFile.mkdirs()
        testSource.text = 'package org.grails.example\n\nclass MyProjectTest {}\n'
        new File(runner.projectDir, 'build.gradle') << """
tasks.register('allJars') {
    dependsOn(tasks.withType(Jar))
}
"""

        when:
        def result = executeTask("allJars", runner)

        then: 'the tests jar is skipped, as publishTestSources is off'
        result.output.contains(":testSourcesJar SKIPPED")

        and: 'the tests are not compiled for it'
        !result.output.contains(":compileTestGroovy")
        !result.output.contains(":testClasses")
    }

    def "the tests are compiled and packaged when the test sources are published"() {
        given:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'test-sources')
        runner = setGradleProperty("projectVersion", "0.0.1-SNAPSHOT", runner)

        when:
        def result = executeTask("testSourcesJar", runner)

        then:
        result.task(':testSourcesJar').outcome == TaskOutcome.SUCCESS
        result.tasks*.path.any { it in [':compileTestGroovy', ':compileTestJava'] }
        new File(runner.projectDir, 'build/libs').listFiles().any { it.name.endsWith('-tests.jar') && findJarFileEntry('META-INF/MANIFEST.MF', it) && new java.util.jar.JarFile(it).withCloseable { it.entries().toList()*.name.any { it.endsWith('.class') } } }
    }

    def "a gradle plugin project without automated publishing keeps the maven publication"() {
        given:
        File tempDir = File.createTempDir("gradle-plugin-project")
        toCleanup << tempDir

        and:
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'gradle-plugin-project')
        runner = setGradleProperty("mavenPublishUrl", tempDir.toPath().toAbsolutePath().toString(), runner)
        runner = addEnvironmentVariable("GRAILS_PUBLISH_RELEASE", "false", runner)
        new File(runner.projectDir, 'build.gradle') << """
gradlePlugin {
    automatedPublishing = false
}
"""

        when:
        def result = executeTask("publish", runner)

        then: 'there is no pluginMaven publication, so the maven publication keeps its name and gets the java component'
        result.tasks*.path.findAll { it.startsWith(':publish') && it.endsWith('PublicationToGrailsStagingRepository') }.toSet() == [
                ':publishMavenPublicationToGrailsStagingRepository',
        ] as Set
        tempDir.toPath().resolve("org/grails/example/gradle-plugin-project/0.0.1-SNAPSHOT").toFile()
                .listFiles().any { it.name ==~ /gradle-plugin-project-0\.0\.1-[0-9.]+-[0-9]+\.jar/ }
    }

    def "a Nexus URL set on a parent project does not fail a build publishing with Maven"() {
        given: 'a snapshot with the default publish type, which publishes with Maven'
        GradleRunner runner = setupTestResourceProject('other-artifacts', 'properties-from-parent-project')
        new File(runner.projectDir, 'build.gradle') << """
ext.nexusPublishUrl = 'https://nexus.example.invalid/service/local/'
"""

        when:
        def result = executeTask(":subproject:assemble", runner)

        then:
        assertTaskSuccess("assemble", result)
    }
}
