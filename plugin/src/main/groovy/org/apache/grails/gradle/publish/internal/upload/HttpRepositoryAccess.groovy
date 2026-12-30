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
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpResult
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import org.apache.grails.gradle.publish.internal.remote.RemoteUris

/** A Maven repository reached over HTTP: files are uploaded with PUT, as Maven and Gradle do */
@CompileStatic
class HttpRepositoryAccess implements RepositoryAccess {

    private final HttpTransport transport
    private final String baseUrl
    private final HttpCredentials credentials

    HttpRepositoryAccess(HttpTransport transport, String baseUrl, HttpCredentials credentials) {
        this.transport = transport
        this.baseUrl = RemoteUris.directory(baseUrl)
        this.credentials = credentials
    }

    @Override
    byte[] read(String path) {
        HttpResult result = transport.get(RemoteUris.resolve(baseUrl, path), credentials)
        if (result.status == 404) {
            return null
        }
        result.requireStatus("read ${path}", 200)
        result.body
    }

    @Override
    void write(StagedFile file) {
        URI uri = RemoteUris.resolve(baseUrl, file.path)
        HttpResult result = file.file != null ?
                transport.putFile(uri, credentials, file.file) :
                transport.putBytes(uri, credentials, file.content)
        if (result.status in [400, 409] && alreadyUploaded(file, result)) {
            return
        }
        result.requireStatus("upload ${file.path}", 200, 201, 202, 204)
    }

    /**
     * A repository that does not allow replacing a file (a Nexus staging repository, GitHub Packages, a release
     * repository with redeploy disabled) refuses an upload of a path it already has. That is what a repeated request
     * meets when the first attempt did arrive but its response was lost, and what continuing an upload that failed
     * half way meets. So the refusal is checked against what the repository holds: the same content is the file
     * already uploaded, and other content is an error that says so.
     */
    private boolean alreadyUploaded(StagedFile file, HttpResult refusal) {
        byte[] existing
        try {
            existing = read(file.path)
        } catch (HttpFailureException ignored) {
            return false
        }
        if (existing == null) {
            return false
        }
        String local = file.file != null ? Checksums.of(file.file, 'sha1') : Checksums.of(file.content, 'sha1')
        if (Checksums.of(existing, 'sha1') == local) {
            return true
        }
        throw new HttpFailureException("${file.path} is already in ${baseUrl} with other content, and the repository does not allow replacing it " +
                "(HTTP ${refusal.status}). Drop what was uploaded and upload again, or publish a new version.", refusal.status)
    }

    @Override
    String describe() {
        baseUrl
    }
}
