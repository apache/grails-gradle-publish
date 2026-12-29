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
package org.apache.grails.gradle.publish.internal.remote

import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets

/** Builds request URIs below a base URI without the surprises of {@link URI#resolve} (which drops the last segment) */
@CompileStatic
class RemoteUris {

    /** The base with exactly one trailing slash */
    static String directory(String base) {
        String trimmed = base.trim()
        trimmed.endsWith('/') ? trimmed : trimmed + '/'
    }

    /** Appends a relative path (segments separated by slashes) to the base, encoding each segment */
    static URI resolve(String base, String relativePath) {
        String path = relativePath.split('/').findAll { it }.collect { encodeSegment(it as String) }.join('/')
        URI.create(directory(base) + path)
    }

    static String encodeSegment(String segment) {
        URLEncoder.encode(segment, StandardCharsets.UTF_8).replace('+', '%20')
    }

    static String query(Map<String, String> parameters) {
        parameters.findAll { it.value != null }
                .collect { "${encodeSegment(it.key)}=${encodeSegment(it.value)}" }
                .join('&')
    }
}
