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

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import io.github.cjstehno.ersatz.GroovyErsatzServer
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpFailureException
import org.apache.grails.gradle.publish.internal.http.HttpSettings
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration

/**
 * The Nexus Repository 3 staging client against a real HTTP server answering like Nexus 3: tags, tagging uploaded
 * components, moving and deleting by tag, the exact requests, and the failures.
 */
class Nexus3ClientSpec extends Specification {

    static final String BASIC = 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
    static final Duration POLL = Duration.ofMillis(20)
    static final Duration TIMEOUT = Duration.ofSeconds(10)

    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('application/json') { byte[] content, context -> content.length ? new JsonSlurper().parse(content) : [:] }
    })

    @AutoCleanup
    HttpTransport transport = new HttpTransport(new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10)))

    def setup() {
        server.start()
    }

    Nexus3Client getClient() {
        new Nexus3Client(transport, server.httpUrl, HttpCredentials.basic('deployer', 's3cret'))
    }

    def 'the files of a hosted repository are uploaded below /repository/<name>/'() {
        expect:
        client.repositoryUrl('maven-staging') == server.httpUrl('/repository/maven-staging/')
    }

    def 'a tag is looked up: #status means #expected'() {
        given:
        server.expectations {
            GET('/service/rest/v1/tags/release-1.0') {
                called 1
                header 'Authorization', BASIC
                responder { code(status).body(JsonOutput.toJson([name: 'release-1.0', attributes: [:]]), 'application/json') }
            }
        }

        expect:
        client.tagExists('release-1.0') == expected
        server.verify()

        where:
        status | expected
        200    | true
        404    | false
    }

    def 'a tag is created with its attributes, once'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags') {
                called 1
                header 'Authorization', BASIC
                body([name: 'release-1.0', attributes: [description: 'example:1.0']], 'application/json')
                responder { code(200).body(JsonOutput.toJson([name: 'release-1.0', attributes: [description: 'example:1.0']]), 'application/json') }
            }
        }

        when:
        client.createTag('release-1.0', [description: 'example:1.0'])

        then:
        server.verify()
    }

    def 'a tag Nexus refuses fails with its answer'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags') {
                responder { code(status).body(message, 'text/plain') }
            }
        }

        when:
        client.createTag('release-1.0', [:])

        then:
        HttpFailureException e = thrown()
        e.status == status
        e.message.contains('create the Nexus tag release-1.0')
        e.message.contains(expected)

        where:
        status | message                                  | expected
        400    | 'Bad request. Check tag name and attributes' | 'Check tag name and attributes'
        401    | ''                                       | 'the credentials were rejected'
        403    | ''                                       | 'not allowed to do this'
        404    | 'Not Found'                              | 'HTTP 404'
    }

    def 'a tag is deleted, and one that is already gone is fine'() {
        given:
        server.expectations {
            DELETE('/service/rest/v1/tags/release-1.0') {
                called 2
                header 'Authorization', BASIC
                responder { code(204) }
                responder { code(404) }
            }
        }

        when:
        client.deleteTag('release-1.0')
        client.deleteTag('release-1.0')

        then:
        server.verify()
    }

    def 'the version of a module in a repository is tagged by its Maven coordinates'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags/associate/release-1.0') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'format', 'maven2'
                query 'maven.groupId', 'org.example'
                query 'maven.artifactId', 'core'
                query 'maven.baseVersion', '1.0.0'
                query 'wait', 'true'
                responder {
                    body(JsonOutput.toJson([status: 200, message: 'Association successful',
                                            data  : ['components associated': [[name: 'core', group: 'org.example', version: '1.0.0']]]]), 'application/json')
                }
            }
        }

        expect:
        client.associate('release-1.0', 'maven-staging', 'org.example', 'core', '1.0.0', TIMEOUT, POLL) == 1
        server.verify()
    }

    def 'tagging waits for Nexus to index what was just uploaded'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags/associate/release-1.0') {
                called 3
                responder { code(404).body(JsonOutput.toJson([status: 404, message: 'No components found']), 'application/json') }
                responder { body(JsonOutput.toJson([status: 200, message: 'Association successful', data: ['components associated': []]]), 'application/json') }
                responder {
                    body(JsonOutput.toJson([status: 200, message: 'Association successful',
                                            data  : ['components associated': [[name: 'core', group: 'org.example', version: '1.0.0']]]]), 'application/json')
                }
            }
        }

        expect:
        client.associate('release-1.0', 'maven-staging', 'org.example', 'core', '1.0.0', TIMEOUT, POLL) == 1
        server.verify()
    }

    def 'tagging gives up when Nexus never finds the module'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags/associate/release-1.0') {
                responder { code(404).body('{"status":404,"message":"No components found"}', 'application/json') }
            }
        }

        when:
        client.associate('release-1.0', 'maven-staging', 'org.example', 'core', '1.0.0', Duration.ofMillis(150), POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains('did not find org.example:core:1.0.0 in the repository maven-staging')
        e.message.contains('No components found')
    }

    def 'tagging that Nexus refuses fails at once'() {
        given:
        server.expectations {
            POST('/service/rest/v1/tags/associate/release-1.0') {
                called 1
                responder { code(403) }
            }
        }

        when:
        client.associate('release-1.0', 'maven-staging', 'org.example', 'core', '1.0.0', TIMEOUT, POLL)

        then:
        HttpFailureException e = thrown()
        e.status == 403
        server.verify()
    }

    def 'tagged components are moved from the staging repository to the destination, once'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/move/maven-releases') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'release-1.0'
                responder {
                    body(JsonOutput.toJson([status: 200, message: 'Move Successful',
                                            data  : [destination       : 'maven-releases',
                                                     'components moved': [[name: 'core', group: 'org.example', version: '1.0.0'],
                                                                          [name: 'web', group: 'org.example', version: '1.0.0']]]]), 'application/json')
                }
            }
        }

        expect:
        client.move('release-1.0', 'maven-staging', 'maven-releases') == 2
        server.verify()
    }

    def 'a move that finds nothing says the release may be released or dropped already'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/move/maven-releases') {
                called 1
                responder { code(404).body('{"status":404,"message":"No components found"}', 'application/json') }
            }
        }

        when:
        client.move('release-1.0', 'maven-staging', 'maven-releases')

        then:
        HttpFailureException e = thrown()
        e.status == 404
        e.message.contains('found nothing tagged release-1.0 in the repository maven-staging')
        e.message.contains('released or dropped already')
        server.verify()
    }

    def 'a move Nexus refuses fails with its answer, and is not repeated'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/move/maven-releases') {
                called 1
                responder { code(status).body('{"status":' + status + ',"message":"' + message + '"}', 'application/json') }
            }
        }

        when:
        client.move('release-1.0', 'maven-staging', 'maven-releases')

        then:
        HttpFailureException e = thrown()
        e.status == status
        e.message.contains(message)
        server.verify()

        where:
        status | message
        400    | 'Invalid client request'
        503    | 'Service Unavailable'
    }

    def 'tagged components are deleted from the given repository only'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/delete') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'release-1.0'
                responder {
                    body(JsonOutput.toJson([status: 200, message: 'Delete Successful',
                                            data  : ['components deleted': [[repository: 'maven-staging', group: 'org.example', name: 'core', version: '1.0.0']]]]), 'application/json')
                }
            }
        }

        expect:
        client.delete('release-1.0', 'maven-staging') == 1
        server.verify()
    }

    def 'deleting when nothing carries the tag deletes nothing'() {
        given:
        server.expectations {
            POST('/service/rest/v1/staging/delete') {
                responder { code(404).body('{"status":404,"message":"No components found"}', 'application/json') }
            }
        }

        expect:
        client.delete('release-1.0', 'maven-staging') == 0
    }

    def 'the components of a repository carrying a tag are counted across pages'() {
        given:
        server.expectations {
            GET('/service/rest/v1/search') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'release-1.0'
                query 'continuationToken', 'page2'
                responder { body(JsonOutput.toJson([items: [[name: 'web']], continuationToken: null]), 'application/json') }
            }
            GET('/service/rest/v1/search') {
                called 1
                header 'Authorization', BASIC
                query 'repository', 'maven-staging'
                query 'tag', 'release-1.0'
                responder { body(JsonOutput.toJson([items: [[name: 'core'], [name: 'extras']], continuationToken: 'page2']), 'application/json') }
            }
        }

        expect:
        client.count('release-1.0', 'maven-staging') == 3
        server.verify()
    }
}
