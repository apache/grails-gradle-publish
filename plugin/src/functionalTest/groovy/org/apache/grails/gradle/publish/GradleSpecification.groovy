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
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.BuildTask
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

abstract class GradleSpecification extends Specification {

    private static Path basePath

    private static GradleRunner gradleRunner

    /** The Gradle user home of every build the functional tests run */
    protected static Path testKitDirectory

    void setupSpec() {
        basePath = Files.createTempDirectory("gradle-projects")
        testKitDirectory = Files.createDirectories(basePath.resolve('.gradle'))
        // The test kit directory is the Gradle user home of every build, so its gradle.properties win over those of
        // the projects: every build runs with the configuration cache and fails on any configuration cache problem
        testKitDirectory.resolve('gradle.properties').toFile().text = '''\
            org.gradle.configuration-cache=true
            org.gradle.configuration-cache.problems=fail
            '''.stripIndent()
        // Every build resolves the plugin under test from the repository this build published it to: the examples
        // name the local Maven repository, which is where someone running one by hand publishes the plugin first
        Path initScripts = Files.createDirectories(testKitDirectory.resolve('init.d'))
        String pluginRepository = Path.of(System.getProperty('localMavenPath')).toUri().toString()
        initScripts.resolve('plugin-under-test.init.gradle').toFile().text = """\
            beforeSettings { settings ->
                settings.pluginManagement.repositories {
                    maven {
                        name = 'PluginUnderTest'
                        url = uri('${pluginRepository}')
                    }
                    // declaring a repository replaces the default, which a build that declares none relies on
                    gradlePluginPortal()
                }
            }
            gradle.lifecycle.beforeProject { project ->
                project.buildscript.repositories {
                    maven {
                        name = 'PluginUnderTest'
                        url = project.uri('${pluginRepository}')
                    }
                }
            }
            """.stripIndent()
        gradleRunner = GradleRunner.create()
                .withPluginClasspath()
                .withTestKitDir(testKitDirectory.toFile())
    }

    void setup() {
        gradleRunner.environment?.clear()
        gradleRunner = addEnvironmentVariable(
                "LOCAL_MAVEN_PATH",
                System.getProperty("localMavenPath"),
                gradleRunner
        )

        gradleRunner = setGradleProperty(
                "grailsGradlePluginVersion",
                System.getProperty("grailsGradlePluginVersion"),
                gradleRunner
        )

        gradleRunner = setGradleProperty(
                "grailsPublishVersion",
                System.getProperty("grailsGradlePluginVersion"),
                gradleRunner
        )

        gradleRunner = setGradleProperty(
                "groovyVersion",
                System.getProperty("groovyVersion"),
                gradleRunner
        )
    }

    GradleRunner addEnvironmentVariable(String key, String value, GradleRunner runner) {
        Map environment = runner.environment
        if (environment) {
            environment.put(key, value)

            return runner
        } else {
            return runner.withEnvironment([(key): value])
        }
    }

    GradleRunner setGradleProperty(String key, String value, GradleRunner runner) {
        addEnvironmentVariable("ORG_GRADLE_PROJECT_${key}", value, runner)
    }

    void cleanup() {
        basePath.toFile().listFiles().each {
            // Reuse the gradle cache from previous tests
            if (it.name == ".gradle") {
                return
            }

            FileUtils.deleteQuietly(it)
        }
    }

    void cleanupSpec() {
        FileUtils.deleteQuietly(basePath.toFile())
    }

    /** The example projects at the root of this repository, which the functional tests run */
    static final Path EXAMPLES_DIR = Path.of(Objects.requireNonNull(System.getProperty('examplesDir'), 'examplesDir system property'))

    /**
     * Copies the named example (without any leftover build output) and returns a runner rooted at it, or at a build
     * nested in it.
     */
    protected GradleRunner setupExample(String exampleName, String nestedBuild = null) {
        Path source = EXAMPLES_DIR.resolve(exampleName)
        if (!Files.isDirectory(source)) {
            throw new IllegalArgumentException("No example named `$exampleName` exists under $EXAMPLES_DIR")
        }
        Path destination = createProjectDir(exampleName)
        FileUtils.copyDirectory(source.toFile(), destination.toFile(), { File file ->
            !(file.directory && file.name in ['build', '.gradle'])
        } as FileFilter)

        setupProject(destination.resolve(nestedBuild ?: '.'))
    }

    protected GradleRunner setupProject(Path projectDirectory) {
        gradleRunner.withProjectDir(projectDirectory.toFile())
    }

    protected Path createProjectDir(String projectName) {
        Objects.requireNonNull(projectName, "projectName must not be null")

        Path destinationDir = basePath.resolve(projectName)
        Files.createDirectories(destinationDir)

        destinationDir
    }

    protected BuildResult executeTask(String taskName, List<String> otherArguments = [], GradleRunner gradleRunner) {
        // fail on deprecation warnings, so that anything removed in the next major Gradle version is caught early
        List arguments = [taskName, "--stacktrace", "--warning-mode=fail"]
        arguments.addAll(otherArguments)

        gradleRunner.withArguments(arguments).forwardOutput().build()
    }

    protected void assertTaskSuccess(String taskName, BuildResult result) {
        def tasks = result.tasks.find { it.path.endsWith(":${taskName}") }
        if (!tasks) {
            throw new IllegalStateException("No tasks were found for `${taskName}`")
        }

        tasks.each { BuildTask task ->
            if (task.outcome != TaskOutcome.SUCCESS) {
                throw new IllegalStateException("Task $taskName failed with outcome $task.outcome")
            }
        }
    }

    protected void assertBuildSuccess(BuildResult result, List<String> ignoreTaskNames = []) {
        def results = result.tasks.groupBy { it.outcome }

        for (String ignoredTaskName : ignoreTaskNames) {
            for (BuildTask ignoredTask : result.tasks.findAll { it.path.endsWith("${ignoredTaskName}") }) {
                def taskOutComeTasks = results.get(ignoredTask.outcome)
                taskOutComeTasks.remove(ignoredTask)
                if (!taskOutComeTasks) {
                    results.remove(ignoredTask.outcome)
                }
            }
        }

        if (results.keySet().size() != 1) {
            throw new IllegalStateException("Unexpected Task failures: ${results.findAll { it.key != TaskOutcome.SUCCESS }}")
        }
    }

    protected boolean findJarFileEntry(String path, File file) {
        try (JarFile jarFile = new JarFile(file)) {
            return jarFile.getEntry(path) != null
        }
    }

    protected String readJarFileEntry(String path, File file) {
        try (JarFile jarFile = new JarFile(file)) {
            def entry = jarFile.getEntry(path)
            return entry == null ? null : jarFile.getInputStream(entry).getText('UTF-8')
        }
    }
}
