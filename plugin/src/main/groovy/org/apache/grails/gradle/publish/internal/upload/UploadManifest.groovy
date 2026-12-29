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

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Records the files already uploaded into a staging repository, so an upload that failed half way can continue
 * instead of starting over. A file counts as uploaded only while its content is unchanged.
 */
@CompileStatic
class UploadManifest {

    private final Path file
    private final Map<String, String> uploaded = [:]

    UploadManifest(Path file) {
        this.file = file
        if (Files.isRegularFile(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int separator = line.indexOf(' ')
                if (separator > 0) {
                    uploaded[line.substring(separator + 1)] = line.substring(0, separator)
                }
            }
        }
    }

    /** Hashing a file takes time and is done outside of the lock, once per file */
    private final Map<String, String> checksums = new java.util.concurrent.ConcurrentHashMap<>()

    boolean isUploaded(StagedFile staged) {
        String recorded
        synchronized (this) {
            recorded = uploaded[staged.path]
        }
        recorded != null && recorded == checksumOf(staged)
    }

    void record(StagedFile staged) {
        String checksum = checksumOf(staged)
        synchronized (this) {
            uploaded[staged.path] = checksum
            Files.createDirectories(file.parent)
            Files.write(file, "${checksum} ${staged.path}\n".getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
    }

    private String checksumOf(StagedFile staged) {
        checksums.computeIfAbsent(staged.path) { String path -> checksum(staged) }
    }

    synchronized int size() {
        uploaded.size()
    }

    private static String checksum(StagedFile staged) {
        staged.file != null ? Checksums.of(staged.file, 'sha1') : Checksums.of(staged.content, 'sha1')
    }
}
