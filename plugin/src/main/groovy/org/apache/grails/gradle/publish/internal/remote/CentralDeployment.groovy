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

/** A deployment on the Maven Central Publisher Portal as the server reports it */
@CompileStatic
class CentralDeployment {

    static final String PENDING = 'PENDING'
    static final String VALIDATING = 'VALIDATING'
    static final String VALIDATED = 'VALIDATED'
    static final String PUBLISHING = 'PUBLISHING'
    static final String PUBLISHED = 'PUBLISHED'
    static final String FAILED = 'FAILED'

    String deploymentId
    String deploymentName
    String deploymentState
    List<String> purls = []
    /** The validation failures of a FAILED deployment, one line each */
    List<String> errors = []

    @Override
    String toString() {
        "${deploymentId} (${deploymentState}${deploymentName ? ', ' + deploymentName : ''})"
    }
}
