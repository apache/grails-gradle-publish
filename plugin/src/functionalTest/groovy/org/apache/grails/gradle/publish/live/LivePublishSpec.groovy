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
package org.apache.grails.gradle.publish.live

import org.apache.grails.gradle.publish.examples.ExampleProjectSpecification
import org.apache.grails.gradle.publish.examples.TestSigningKey
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpResult
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Requires

/**
 * Publishes example projects to REAL repositories, to catch what a local stand-in cannot: a change in the API of a
 * repository manager, or behaviour the stand-ins got wrong. Every feature is skipped unless the environment names
 * its target, so a normal build never runs any of them; the `Live publish tests` workflow runs them on demand.
 *
 * Nothing here releases anything: releases to Nexus and Maven Central are uploaded, checked, and dropped again.
 *
 * <pre>
 * Plain Maven repository (Artifactory, GitHub Packages, Nexus 3 without staging):
 *   LIVE_MAVEN_URL, LIVE_MAVEN_USERNAME, LIVE_MAVEN_PASSWORD
 * Nexus Repository Manager 2 with staging:
 *   LIVE_NEXUS_URL (.../service/local/), LIVE_NEXUS_USERNAME, LIVE_NEXUS_PASSWORD, optional LIVE_NEXUS_STAGING_PROFILE_ID
 * Nexus Repository 3 with staging:
 *   LIVE_NEXUS3_URL, LIVE_NEXUS3_USERNAME, LIVE_NEXUS3_PASSWORD, LIVE_NEXUS3_STAGING_REPOSITORY, LIVE_NEXUS3_RELEASE_REPOSITORY
 * Maven Central:
 *   LIVE_CENTRAL_USERNAME, LIVE_CENTRAL_PASSWORD (a user token)
 * For all of them:
 *   LIVE_GROUP            the group id to publish under (for Maven Central and Nexus: one the account may publish to);
 *                         org.grails.example if not set
 *   LIVE_SIGNING_SECRET_KEY, LIVE_SIGNING_PASSPHRASE
 *                         an armored key to sign releases with; required for Maven Central, whose validation also
 *                         needs the public key on a key server. Without it releases are published unsigned.
 * </pre>
 */
class LivePublishSpec extends ExampleProjectSpecification {

    static final String EXAMPLE = 'simple-library'

    /** Unique per run, so that a repository that does not allow redeploying a version accepts every run */
    static final String RELEASE_VERSION = "0.0.${System.currentTimeMillis().intdiv(1000)}"

    static String env(String name) {
        System.getenv(name)?.trim() ?: null
    }

    static String getGroup() {
        env('LIVE_GROUP') ?: 'org.grails.example'
    }

    HttpTransport transport = new HttpTransport()

    def cleanup() {
        transport.close()
    }

    /** The key releases to a plain Maven repository are signed with when none is configured: generated for the run */
    TestSigningKey generatedKey

    /** The example, publishing under the configured group */
    private GradleRunner example(String name, String version, Map<String, String> environment, boolean generateKey = false) {
        GradleRunner runner = setGradleProperty('projectVersion', version, setupExample(name))
        new File(runner.projectDir, 'build.gradle') << "\ngroup = '${group}'\n"
        new File(runner.projectDir, 'build.gradle').parentFile.eachDir { File directory ->
            File subproject = new File(directory, 'build.gradle')
            if (subproject.file) {
                subproject << "\ngroup = '${group}'\n"
            }
        }
        Map<String, String> signing
        if (env('LIVE_SIGNING_SECRET_KEY')) {
            signing = [SIGNING_SECRET_KEY: env('LIVE_SIGNING_SECRET_KEY'), SIGNING_PASSPHRASE: env('LIVE_SIGNING_PASSPHRASE') ?: '']
        } else if (generateKey) {
            generatedKey = TestSigningKey.generate(null)
            signing = [SIGNING_SECRET_KEY: generatedKey.writeArmoredSecretKey(createTempRepository('live-key').resolve('key.asc').toFile()).text]
        } else {
            signing = [GRAILS_PUBLISH_SIGN: 'false']
        }
        withEnvironment(runner, signing + environment)
    }

    private static String path(String artifactId, String version, String file) {
        "${group.replace('.', '/')}/${artifactId}/${version}/${file}"
    }

    private HttpResult download(String baseUrl, String relativePath, HttpCredentials credentials) {
        transport.get(URI.create((baseUrl.endsWith('/') ? baseUrl : baseUrl + '/') + relativePath), credentials)
    }

    // ------------------------------------------------------------------ plain Maven repository

    private static Map<String, String> mavenEnvironment() {
        [MAVEN_PUBLISH_URL: env('LIVE_MAVEN_URL'), MAVEN_PUBLISH_USERNAME: env('LIVE_MAVEN_USERNAME'), MAVEN_PUBLISH_PASSWORD: env('LIVE_MAVEN_PASSWORD')]
    }

