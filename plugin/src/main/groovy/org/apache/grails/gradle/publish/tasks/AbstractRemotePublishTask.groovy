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
package org.apache.grails.gradle.publish.tasks

import groovy.transform.CompileStatic
import org.apache.grails.gradle.publish.PublishType
import org.apache.grails.gradle.publish.internal.RemoteConfiguration
import org.apache.grails.gradle.publish.internal.RemotePublisher
import org.apache.grails.gradle.publish.internal.http.HttpSettings
import org.gradle.api.DefaultTask
import org.gradle.api.InvalidUserDataException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.work.DisableCachingByDefault

import java.time.Duration

/**
 * Base of the tasks that talk to the repository a build publishes to. Every setting is a lazy property, read from
 * Gradle properties or environment variables when the task runs, so credentials are never part of a stored
 * configuration cache entry.
 */
@CompileStatic
@DisableCachingByDefault(because = 'Talks to a remote repository')
abstract class AbstractRemotePublishTask extends DefaultTask {

    /** {@code true} or {@code false} from GRAILS_PUBLISH_RELEASE; if absent, the staged versions decide */
    @Internal
    abstract Property<String> getReleaseOverride()

    @Internal
    abstract Property<String> getSnapshotPublishType()

    @Internal
    abstract Property<String> getReleasePublishType()

    @Internal
    abstract Property<String> getMavenUrl()

    @Internal
    abstract Property<String> getMavenUsername()

    @Internal
    abstract Property<String> getMavenPassword()

    @Internal
    abstract Property<String> getNexusUrl()

    @Internal
    abstract Property<String> getNexusSnapshotUrl()

    @Internal
    abstract Property<String> getNexusUsername()

    @Internal
    abstract Property<String> getNexusPassword()

    @Internal
    abstract Property<String> getNexusStagingProfileId()

    @Internal
    abstract Property<String> getNexusDescription()

    @Internal
    abstract Property<String> getNexusSha2Checksums()

    @Internal
    abstract Property<String> getNexus3Url()

    @Internal
    abstract Property<String> getNexus3Username()

    @Internal
    abstract Property<String> getNexus3Password()

    @Internal
    abstract Property<String> getNexus3StagingRepository()

    @Internal
    abstract Property<String> getNexus3ReleaseRepository()

    @Internal
    abstract Property<String> getNexus3SnapshotRepository()

    @Internal
    abstract Property<String> getNexus3Tag()

    @Internal
    abstract Property<String> getCentralUrl()

    @Internal
    abstract Property<String> getCentralSnapshotUrl()

    @Internal
    abstract Property<String> getCentralUsername()

    @Internal
    abstract Property<String> getCentralPassword()

    @Internal
    abstract Property<String> getCentralDescription()

    @Internal
    abstract Property<String> getCentralPublishingType()

    /** The Nexus staging repository or Maven Central deployment to act on, instead of the last one uploaded */
    @Internal
    abstract Property<String> getDeploymentId()

    @Internal
    abstract Property<String> getBuildName()

    @Internal
    abstract Property<String> getParallelism()

    @Internal
    abstract Property<String> getMaxAttempts()

    @Internal
    abstract Property<String> getRetryDelayMillis()

    @Internal
    abstract Property<String> getRequestTimeoutSeconds()

    @Internal
    abstract Property<String> getTransitionTimeoutSeconds()

    @Internal
    abstract Property<String> getPollIntervalMillis()

    @Internal
    abstract Property<String> getAllowInsecureProtocol()

    @Internal
    abstract RegularFileProperty getStateFile()

    @Internal
    abstract DirectoryProperty getWorkDirectory()

    /** The directory a repository given as a relative path is resolved against: the root project's */
    @Internal
    abstract DirectoryProperty getBaseDirectory()

    /** Whether the root project's task of the same name runs in this build; then this one has nothing to do */
    @Internal
    abstract Property<Boolean> getSupersededByRoot()

    protected RemotePublisher createPublisher() {
        new RemotePublisher(toConfiguration())
    }

