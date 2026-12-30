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
package org.apache.grails.gradle.publish.internal.remote

import groovy.transform.CompileStatic

/** A Nexus staging repository as the server reports it */
@CompileStatic
class StagingRepository {

    static final String OPEN = 'open'
    static final String CLOSED = 'closed'
    static final String RELEASED = 'released'

    String repositoryId
    String profileId
    /** open, closed or released */
    String type
    /** whether Nexus is still working on the last close, release or drop */
    boolean transitioning
    String description

    @Override
    String toString() {
        "${repositoryId} (${type}${transitioning ? ', transitioning' : ''}${description ? ', ' + description : ''})"
    }
}