    private static HttpCredentials mavenCredentials() {
        HttpCredentials.basic(env('LIVE_MAVEN_USERNAME'), env('LIVE_MAVEN_PASSWORD'))
    }

    @Requires({ System.getenv('LIVE_MAVEN_URL') })
    def "a release is published to a real Maven repository and can be downloaded from it"() {
        given:
        GradleRunner runner = setGradleProperty('releasePublishType', 'MAVEN_PUBLISH', example(EXAMPLE, RELEASE_VERSION, mavenEnvironment(), true))

        when:
        BuildResult result = run(runner, 'publish')

        then:
        result.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        result.task(':signMavenPublication').outcome == TaskOutcome.SUCCESS

        and: 'every artifact is served back with a signature that verifies (when the key was generated for this run)'
        generatedKey == null || ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module'].every { String suffix ->
            String file = path(EXAMPLE, RELEASE_VERSION, "${EXAMPLE}-${RELEASE_VERSION}${suffix}")
            HttpResult artifact = download(env('LIVE_MAVEN_URL'), file, mavenCredentials())
            HttpResult signature = download(env('LIVE_MAVEN_URL'), file + '.asc', mavenCredentials())
            assert artifact.status == 200 && signature.status == 200: "${file}: ${artifact.status}, signature ${signature.status}"
            generatedKey.verifies(artifact.body, signature.body)
        }

        and: 'with the checksums Maven clients verify'
        download(env('LIVE_MAVEN_URL'), path(EXAMPLE, RELEASE_VERSION, "${EXAMPLE}-${RELEASE_VERSION}.jar.sha1"), mavenCredentials()).status == 200

        and: 'the pom and the jar are served back'
        HttpResult pom = download(env('LIVE_MAVEN_URL'), path(EXAMPLE, RELEASE_VERSION, "${EXAMPLE}-${RELEASE_VERSION}.pom"), mavenCredentials())
        pom.status == 200
        pom.text.contains("<artifactId>${EXAMPLE}</artifactId>")
        pom.text.contains("<version>${RELEASE_VERSION}</version>")
        download(env('LIVE_MAVEN_URL'), path(EXAMPLE, RELEASE_VERSION, "${EXAMPLE}-${RELEASE_VERSION}.jar"), mavenCredentials()).status == 200

