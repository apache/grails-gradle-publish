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

import groovy.transform.CompileStatic

/**
 * Where a build publishes to. Chosen separately for snapshots and for releases with the properties
 * {@code snapshotPublishType} and {@code releasePublishType}.
 */
@CompileStatic
enum PublishType {

    /** A plain Maven repository: Artifactory, Nexus Repository 3, a directory. Files are uploaded as they are. */
    MAVEN_PUBLISH,

    /**
     * Sonatype Nexus Repository Manager with staging (Nexus 2 / Pro, e.g. repository.apache.org): a release is
     * uploaded into a staging repository, which is closed and later released or dropped.
     */
    NEXUS_PUBLISH,

    /**
     * Sonatype Nexus Repository 3 with staging (licensed editions): a release is uploaded into a hosted repository
     * and tagged, and later promoted by moving the tagged components to another hosted repository, or deleted.
     */
    NEXUS3_PUBLISH,

    /**
     * The Maven Central Publisher Portal: a release is uploaded as one deployment, validated, and later published
     * or dropped.
     */
    CENTRAL_PUBLISH
}
