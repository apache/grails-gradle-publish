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

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** A Maven repository in a local directory (a {@code file:} URL) */
@CompileStatic
class FileRepositoryAccess implements RepositoryAccess {

    private final Path root

    FileRepositoryAccess(Path root) {
        this.root = root.toAbsolutePath().normalize()
    }

    @Override
    byte[] read(String path) {
        Path file = resolve(path)
        Files.isRegularFile(file) ? Files.readAllBytes(file) : null
    }

    @Override
    void write(StagedFile file) {
        Path target = resolve(file.path)
        Files.createDirectories(target.parent)
        if (file.file != null) {
            Files.copy(file.file, target, StandardCopyOption.REPLACE_EXISTING)
        } else {
            Files.write(target, file.content)
        }
    }

    private Path resolve(String path) {
        Path resolved = root.resolve(path).normalize()
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("`${path}` is outside of the repository ${root}")
        }
        resolved
    }

    @Override
    String describe() {
        root.toUri().toString()
    }
}