        and: 'the repository lists the version'
        HttpResult metadata = download(env('LIVE_MAVEN_URL'), "${group.replace('.', '/')}/${EXAMPLE}/maven-metadata.xml", mavenCredentials())
        metadata.status == 200
        metadata.text.contains("<version>${RELEASE_VERSION}</version>")
    }

    @Requires({ System.getenv('LIVE_MAVEN_URL') })
    def "a snapshot is published twice to a real Maven repository, and the second build is the one it serves"() {
        given:
        String version = '0.0.1-SNAPSHOT'
        GradleRunner runner = example(EXAMPLE, version, mavenEnvironment())

        when:
        BuildResult first = run(runner, 'publish')
        BuildResult second = run(runner, 'publish')

        then:
        first.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        second.task(':uploadPublications').outcome == TaskOutcome.SUCCESS

        and: 'the metadata of the snapshot names a timestamped build, which is there'
        HttpResult metadata = download(env('LIVE_MAVEN_URL'), path(EXAMPLE, version, 'maven-metadata.xml'), mavenCredentials())
        metadata.status == 200
        def timestamp = metadata.text =~ /<timestamp>([0-9.]+)<\/timestamp>/
        def buildNumber = metadata.text =~ /<buildNumber>(\d+)<\/buildNumber>/
        timestamp.find() && buildNumber.find()
        download(env('LIVE_MAVEN_URL'), path(EXAMPLE, version, "${EXAMPLE}-0.0.1-${timestamp.group(1)}-${buildNumber.group(1)}.pom"), mavenCredentials()).status == 200
    }

    @Requires({ System.getenv('LIVE_MAVEN_URL') })
    def "the projects of a real multi-project build are published together, and one of them on its own"() {
        given:
        String version = "0.1.${System.currentTimeMillis().intdiv(1000)}"
        GradleRunner runner = setGradleProperty('releasePublishType', 'MAVEN_PUBLISH', example('multi-project-per-subproject', version, mavenEnvironment()))

        when: 'one project is published on its own'
        BuildResult one = run(runner, ':core:publish')

        then:
        one.task(':core:uploadPublications').outcome == TaskOutcome.SUCCESS
        download(env('LIVE_MAVEN_URL'), path('core', version, "core-${version}.pom"), mavenCredentials()).status == 200
        download(env('LIVE_MAVEN_URL'), path('extras', version, "extras-${version}.pom"), mavenCredentials()).status in [401, 403, 404]

        when: 'the rest follows, each project on its own, since the first is already there'
        BuildResult rest = run(runner, ':extras:publish')

        then:
        rest.task(':extras:uploadPublications').outcome == TaskOutcome.SUCCESS
        download(env('LIVE_MAVEN_URL'), path('extras', version, "extras-${version}.pom"), mavenCredentials()).status == 200
    }

    // ------------------------------------------------------------------ Nexus 2 staging

    @Requires({ System.getenv('LIVE_NEXUS_URL') })
    def "a release is staged in a real Nexus 2, closed, reported on and dropped"() {
        given:
        Map<String, String> environment = [
                NEXUS_PUBLISH_URL        : env('LIVE_NEXUS_URL'),
                NEXUS_PUBLISH_USERNAME   : env('LIVE_NEXUS_USERNAME'),
                NEXUS_PUBLISH_PASSWORD   : env('LIVE_NEXUS_PASSWORD'),
                NEXUS_PUBLISH_DESCRIPTION: "grails-publish live test ${RELEASE_VERSION} (will be dropped)" as String,
        ]
        if (env('LIVE_NEXUS_STAGING_PROFILE_ID')) {
            environment.NEXUS_PUBLISH_STAGING_PROFILE_ID = env('LIVE_NEXUS_STAGING_PROFILE_ID')
        }
        GradleRunner runner = example(EXAMPLE, RELEASE_VERSION, environment)

        when:
        BuildResult publish
        BuildResult status
        try {
            publish = run(runner, 'publish')
            status = run(runner, 'publicationStatus')
        } finally {
            // whatever happened, nothing is left behind
            dropQuietly(runner)
        }

        then:
        publish.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publish.output.contains('is closed and ready to be verified')
        status.output =~ /Nexus staging repository \S+: closed/

        when:
        BuildResult after = run(runner, 'publicationStatus')

        then:
        after.output.contains('does not exist')
    }

    // ------------------------------------------------------------------ Nexus 3 staging

    @Requires({ System.getenv('LIVE_NEXUS3_URL') })
    def "a release is staged in a real Nexus 3 under a tag, reported on and dropped"() {
        given:
        GradleRunner runner = setGradleProperty('releasePublishType', 'NEXUS3_PUBLISH', example(EXAMPLE, RELEASE_VERSION, [
                NEXUS3_PUBLISH_URL               : env('LIVE_NEXUS3_URL'),
                NEXUS3_PUBLISH_USERNAME          : env('LIVE_NEXUS3_USERNAME'),
                NEXUS3_PUBLISH_PASSWORD          : env('LIVE_NEXUS3_PASSWORD'),
                NEXUS3_PUBLISH_STAGING_REPOSITORY: env('LIVE_NEXUS3_STAGING_REPOSITORY'),
                NEXUS3_PUBLISH_RELEASE_REPOSITORY: env('LIVE_NEXUS3_RELEASE_REPOSITORY'),
        ]))

        when:
        BuildResult publish
        BuildResult status
        try {
            publish = run(runner, 'publish')
            status = run(runner, 'publicationStatus')
        } finally {
            dropQuietly(runner)
        }

        then: 'the module was uploaded by Maven layout, and Nexus found it to tag it'
        publish.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publish.output.contains('is staged in the Nexus repository')
        status.output =~ /Nexus tag \S+: 1 component staged in .*, 0 released in/

        when:
        BuildResult after = run(runner, 'publicationStatus')

        then:
        after.output =~ /Nexus tag \S+: 0 components staged in .*, 0 released in/
    }

    // ------------------------------------------------------------------ Maven Central

    @Requires({ System.getenv('LIVE_CENTRAL_USERNAME') && System.getenv('LIVE_SIGNING_SECRET_KEY') })
    def "a release is uploaded to the real Maven Central Portal, validated, reported on and dropped, never published"() {
        given:
        GradleRunner runner = setGradleProperty('releasePublishType', 'CENTRAL_PUBLISH', example(EXAMPLE, RELEASE_VERSION, [
                CENTRAL_PUBLISH_USERNAME       : env('LIVE_CENTRAL_USERNAME'),
                CENTRAL_PUBLISH_PASSWORD       : env('LIVE_CENTRAL_PASSWORD'),
                CENTRAL_PUBLISH_PUBLISHING_TYPE: 'USER_MANAGED',
                CENTRAL_PUBLISH_DESCRIPTION    : "grails-publish live test ${RELEASE_VERSION} (will be dropped)" as String,
        ]))

        when:
        BuildResult publish
        BuildResult status
        try {
            publish = run(runner, 'publish')
            status = run(runner, 'publicationStatus')
        } finally {
            dropQuietly(runner)
        }

        then:
        publish.task(':uploadPublications').outcome == TaskOutcome.SUCCESS
        publish.output.contains('is validated and ready to be verified')
        status.output =~ /Maven Central deployment \S+: VALIDATED/

        when: 'the dropped deployment is asked for'
        BuildResult after = runAndFail(runner, 'publicationStatus')

        then:
        after.output.contains('may have been dropped')
    }

    private void dropQuietly(GradleRunner runner) {
        try {
            run(runner, 'dropPublications')
        } catch (Exception e) {
            System.err.println("Could not drop the release of the live test, drop it by hand: ${e.message?.readLines()?.find()}")
        }
    }
}
