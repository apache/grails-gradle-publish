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
package org.apache.grails.gradle.publish.internal.http

import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets

/** The outcome of a request that reached the server: any status, with the complete response body */
@CompileStatic
class HttpResult {

    final String method
    final URI uri
    final int status
    final byte[] body
    final Map<String, List<String>> headers

    HttpResult(String method, URI uri, int status, byte[] body, Map<String, List<String>> headers) {
        this.method = method
        this.uri = uri
        this.status = status
        this.body = body ?: new byte[0]
        this.headers = headers ?: [:] as Map<String, List<String>>
    }

    boolean isSuccessful() {
        status >= 200 && status < 300
    }

    String getText() {
        new String(body, StandardCharsets.UTF_8)
    }

    /** A short description of the response for error messages, with the body cut off after a few lines worth of text */
    String describe() {
        String text = getText().trim()
        if (text.length() > 2000) {
            text = text.substring(0, 2000) + '...'
        }
        "${method} ${uri} returned HTTP ${status}" + (text ? ": ${text}" : '')
    }

    /** Fails unless the status is one of the expected ones */
    HttpResult requireStatus(String action, int... expected) {
        for (int candidate : expected) {
            if (candidate == status) {
                return this
            }
        }
        throw new HttpFailureException("Could not ${action}: ${describe()}${hint()}", status)
    }

    private String hint() {
        switch (status) {
            case 401:
                return ' (the credentials were rejected: check the username and password or token)'
            case 403:
                return ' (the credentials are valid but not allowed to do this)'
            default:
                return ''
        }
    }
}
