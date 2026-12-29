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

import java.time.Duration

/**
 * How requests are sent: timeouts and the retry policy. The defaults suit publishing a release from CI; every value
 * can be overridden by a build.
 */
@CompileStatic
class HttpSettings implements Serializable {

    private static final long serialVersionUID = 1L

    /** Time allowed to establish a connection */
    Duration connectTimeout = Duration.ofSeconds(30)

    /** Time allowed for a single request, upload included, before it counts as failed */
    Duration requestTimeout = Duration.ofMinutes(10)

    /** How often a request is sent in total before giving up; 1 disables retries */
    int maxAttempts = 4

    /** The pause before the first retry; it doubles with every further retry, up to {@link #maxRetryDelay} */
    Duration retryDelay = Duration.ofSeconds(2)

    Duration maxRetryDelay = Duration.ofSeconds(30)

    String userAgent = 'grails-publish-gradle-plugin'
}
