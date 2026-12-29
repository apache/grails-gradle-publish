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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The zip bundle the Maven Central Publisher Portal takes as a deployment: the files in Maven repository layout.
 * Repository metadata ({@code maven-metadata.xml}) is left out, as every established publisher to the Portal does
 * (Sonatype's own Maven plugin, JReleaser, vanniktech, nmcp): Maven Central maintains its own, and a bundle holding
 * it is not recognized. Checksums of signatures are left out as well; Maven Central requires none.
 */
@CompileStatic
class CentralBundle {

    /** A fixed entry time, so the same files always give the same bundle */
    private static final long ENTRY_TIME = 315532800000L // 1980-01-01, the earliest a zip can store

    /** A checksum of a signature, e.g. {@code lib-1.0.jar.asc.sha1}: Maven Central needs none, and other publishers send none */
    private static boolean signatureChecksum(StagedFile file) {
        String extension = file.checksumExtension
        extension != null && file.name.endsWith(".asc.${extension}")
    }

    /** @return the files that were written to the bundle */
    static List<StagedFile> write(List<StagedFile> files, Path bundle) {
        List<StagedFile> included = files.findAll { !it.metadata && !signatureChecksum(it) }.sort(false) { it.path }
        Files.createDirectories(bundle.parent)
        bundle.withOutputStream { OutputStream output ->
            ZipOutputStream zip = new ZipOutputStream(output)
            for (StagedFile file : included) {
                ZipEntry entry = new ZipEntry(file.path)
                entry.time = ENTRY_TIME
                zip.putNextEntry(entry)
                if (file.file != null) {
                    Files.copy(file.file, zip)
                } else {
                    zip.write(file.content)
                }
                zip.closeEntry()
            }
            zip.finish()
        }
        included
    }
}
