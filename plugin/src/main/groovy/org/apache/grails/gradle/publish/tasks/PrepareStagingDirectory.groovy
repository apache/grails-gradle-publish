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
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

import javax.inject.Inject

/**
 * Empties the staging directory of a project before its publications are staged, so that the directory only ever
 * holds what the current build staged: an earlier version left behind would otherwise be uploaded again.
 */
@CompileStatic
@UntrackedTask(because = 'Always runs before staging')
abstract class PrepareStagingDirectory extends DefaultTask {

    /** Left behind in the staging directory of a project that is not published (grailsPublish.enabled = false) */
    static final String NOT_PUBLISHED_MARKER = '.grails-publish-not-published'

    @Internal
    abstract DirectoryProperty getStagingDirectory()

    /** Whether the project is published; one that is not says so, so that an upload of nothing else is no error */
    @Internal
    abstract Property<Boolean> getPublished()

    @Inject
    protected abstract FileSystemOperations getFileSystemOperations()

    @TaskAction
    void prepare() {
        fileSystemOperations.delete { it.delete(stagingDirectory) }
        if (!published.getOrElse(true)) {
            File directory = stagingDirectory.get().asFile
            directory.mkdirs()
            new File(directory, NOT_PUBLISHED_MARKER).text = ''
        }
    }
}
