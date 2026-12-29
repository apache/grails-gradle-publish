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
import org.apache.maven.artifact.repository.metadata.Metadata
import org.apache.maven.artifact.repository.metadata.Versioning
import org.apache.maven.artifact.repository.metadata.io.xpp3.MetadataXpp3Reader
import org.apache.maven.artifact.repository.metadata.io.xpp3.MetadataXpp3Writer
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory

/**
 * Publishing a version must not lose the versions already in the repository: the {@code maven-metadata.xml} of an
 * artifact lists every version. The staged file only knows the version of this build, so it is merged with the one
 * in the repository before it is uploaded, the way Maven does when it deploys, using Maven's own model.
 *
 * The metadata of a snapshot version (the timestamped files of the latest build) is uploaded as staged: it describes
 * exactly the files of this build.
 */
@CompileStatic
class MavenMetadataMerger {

    private static final Logger LOG = Logging.getLogger(MavenMetadataMerger)

    /**
     * Replaces the staged artifact level metadata files, and their checksums, with merged ones.
     *
     * @return the files to upload: the given ones, with the merged metadata in place of the staged
     */
    static List<StagedFile> merge(List<StagedFile> files, RepositoryAccess repository, int parallelism = 1) {
        List<StagedFile> result = []
        Map<String, byte[]> merged = new ConcurrentHashMap<>()
        // one request per module: read several at a time, like the uploads
        ExecutorService executor = Executors.newFixedThreadPool(Math.max(1, parallelism), { Runnable runnable ->
            Thread thread = new Thread(runnable, 'grails-publish-metadata')
            thread.daemon = true
            thread
        } as ThreadFactory)
        try {
            List<Future<?>> pending = files.findAll { it.name == StagedFile.METADATA_FILE }.collect { StagedFile file ->
                executor.submit({
                    Metadata staged = read(file.file != null ? file.file.bytes : file.content, file.path)
                    if (staged.version) {
                        // the metadata of a snapshot version
                        return
                    }
                    byte[] existing = repository.read(file.path)
                    if (existing == null) {
                        return
                    }
                    Metadata remote
                    try {
                        remote = read(existing, file.path)
                    } catch (Exception e) {
                        LOG.warn('The {} in {} cannot be read and is replaced: {}', file.path, repository.describe(), e.message)
                        return
                    }
                    merged[file.path] = write(mergeVersions(staged, remote))
                } as Runnable)
            }
            for (Future<?> future : pending) {
                try {
                    future.get()
                } catch (ExecutionException e) {
                    throw e.cause
                }
            }
        } finally {
            executor.shutdownNow()
        }
        for (StagedFile file : files) {
            String metadataPath = file.checksumExtension ? file.path.substring(0, file.path.length() - file.checksumExtension.length() - 1) : file.path
            byte[] content = merged[metadataPath]
            if (content == null) {
                result << file
            } else if (file.checksumExtension) {
                result << new StagedFile(file.path, Checksums.of(content, file.checksumExtension).getBytes('UTF-8'))
            } else {
                result << new StagedFile(file.path, content)
            }
        }
        result
    }

    /**
     * The staged metadata with the versions of the existing one in front of its own: what Maven's deployer does
     * (maven-resolver-provider, VersionsMetadata.merge).
     */
    static Metadata mergeVersions(Metadata staged, Metadata existing) {
        Versioning versioning = staged.versioning
        if (versioning == null) {
            versioning = new Versioning()
            staged.versioning = versioning
        }
        Versioning recessive = existing.versioning
        if (recessive != null) {
            if (versioning.latest == null) {
                versioning.latest = recessive.latest
            }
            if (versioning.release == null) {
                versioning.release = recessive.release
            }
            Set<String> versions = new LinkedHashSet<>(recessive.versions)
            versions.addAll(versioning.versions)
            versioning.versions = new ArrayList<>(versions)
            if (!versioning.lastUpdated) {
                versioning.lastUpdated = recessive.lastUpdated
            }
        }
        staged
    }

    static Metadata read(byte[] content, String name) {
        try {
            // a byte order mark or blank lines in front of the XML declaration are tolerated
            int start = 0
            while (start < content.length && content[start] != (byte) 0x3C) {
                start++
            }
            return new MetadataXpp3Reader().read(new ByteArrayInputStream(content, start, content.length - start), false)
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read the Maven metadata ${name}: ${e.message}", e)
        }
    }

    static byte[] write(Metadata metadata) {
        ByteArrayOutputStream stream = new ByteArrayOutputStream()
        new MetadataXpp3Writer().write(stream, metadata)
        stream.toByteArray()
    }
}
