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
package org.apache.grails.gradle.publish.internal.upload

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the last upload of a release left on the remote side: the Nexus staging repository or Maven Central
 * deployment that a later build releases, drops or reports on. Kept in a file of the build directory.
 */
@CompileStatic
class PublishState {

    static final String NEXUS = 'NEXUS_PUBLISH'
    static final String CENTRAL = 'CENTRAL_PUBLISH'
    static final String NEXUS3 = 'NEXUS3_PUBLISH'

    /** NEXUS_PUBLISH, NEXUS3_PUBLISH or CENTRAL_PUBLISH */
    String type
    /** The staging repository id, the tag, or the deployment id */
    String id
    /** The API the id belongs to */
    String url
    String description
    /** Nexus 2 only: the staging profile of the repository */
    String profileId
    /** Nexus 3 only: the repository the release was uploaded into */
    String stagingRepository
    /** Nexus 3 only: the repository the release is moved to when it is released */
    String releaseRepository
    /** uploading (the upload did not complete), uploaded, released or dropped */
    String phase
    String updated

    static final String UPLOADING = 'uploading'
    static final String UPLOADED = 'uploaded'
    static final String RELEASED = 'released'
    static final String DROPPED = 'dropped'

    static PublishState read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null
        }
        Object parsed = new JsonSlurper().parseText(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))
        if (!(parsed instanceof Map)) {
            return null
        }
        Map map = parsed as Map
        new PublishState(type: map.type as String, id: map.id as String, url: map.url as String,
                description: map.description as String, profileId: map.profileId as String,
                stagingRepository: map.stagingRepository as String, releaseRepository: map.releaseRepository as String,
                phase: map.phase as String, updated: map.updated as String)
    }

    void write(Path file) {
        updated = new Date().format("yyyy-MM-dd'T'HH:mm:ssXXX")
        Map<String, String> map = [type: type, id: id, url: url, description: description, profileId: profileId,
                                   stagingRepository: stagingRepository, releaseRepository: releaseRepository, phase: phase, updated: updated]
        Files.createDirectories(file.parent)
        Files.write(file, JsonOutput.prettyPrint(JsonOutput.toJson(map.findAll { it.value != null })).getBytes(StandardCharsets.UTF_8))
    }
}
