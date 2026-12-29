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

/**
 * The value of the {@code Authorization} header sent with every request to a remote repository. Credentials are
 * always sent preemptively: none of the supported repositories is usable anonymously for publishing.
 */
@CompileStatic
class HttpCredentials {

    final String authorization

    private HttpCredentials(String authorization) {
        this.authorization = authorization
    }

    /** HTTP basic authentication, as used by Nexus, Artifactory and plain Maven repositories */
    static HttpCredentials basic(String username, String password) {
        new HttpCredentials('Basic ' + encode(username, password))
    }

    /**
     * The token authentication of the Maven Central Publisher Portal: the user token's name and password, joined by
     * a colon and base64 encoded, sent as a bearer token.
     */
    static HttpCredentials centralToken(String tokenUsername, String tokenPassword) {
        new HttpCredentials('Bearer ' + encode(tokenUsername, tokenPassword))
    }

    private static String encode(String username, String password) {
        Base64.encoder.encodeToString("${username ?: ''}:${password ?: ''}".getBytes(StandardCharsets.UTF_8))
    }

    @Override
    String toString() {
        // never print the credentials
        authorization.startsWith('Bearer ') ? 'Bearer ***' : 'Basic ***'
    }
}
