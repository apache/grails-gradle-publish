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
 * The Nexus staging client against a real HTTP server answering like Nexus Repository Manager 2: every endpoint,
 * the exact requests, and the failures.
 */
class NexusStagingClientSpec extends Specification {

    static final String BASIC = 'Basic ' + 'deployer:s3cret'.bytes.encodeBase64()
    static final Duration POLL = Duration.ofMillis(20)
    static final Duration TIMEOUT = Duration.ofSeconds(10)

    /** Request bodies are matched as parsed JSON, so an expectation only matches the exact document */
    @AutoCleanup
    GroovyErsatzServer server = new GroovyErsatzServer({
        decoder('application/json') { byte[] content, context -> new JsonSlurper().parse(content) }
    })

    def setup() {
        server.start()
    }

    @AutoCleanup
    HttpTransport transport = new HttpTransport(new HttpSettings(maxAttempts: 2, retryDelay: Duration.ofMillis(10)))

    NexusStagingClient getClient() {
        new NexusStagingClient(transport, server.httpUrl('/service/local/'), HttpCredentials.basic('deployer', 's3cret'))
    }

    def 'the staging profiles are listed'() {
        given:
        server.expectations {
            GET('/service/local/staging/profiles') {
                called 1
                header 'Authorization', BASIC
                header 'Accept', 'application/json'
                responder {
                    body(JsonOutput.toJson([data: [[id: 'p1', name: 'org.apache.grails'], [id: 'p2', name: 'org.apache']]]), 'application/json')
                }
            }
        }

        when:
        List<StagingProfile> profiles = client.profiles()

        then:
        profiles*.id == ['p1', 'p2']
        profiles*.name == ['org.apache.grails', 'org.apache']
        server.verify()
    }

    def 'the profile whose name is the longest prefix of every group id is chosen'() {
        given:
        server.expectations {
            GET('/service/local/staging/profiles') {
                responder {
                    body(JsonOutput.toJson([data: [[id: 'p1', name: 'org.apache.grails'], [id: 'p2', name: 'org.apache'], [id: 'p3', name: 'org.apache.groovy']]]), 'application/json')
                }
            }
        }

        expect:
        client.findProfile(groupIds).id == expected

        where:
        groupIds                                               | expected
        ['org.apache.grails']                                  | 'p1'
        ['org.apache.grails', 'org.apache.grails.gradle']      | 'p1'
        ['org.apache.grails.gradle', 'org.apache.groovy.core'] | 'p2'
        ['org.apache.grailsx']                                 | 'p2'
    }

    def 'no matching profile fails, listing the profiles the user has'() {
        given:
        server.expectations {
            GET('/service/local/staging/profiles') {
                responder { body(JsonOutput.toJson([data: [[id: 'p1', name: 'org.apache.grails']]]), 'application/json') }
            }
        }

        when:
        client.findProfile(['com.example'])

        then:
        HttpFailureException e = thrown()
        e.message.contains('com.example')
        e.message.contains('org.apache.grails (p1)')
        e.message.contains('NEXUS_PUBLISH_STAGING_PROFILE_ID')
    }

