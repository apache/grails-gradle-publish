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
package org.apache.grails.gradle.publish.internal

import groovy.transform.CompileStatic
import org.apache.grails.gradle.publish.PublishType
import org.apache.grails.gradle.publish.internal.http.HttpSettings

import java.nio.file.Path
import java.time.Duration

/**
 * Everything the remote side of publishing needs to know, resolved from the build's properties and environment.
 * Nothing in here is defaulted to a location: a URL is either configured, or belongs to a target the build chose
 * explicitly (Maven Central for {@code CENTRAL_PUBLISH}).
 */
@CompileStatic
class RemoteConfiguration {

    static final String CENTRAL_URL = 'https://central.sonatype.com'
    static final String CENTRAL_SNAPSHOT_URL = 'https://central.sonatype.com/repository/maven-snapshots/'

    /** Set by GRAILS_PUBLISH_RELEASE; if null, the staged versions decide */
    Boolean release
    PublishType snapshotPublishType = PublishType.MAVEN_PUBLISH
    PublishType releasePublishType = PublishType.NEXUS_PUBLISH

    String mavenUrl
    String mavenUsername
    String mavenPassword

    String nexusUrl
    String nexusSnapshotUrl
    String nexusUsername
    String nexusPassword
    String nexusStagingProfileId
    String nexusDescription
    /** Whether the sha256 and sha512 checksum files are uploaded to Nexus */
    boolean nexusSha2Checksums = true

    /** The root of the Nexus 3 server */
    String nexus3Url
    String nexus3Username
    String nexus3Password
    /** The hosted repository a release is uploaded into */
    String nexus3StagingRepository
    /** The hosted repository a release is moved to when it is released */
    String nexus3ReleaseRepository
    /** The hosted repository snapshots are uploaded to */
    String nexus3SnapshotRepository
    /** The tag of the release; if null, one is made from the build's name, the version and the time */
    String nexus3Tag

    String centralUrl = CENTRAL_URL
    String centralSnapshotUrl = CENTRAL_SNAPSHOT_URL
    String centralUsername
    String centralPassword
    String centralDescription
    /** USER_MANAGED (publishing is a separate, explicit step) or AUTOMATIC */
    String centralPublishingType = 'USER_MANAGED'

    /** The staging repository or deployment to act on, instead of the one recorded by the last upload */
    String deploymentId

    /** Used to describe the upload when no description is configured */
    String buildName

    int parallelism = 4
    HttpSettings http = new HttpSettings()
    /** How long to wait for Nexus or Maven Central to validate, close or release */
    Duration transitionTimeout = Duration.ofMinutes(30)
    Duration pollInterval = Duration.ofSeconds(10)
    /** Whether plain http is accepted for hosts other than this machine */
    boolean allowInsecureProtocol

    /** Records what the last upload left on the remote side */
    Path stateFile
    /** For the Maven Central bundle and the record of uploaded files */
    Path workDirectory
    /** A Maven repository given as a path instead of a URL is a directory, relative to this one */
    Path baseDirectory
}