    protected RemoteConfiguration toConfiguration() {
        RemoteConfiguration configuration = new RemoteConfiguration()
        // as the project plugin reads it: a variable that is set decides, and anything but `true`, a blank value
        // included, is a snapshot
        String release = releaseOverride.orNull
        if (release != null) {
            configuration.release = Boolean.parseBoolean(release.trim())
        }
        configuration.snapshotPublishType = publishType(snapshotPublishType, 'snapshotPublishType', PublishType.MAVEN_PUBLISH)
        configuration.releasePublishType = publishType(releasePublishType, 'releasePublishType', PublishType.NEXUS_PUBLISH)

        configuration.mavenUrl = text(mavenUrl)
        configuration.mavenUsername = text(mavenUsername)
        configuration.mavenPassword = text(mavenPassword)

        configuration.nexusUrl = text(nexusUrl)
        configuration.nexusSnapshotUrl = text(nexusSnapshotUrl)
        configuration.nexusUsername = text(nexusUsername)
        configuration.nexusPassword = text(nexusPassword)
        configuration.nexusStagingProfileId = text(nexusStagingProfileId)
        configuration.nexusDescription = text(nexusDescription)
        configuration.nexusSha2Checksums = !'false'.equalsIgnoreCase(text(nexusSha2Checksums))

        configuration.nexus3Url = text(nexus3Url)
        configuration.nexus3Username = text(nexus3Username)
        configuration.nexus3Password = text(nexus3Password)
        configuration.nexus3StagingRepository = text(nexus3StagingRepository)
        configuration.nexus3ReleaseRepository = text(nexus3ReleaseRepository)
        configuration.nexus3SnapshotRepository = text(nexus3SnapshotRepository)
        configuration.nexus3Tag = text(nexus3Tag)

        configuration.centralUrl = text(centralUrl) ?: RemoteConfiguration.CENTRAL_URL
        configuration.centralSnapshotUrl = text(centralSnapshotUrl) ?: RemoteConfiguration.CENTRAL_SNAPSHOT_URL
        configuration.centralUsername = text(centralUsername)
        configuration.centralPassword = text(centralPassword)
        configuration.centralDescription = text(centralDescription)
        String publishingType = text(centralPublishingType)?.toUpperCase()
        if (publishingType != null) {
            if (!(publishingType in ['USER_MANAGED', 'AUTOMATIC'])) {
                throw new InvalidUserDataException("CENTRAL_PUBLISH_PUBLISHING_TYPE must be USER_MANAGED or AUTOMATIC, not `${publishingType}`")
            }
            configuration.centralPublishingType = publishingType
        }

        configuration.deploymentId = text(deploymentId)
        configuration.buildName = text(buildName)
        configuration.parallelism = number(parallelism, 'grailsPublishParallelUploads', configuration.parallelism, 1)

        HttpSettings http = new HttpSettings()
        http.maxAttempts = number(maxAttempts, 'grailsPublishUploadAttempts', http.maxAttempts, 1)
        http.retryDelay = Duration.ofMillis(number(retryDelayMillis, 'grailsPublishRetryDelayMillis', http.retryDelay.toMillis() as int, 0))
        http.requestTimeout = Duration.ofSeconds(number(requestTimeoutSeconds, 'grailsPublishRequestTimeoutSeconds', http.requestTimeout.toSeconds() as int, 1))
        configuration.http = http
        configuration.transitionTimeout = Duration.ofSeconds(number(transitionTimeoutSeconds, 'grailsPublishTransitionTimeoutSeconds',
                configuration.transitionTimeout.toSeconds() as int, 1))
        configuration.pollInterval = Duration.ofMillis(number(pollIntervalMillis, 'grailsPublishPollIntervalMillis',
                configuration.pollInterval.toMillis() as int, 1))
        configuration.allowInsecureProtocol = Boolean.parseBoolean(text(allowInsecureProtocol) ?: 'false')

        configuration.stateFile = stateFile.get().asFile.toPath()
        configuration.workDirectory = workDirectory.get().asFile.toPath()
        configuration.baseDirectory = baseDirectory.get().asFile.toPath()
        configuration
    }

    private static String text(Property<String> property) {
        String value = property.orNull?.trim()
        value ? value : null
    }

    private static PublishType publishType(Property<String> property, String name, PublishType fallback) {
        String value = text(property)
        if (value == null) {
            return fallback
        }
        try {
            return PublishType.valueOf(value)
        } catch (IllegalArgumentException ignored) {
            throw new InvalidUserDataException("`${value}` is not a valid ${name}; use one of ${PublishType.values().join(', ')}")
        }
    }

    private static int number(Property<String> property, String name, int fallback, int minimum) {
        String value = text(property)
        if (value == null) {
            return fallback
        }
        if (!(value ==~ /\d{1,9}/) || (value as int) < minimum) {
            throw new InvalidUserDataException("`${value}` is not a valid value for ${name}; use a whole number of at least ${minimum}")
        }
        value as int
    }
}
