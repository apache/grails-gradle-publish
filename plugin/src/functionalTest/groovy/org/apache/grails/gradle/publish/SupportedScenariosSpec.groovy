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

import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path

/**
 * Keeps what the plugin supports, what is documented and what is tested the same list: a publishing target, an
 * example project, a project layout or a setting cannot be added without an end to end test using it and the
 * README describing it, and a supported scenario cannot be left pending.
 */
class SupportedScenariosSpec extends Specification {

    static final Path PLUGIN_DIR = Path.of('').toAbsolutePath()
    static final Path ROOT_DIR = PLUGIN_DIR.parent
    static final Path EXAMPLES_DIR = Path.of(Objects.requireNonNull(System.getProperty('examplesDir'), 'examplesDir system property'))

    static String functionalTests
    static String mainSources
    static String readme
    static String examplesReadme

    void setupSpec() {
        functionalTests = sources(PLUGIN_DIR.resolve('src/functionalTest/groovy')).findAll { !it.key.endsWith('SupportedScenariosSpec.groovy') }.values().join('\n')
        mainSources = sources(PLUGIN_DIR.resolve('src/main/groovy')).values().join('\n')
        readme = ROOT_DIR.resolve('README.md').text
        examplesReadme = EXAMPLES_DIR.resolve('README.md').text
    }

    private static Map<String, String> sources(Path directory) {
        Map<String, String> result = [:]
        Files.walk(directory).withCloseable { stream ->
            stream.filter { Files.isRegularFile(it) && it.toString().endsWith('.groovy') }.each { Path file -> result[file.toString()] = file.text }
        }
        result
    }

    private static List<String> directories(Path parent) {
        parent.toFile().listFiles().findAll { it.directory && !(it.name in ['build', '.gradle']) }*.name.sort()
    }

    def 'every example project is run by a functional test and described in the examples README - #example'() {
        expect: 'a test sets the example up'
        functionalTests.contains("'${example}'")

        and: 'the README lists it'
        examplesReadme.contains("[${example}](${example})")

        where:
        example << directories(EXAMPLES_DIR)
    }

    def 'every project layout of the test resources is used by a functional test - #style/#layout'() {
        expect:
        functionalTests.contains("'${layout}'")

        where:
        [style, layout] << ['legacy-apply', 'plugins-block', 'other-artifacts'].collectMany { String candidate ->
            directories(PLUGIN_DIR.resolve("src/functionalTest/resources/publish-projects/${candidate}")).collect { [candidate, it] }
        }
    }

    def 'every publish type is published to end to end, as a snapshot and as a release, and documented - #type'() {
        expect: 'a functional test publishes snapshots and releases with it (MAVEN_PUBLISH and NEXUS_PUBLISH are the defaults)'
        type == PublishType.MAVEN_PUBLISH || functionalTests.contains("'snapshotPublishType', '${type}'")
        type == PublishType.NEXUS_PUBLISH || functionalTests.contains("'releasePublishType', '${type}'") ||
                functionalTests.contains("releasePublishType: '${type}'")

        and: 'the README explains it'
        readme.contains("`${type}`")
        examplesReadme.contains(type.name())

        where:
        type << PublishType.values().toList()
    }

    def 'every build wide task is run by a functional test and documented - #task'() {
        expect:
        functionalTests.contains(task)
        readme.contains("`${task}`")

        where:
        task << [GrailsPublishRootPlugin.UPLOAD_TASK, GrailsPublishRootPlugin.RELEASE_TASK, GrailsPublishRootPlugin.DROP_TASK,
                 GrailsPublishRootPlugin.STATUS_TASK, GrailsPublishGradlePlugin.STAGE_TASK, 'publishToMavenLocal', 'install']
    }

    def 'every environment variable the plugin reads is documented, and all but tuning knobs are used by a functional test - #variable'() {
        expect:
        readme.contains(variable)
        tuning || functionalTests.contains(variable)

        where:
        variable << environmentVariables()
        tuning = variable in ['GRAILS_PUBLISH_PARALLEL_UPLOADS', 'GRAILS_PUBLISH_UPLOAD_ATTEMPTS', 'GRAILS_PUBLISH_REQUEST_TIMEOUT_SECONDS',
                              'GRAILS_PUBLISH_TRANSITION_TIMEOUT_SECONDS']
    }

    def 'the plugin reads a healthy number of environment variables, so the check above is not vacuous'() {
        expect:
        environmentVariables().size() > 25
        environmentVariables().containsAll(['MAVEN_PUBLISH_URL', 'NEXUS_PUBLISH_URL', 'NEXUS3_PUBLISH_URL', 'CENTRAL_PUBLISH_USERNAME',
                                            'SIGNING_SECRET_KEY', 'SIGNING_KEYRING', 'GRAILS_PUBLISH_RELEASE', 'GRAILS_PUBLISH_DEPLOYMENT_ID'])
    }

    /** The variables named in string literals of the plugin's sources, by the prefixes the plugin uses */
    private static List<String> environmentVariables() {
        String sources = mainSources ?: PLUGIN_DIR.resolve('src/main/groovy').toFile().with { File directory ->
            List<String> texts = []
            directory.eachFileRecurse { File file -> if (file.name.endsWith('.groovy')) { texts << file.text } }
            texts.join('\n')
        }
        (sources =~ /'((?:MAVEN_PUBLISH|NEXUS_PUBLISH|NEXUS3_PUBLISH|CENTRAL_PUBLISH|GRAILS_PUBLISH|SIGNING)_[A-Z0-9_]+|SIGNING_KEY)'/)
                .collect { List<String> match -> match[1] }.unique().sort()
    }

    def 'no supported scenario is left pending'() {
        expect: 'a pending feature is a scenario the plugin does not support, and says why'
        (functionalTests =~ /@PendingFeature(\([^)]*\))?\s*\n\s*(?:\/\/[^\n]*\n\s*)*def ["']([^"']+)["']/).collect { List<String> match -> match[2] } ==
                ['project without sources fails grailsPublish apply']
    }

    def 'the tasks of the Nexus publish plugin the plugin used to wrap are only mentioned where the README explains the upgrade'() {
        given:
        int upgrading = readme.indexOf('Upgrading from 1.x')
        int afterUpgrading = readme.indexOf('Development Setup')

        expect:
        upgrading > 0 && afterUpgrading > upgrading
        String rest = readme.substring(0, upgrading) + readme.substring(afterUpgrading)
        !rest.contains('publishToSonatype') && !rest.contains('SonatypeStagingRepository') && !rest.contains('nexusPublishing')
        !examplesReadme.contains('publishToSonatype')
        !examplesReadme.contains('WireMock')
    }
}
