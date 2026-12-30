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
import org.apache.grails.gradle.publish.internal.RemotePublisher
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

/**
 * Discards an uploaded release that has not been released: drops the Nexus staging repository, or the Maven Central
 * deployment. A release that was released cannot be dropped.
 *
 * The release is the one the last {@link UploadPublications} of this build uploaded, unless another is named with
 * GRAILS_PUBLISH_DEPLOYMENT_ID (or the property grailsPublishDeploymentId).
 */
@CompileStatic
@UntrackedTask(because = 'Changes a remote repository')
abstract class DropPublications extends AbstractRemotePublishTask {

    @TaskAction
    void run() {
        RemotePublisher publisher = createPublisher()
        try {
            publisher.drop()
        } finally {
            publisher.close()
        }
    }
}