    def 'a staging repository is created with the description, once'() {
        given:
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                called 1
                header 'Authorization', BASIC
                body([data: [description: 'grails:1.0']], 'application/json')
                responder { code(201).body(JsonOutput.toJson([data: [stagedRepositoryId: 'orgapachegrails-1042', description: 'grails:1.0']]), 'application/json') }
            }
        }

        when:
        String repositoryId = client.start('p1', 'grails:1.0')

        then:
        repositoryId == 'orgapachegrails-1042'
        server.verify()
    }

    def 'creating a staging repository is not repeated when Nexus fails, since it could create two'() {
        given:
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                called 1
                responder { code(503).body('Service Unavailable', 'text/plain') }
            }
        }

        when:
        client.start('p1', 'grails:1.0')

        then:
        HttpFailureException e = thrown()
        e.status == 503
        e.message.contains('create a Nexus staging repository')
        server.verify()
    }

    def 'rejected credentials are reported as such'() {
        given:
        server.expectations {
            POST('/service/local/staging/profiles/p1/start') {
                responder { code(401) }
            }
        }

        when:
        client.start('p1', 'grails:1.0')

        then:
        HttpFailureException e = thrown()
        e.status == 401
        e.message.contains('the credentials were rejected')
    }

    def 'files are deployed below deployByRepositoryId'() {
        expect:
        client.deployUrl('orgapachegrails-1042') == server.httpUrl('/service/local/staging/deployByRepositoryId/orgapachegrails-1042/')
    }

    def '#action posts the repository id to bulk/#endpoint'() {
        given:
        server.expectations {
            POST("/service/local/staging/bulk/${endpoint}") {
                called 1
                header 'Authorization', BASIC
                body([data: expectedData], 'application/json')
                responder { code(201) }
            }
        }

        when:
        client."${action}"('orgapachegrails-1042', 'grails:1.0')

        then:
        server.verify()

        where:
        action    | endpoint  | expectedData
        'close'   | 'close'   | [stagedRepositoryIds: ['orgapachegrails-1042'], description: 'grails:1.0']
        'release' | 'promote' | [stagedRepositoryIds: ['orgapachegrails-1042'], description: 'grails:1.0', autoDropAfterRelease: true]
        'drop'    | 'drop'    | [stagedRepositoryIds: ['orgapachegrails-1042'], description: 'grails:1.0']
    }

    def 'a transition Nexus refuses fails with its answer'() {
        given:
        server.expectations {
            POST('/service/local/staging/bulk/promote') {
                responder { code(400).body('{"errors":[{"id":"*","msg":"Unhandled: Repository: orgapachegrails-1042 has invalid state: open"}]}', 'application/json') }
            }
        }

        when:
        client.release('orgapachegrails-1042', 'grails:1.0')

        then:
        HttpFailureException e = thrown()
        e.message.contains('promote the Nexus staging repository orgapachegrails-1042')
        e.message.contains('has invalid state: open')
    }

    def 'a staging repository is read, and one that does not exist is null'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/orgapachegrails-1042') {
                header 'Authorization', BASIC
                responder {
                    body(JsonOutput.toJson([repositoryId: 'orgapachegrails-1042', profileId: 'p1', type: 'closed', transitioning: false, description: 'grails:1.0']), 'application/json')
                }
            }
            GET('/service/local/staging/repository/gone-1') {
                responder { code(404) }
            }
        }

        when:
        StagingRepository repository = client.repository('orgapachegrails-1042')

        then:
        repository.repositoryId == 'orgapachegrails-1042'
        repository.profileId == 'p1'
        repository.type == 'closed'
        !repository.transitioning
        repository.description == 'grails:1.0'

        and:
        client.repository('gone-1') == null
    }

    def 'the staging repositories of a profile are listed'() {
        given:
        server.expectations {
            GET('/service/local/staging/profile_repositories/p1') {
                header 'Authorization', BASIC
                responder {
                    body(JsonOutput.toJson([data: [
                            [repositoryId: 'r-1', profileId: 'p1', type: 'open', transitioning: false, description: 'a'],
                            [repositoryId: 'r-2', profileId: 'p1', type: 'closed', transitioning: true, description: 'b'],
                    ]]), 'application/json')
                }
            }
        }

        when:
        List<StagingRepository> repositories = client.repositories('p1')

        then:
        repositories*.repositoryId == ['r-1', 'r-2']
        repositories*.type == ['open', 'closed']
        repositories*.transitioning == [false, true]
    }

    def 'closing is awaited while Nexus is transitioning'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/r-1') {
                called 3
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'open', transitioning: true]), 'application/json') }
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'open', transitioning: true]), 'application/json') }
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'closed', transitioning: false]), 'application/json') }
            }
        }

        when:
        StagingRepository repository = client.awaitState('r-1', StagingRepository.CLOSED, TIMEOUT, POLL)

        then:
        repository.type == 'closed'
        server.verify()
    }

    def 'a repository that stays open after closing reports the rules that failed'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/r-1') {
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'open', transitioning: false]), 'application/json') }
            }
            GET('/service/local/staging/repository/r-1/activity') {
                responder {
                    body(JsonOutput.toJson([[name: 'close', events: [
                            [name: 'rulePassed', severity: 0, properties: [[name: 'typeId', value: 'checksum-staging']]],
                            [name: 'ruleFailed', severity: 1, properties: [
                                    [name: 'typeId', value: 'signature-staging'],
                                    [name: 'failureMessage', value: "Missing Signature: '/org/example/lib/1.0/lib-1.0.jar.asc' does not exist for 'lib-1.0.jar'."]]],
                            [name: 'repositoryCloseFailed', severity: 1, properties: [[name: 'cause', value: 'com.sonatype.nexus.staging.StagingRulesFailedException']]],
                    ]]]), 'application/json')
                }
            }
        }

        when:
        client.awaitState('r-1', StagingRepository.CLOSED, TIMEOUT, POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains('is `open` instead of `closed`')
        e.message.contains("Missing Signature: '/org/example/lib/1.0/lib-1.0.jar.asc'")
    }

    def 'waiting gives up after the timeout'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/r-1') {
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'open', transitioning: true]), 'application/json') }
            }
        }

        when:
        client.awaitState('r-1', StagingRepository.CLOSED, Duration.ofMillis(150), POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains('Timed out')
        e.message.contains('still `open` and transitioning')
    }

    def 'a released repository that Nexus already dropped counts as released'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/r-1') {
                called 2
                responder { body(JsonOutput.toJson([repositoryId: 'r-1', type: 'closed', transitioning: true]), 'application/json') }
                responder { code(404) }
            }
        }

        expect:
        client.awaitState('r-1', StagingRepository.RELEASED, TIMEOUT, POLL, true) == null
        server.verify()
    }

    def 'a repository that vanishes while closing is an error'() {
        given:
        server.expectations {
            GET('/service/local/staging/repository/r-1') {
                responder { code(404) }
            }
        }

        when:
        client.awaitState('r-1', StagingRepository.CLOSED, TIMEOUT, POLL)

        then:
        HttpFailureException e = thrown()
        e.message.contains('no longer exists')
    }

    def 'a response that is not JSON fails with the response in the message'() {
        given:
        server.expectations {
            GET('/service/local/staging/profiles') {
                responder { body('<html>Bad Gateway page</html>', 'text/html') }
            }
        }

        when:
        client.profiles()

        then:
        HttpFailureException e = thrown()
        e.message.contains('not JSON')
        e.message.contains('Bad Gateway page')
    }
}
