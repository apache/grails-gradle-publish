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
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Uploads files to a repository, several at a time.
 *
 * The files of the artifacts go first, then their checksums, and the repository metadata last, so a repository never
 * has a checksum without its file, nor advertises a version whose files are not there yet. The first file that cannot be uploaded (after the transport's retries) stops the
 * upload: files not yet started are skipped, and the failure names every file that failed.
 */
@CompileStatic
class ParallelUploader {

    private static final Logger LOG = Logging.getLogger(ParallelUploader)

    private final RepositoryAccess repository
    private final int parallelism
    private final UploadManifest manifest

    /**
     * @param parallelism how many files are uploaded at the same time; at least 1
     * @param manifest records what was uploaded so a later attempt can continue, or null to always upload everything
     */
    ParallelUploader(RepositoryAccess repository, int parallelism, UploadManifest manifest = null) {
        this.repository = repository
        this.parallelism = Math.max(1, parallelism)
        this.manifest = manifest
    }

    /**
     * @return the number of files uploaded by this call (files already recorded in the manifest are not counted)
     * @throws UploadFailedException if any file could not be uploaded
     */
    int upload(List<StagedFile> files) {
        // A file goes before its checksums: a repository manager checks a checksum against the file it has, and
        // Artifactory rejects one that arrives first. The repository metadata goes last.
        List<List<StagedFile>> phases = [
                files.findAll { !it.metadata && it.checksumExtension == null },
                files.findAll { !it.metadata && it.checksumExtension != null },
                files.findAll { it.metadata && it.checksumExtension == null },
                files.findAll { it.metadata && it.checksumExtension != null },
        ]
        AtomicInteger done = new AtomicInteger()
        int total = files.size()
        LOG.lifecycle('Uploading {} files to {} ({} at a time)', total, repository.describe(), parallelism)
        ExecutorService executor = Executors.newFixedThreadPool(parallelism, threadFactory())
        try {
            int uploaded = 0
            for (List<StagedFile> phase : phases) {
                uploaded += uploadAll(executor, phase, done, total)
            }
            LOG.lifecycle('Uploaded {} files to {}', uploaded, repository.describe())
            return uploaded
        } finally {
            executor.shutdownNow()
        }
    }

    private int uploadAll(ExecutorService executor, List<StagedFile> files, AtomicInteger done, int total) {
        AtomicBoolean stopped = new AtomicBoolean()
        AtomicInteger uploaded = new AtomicInteger()
        AtomicLong lastReport = new AtomicLong(System.nanoTime())
        Map<String, Throwable> failures = new ConcurrentHashMap<>()
        List<Future<?>> futures = files.collect { StagedFile file ->
            executor.submit({
                if (stopped.get()) {
                    return
                }
                try {
                    if (manifest != null && manifest.isUploaded(file)) {
                        LOG.info('Already uploaded: {}', file.path)
                    } else {
                        repository.write(file)
                        manifest?.record(file)
                        uploaded.incrementAndGet()
                        LOG.info('Uploaded {}', file.path)
                    }
                    report(done.incrementAndGet(), total, lastReport)
                } catch (Throwable e) {
                    stopped.set(true)
                    failures.put(file.path, e)
                }
            } as Runnable)
        }
        for (Future<?> future : futures) {
            future.get()
        }
        if (failures) {
            Map<String, String> reasons = new TreeMap<String, String>()
            failures.each { String path, Throwable failure -> reasons[path] = failure.message ?: failure.toString() }
            int shown = Math.min(reasons.size(), 10)
            String list = reasons.take(shown).collect { "  - ${it.key}: ${it.value}" }.join('\n')
            throw new UploadFailedException("Uploading to ${repository.describe()} failed for ${reasons.size()} file${reasons.size() == 1 ? '' : 's'}" +
                    "; the upload was stopped after ${done.get()} of ${total} files:\n${list}" +
                    (reasons.size() > shown ? "\n  ... and ${reasons.size() - shown} more" : ''),
                    reasons, failures.values().first())
        }
        uploaded.get()
    }

    /** Reports progress every ten seconds, so a long upload is visibly alive without flooding the log */
    private static void report(int done, int total, AtomicLong lastReport) {
        long now = System.nanoTime()
        long last = lastReport.get()
        if (now - last > 10_000_000_000L && lastReport.compareAndSet(last, now)) {
            LOG.lifecycle('Uploaded {} of {} files', done, total)
        }
    }

    private static ThreadFactory threadFactory() {
        AtomicInteger counter = new AtomicInteger()
        return { Runnable runnable ->
            Thread thread = new Thread(runnable, "grails-publish-upload-${counter.incrementAndGet()}")
            thread.daemon = true
            thread
        } as ThreadFactory
    }
}
