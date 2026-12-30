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
import java.util.stream.Collectors
import java.util.stream.Stream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Everything staged for upload: the content of one or more local directories in Maven repository layout, as written
 * by Gradle's {@code maven-publish} plugin.
 */
@CompileStatic
class StagedRepository {

    final List<StagedFile> files
    final List<StagedModule> modules

    private StagedRepository(List<StagedFile> files, List<StagedModule> modules) {
        this.files = files.asImmutable()
        this.modules = modules.asImmutable()
    }

    /**
     * Reads the directories. A file staged in more than one directory is an error: two projects publishing the same
     * coordinates would overwrite each other in the remote repository.
     */
    /** A file a project that is not published leaves in its staging directory; never part of what is staged */
    static final String NOT_PUBLISHED_MARKER = '.grails-publish-not-published'

    static StagedRepository scan(Collection<File> directories) {
        Map<String, StagedFile> byPath = new TreeMap<>()
        Set<Path> seen = [] as Set<Path>
        for (File directory : directories) {
            Path root = directory.toPath().toAbsolutePath().normalize()
            if (!Files.isDirectory(root) || !seen.add(root)) {
                continue
            }
            List<Path> found
            try (Stream<Path> stream = Files.walk(root)) {
                found = stream.filter { Path candidate ->
                    Files.isRegularFile(candidate) && candidate.fileName.toString() != NOT_PUBLISHED_MARKER
                }.collect(Collectors.toList())
            }
            for (Path file : found) {
                String path = root.relativize(file).toString().replace(File.separatorChar, '/' as char)
                StagedFile previous = byPath.put(path, new StagedFile(path, file))
                if (previous != null) {
                    throw new IllegalStateException("`${path}` was staged twice, in ${previous.file.parent} and in ${file.parent}. " +
                            'Two projects of this build publish the same coordinates.')
                }
            }
        }
        List<StagedFile> files = new ArrayList<>(byPath.values())
        new StagedRepository(files, findModules(files))
    }

    /** A module is identified by its pom: {@code <group path>/<artifactId>/<version>/<artifactId>-<version...>.pom} */
    private static List<StagedModule> findModules(List<StagedFile> files) {
        Set<StagedModule> modules = new LinkedHashSet<>()
        for (StagedFile file : files) {
            if (!file.name.endsWith('.pom')) {
                continue
            }
            List<String> segments = file.path.split('/').toList()
            if (segments.size() < 4) {
                continue
            }
            String version = segments[-2]
            String artifactId = segments[-3]
            String groupId = segments.subList(0, segments.size() - 3).join('.')
            modules << new StagedModule(groupId: groupId, artifactId: artifactId, version: version)
        }
        new ArrayList<>(modules)
    }

    boolean isEmpty() {
        files.isEmpty()
    }

    Set<String> getGroupIds() {
        modules*.groupId as Set<String>
    }

    /** The version shared by every module, or null if they differ (or nothing is staged) */
    String getCommonVersion() {
        Set<String> versions = modules*.version as Set<String>
        versions.size() == 1 ? versions.first() : null
    }

    boolean isAllSnapshots() {
        modules && modules.every { it.snapshot }
    }

    boolean isAllReleases() {
        modules && modules.every { !it.snapshot }
    }

    /**
     * The files to upload, leaving out the checksum files of the given algorithms.
     *
     * @param skippedChecksums checksum extensions not to upload, e.g. {@code ['sha256', 'sha512']}
     */
    List<StagedFile> filesWithout(Collection<String> skippedChecksums) {
        files.findAll { StagedFile file -> !(file.checksumExtension in skippedChecksums) }
    }

    /**
     * The files of releases that Maven Central and Nexus staging rules require a signature for, but that have none:
     * every file except signatures, checksums and repository metadata.
     */
    List<StagedFile> getUnsignedFiles() {
        Set<String> paths = files*.path as Set<String>
        files.findAll { StagedFile file ->
            !file.signature && !file.metadata && file.checksumExtension == null && !paths.contains(file.path + '.asc')
        }
    }

    /**
     * The sources and javadoc jars that have nothing in them: no file other than what is under {@code META-INF}, which
     * every jar has. Open source is published with its sources and its documentation, so such a jar is a mistake of
     * the build (a disabled documentation task, a source set that is not picked up) and not something to publish.
     */
    List<StagedFile> getEmptySourcesAndJavadocJars() {
        files.findAll { StagedFile file ->
            (file.name.endsWith('-sources.jar') || file.name.endsWith('-javadoc.jar')) && hasNoContent(file.file)
        }
    }

    private static boolean hasNoContent(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return !zip.entries().any { ZipEntry entry -> !entry.directory && !entry.name.startsWith('META-INF/') }
        } catch (ZipException ignored) {
            // not an archive at all: not for this check to judge
            return false
        }
    }
}
