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

import java.nio.file.Path

/** A file to upload: its path below the root of the repository, and where its content comes from */
@CompileStatic
class StagedFile {

    static final List<String> CHECKSUM_EXTENSIONS = ['md5', 'sha1', 'sha256', 'sha512'].asImmutable()
    static final String METADATA_FILE = 'maven-metadata.xml'

    /** Relative to the repository root, with forward slashes, e.g. {@code org/example/lib/1.0/lib-1.0.jar} */
    final String path
    /** The file holding the content, or null if {@link #content} is set */
    final Path file
    /** Generated content, or null if {@link #file} is set */
    final byte[] content

    StagedFile(String path, Path file) {
        this.path = path
        this.file = file
        this.content = null
    }

    StagedFile(String path, byte[] content) {
        this.path = path
        this.file = null
        this.content = content
    }

    String getName() {
        path.substring(path.lastIndexOf('/') + 1)
    }

    /** The directory of the file below the repository root, without a trailing slash */
    String getDirectory() {
        int slash = path.lastIndexOf('/')
        slash < 0 ? '' : path.substring(0, slash)
    }

    /** The checksum algorithm extension if this is a checksum file, e.g. {@code sha1}, else null */
    String getChecksumExtension() {
        String name = getName()
        CHECKSUM_EXTENSIONS.find { String extension -> name.endsWith('.' + extension) }
    }

    /** Whether this is a {@code maven-metadata.xml} or one of its checksums */
    boolean isMetadata() {
        String name = getName()
        name == METADATA_FILE || name.startsWith(METADATA_FILE + '.')
    }

    boolean isSignature() {
        getName().endsWith('.asc')
    }

    @Override
    String toString() {
        path
    }
}
