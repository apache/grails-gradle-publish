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
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

/**
 * Uploads everything the projects of the build staged to the repository the build publishes to, several files at a
 * time.
 *
 * A snapshot, or a release to a plain Maven repository, is published once this task is done. A release to Nexus
 * staging or to Maven Central is left closed, or validated, so it can be verified first: it becomes public with
 * {@link ReleasePublications} and is discarded with {@link DropPublications}.
 */
@CompileStatic
@UntrackedTask(because = 'Uploads to a remote repository')
abstract class UploadPublications extends AbstractRemotePublishTask {

    /** The staging directories of the projects that publish, in Maven repository layout */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    abstract ConfigurableFileCollection getStagedDirectories()

    @TaskAction
    void upload() {
        Set<File> directories = stagedDirectories.files
        RemotePublisher publisher = createPublisher()
        try {
            publisher.upload(directories)
        } finally {
            publisher.close()
        }
    }
}
