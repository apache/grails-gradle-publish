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

import groovy.transform.CompileStatic
import groovy.transform.EqualsAndHashCode

/** The coordinates of a staged module, found by its pom */
@CompileStatic
@EqualsAndHashCode
class StagedModule {

    String groupId
    String artifactId
    String version

    /** As the plugin decides whether a project is a release: any version ending in SNAPSHOT is a snapshot */
    boolean isSnapshot() {
        version.endsWith('SNAPSHOT')
    }

    /** The directory of the module version below the repository root */
    String getDirectory() {
        "${groupId.replace('.', '/')}/${artifactId}/${version}"
    }

    @Override
    String toString() {
        "${groupId}:${artifactId}:${version}"
    }
}
