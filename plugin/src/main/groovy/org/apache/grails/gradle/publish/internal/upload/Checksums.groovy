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
import java.security.MessageDigest

/** The checksums Maven repositories store next to every file, as lowercase hex */
@CompileStatic
class Checksums {

    private static final Map<String, String> ALGORITHMS = [md5: 'MD5', sha1: 'SHA-1', sha256: 'SHA-256', sha512: 'SHA-512'].asImmutable()

    /** @param extension the checksum file extension: md5, sha1, sha256 or sha512 */
    static String of(byte[] content, String extension) {
        hex(digest(extension).digest(content))
    }

    static String of(Path file, String extension) {
        MessageDigest digest = digest(extension)
        file.withInputStream { InputStream stream ->
            byte[] buffer = new byte[65536]
            int read
            while ((read = stream.read(buffer)) >= 0) {
                digest.update(buffer, 0, read)
            }
        }
        hex(digest.digest())
    }

    private static MessageDigest digest(String extension) {
        String algorithm = ALGORITHMS[extension]
        if (algorithm == null) {
            throw new IllegalArgumentException("Unknown checksum type `${extension}`")
        }
        MessageDigest.getInstance(algorithm)
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2)
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16))
        }
        builder.toString()
    }
}
