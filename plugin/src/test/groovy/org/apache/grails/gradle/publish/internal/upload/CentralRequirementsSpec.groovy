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

import org.apache.grails.gradle.publish.internal.StagedFixture
import spock.lang.Specification

/**
 * The requirements of Maven Central (https://central.sonatype.org/publish/requirements/), checked on staged files.
 */
class CentralRequirementsSpec extends Specification {

    StagedFixture fixture = new StagedFixture()

    def cleanup() {
        fixture.delete()
    }

    static String pom(Map options = [:]) {
        Closure<String> unless = { String element, String xml -> element in (options.without ?: []) ? '' : xml }
        """\
        <?xml version="1.0" encoding="UTF-8"?>
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>org.example</groupId>
          <artifactId>${options.artifactId ?: 'core'}</artifactId>
          <version>${options.version ?: '1.0.0'}</version>
          ${options.packaging ? "<packaging>${options.packaging}</packaging>" : ''}
          ${unless('name', '<name>Core</name>')}
          ${unless('description', '<description>The core module</description>')}
          ${unless('url', '<url>https://example.org/core</url>')}
          ${unless('licenses', "<licenses><license><name>Apache-2.0</name>${unless('license url', '<url>https://www.apache.org/licenses/LICENSE-2.0.txt</url>')}</license></licenses>")}
          ${unless('developers', "<developers><developer><id>jdoe</id>${unless('developer name', '<name>Jane Doe</name>')}</developer></developers>")}
          ${unless('scm', "<scm><connection>scm:git:https://example.org/core.git</connection>${unless('developerConnection', '<developerConnection>scm:git:https://example.org/core.git</developerConnection>')}<url>https://example.org/core</url></scm>")}
        </project>
        """.readLines()*.trim().findAll { it }.join('\n')
    }

    private List<String> check(String pomXml, String artifactId = 'core', String version = '1.0.0') {
        fixture.file("org/example/${artifactId}/${version}/${artifactId}-${version}.pom", pomXml)
        CentralRequirements.check(StagedRepository.scan([fixture.toFile()]))
    }

    def 'a module with a complete pom, sources and javadoc meets the requirements'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')

        expect:
        check(pom()) == []
    }

    def 'a pom without #element is reported'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')

        expect:
        check(pom(without: [element])) == ["org.example:core:1.0.0: the pom has no ${message}" as String]

        where:
        element               | message
        'name'                | '<name>'
        'description'         | '<description>'
        'url'                 | '<url>'
        'licenses'            | '<licenses> with a <name> and a <url> for each license'
        'license url'         | '<licenses> with a <name> and a <url> for each license'
        'developers'          | '<developers> with a <name> for each developer'
        'developer name'      | '<developers> with a <name> for each developer'
        'scm'                 | '<scm> with <connection>, <developerConnection> and <url>'
        'developerConnection' | '<scm> with <connection>, <developerConnection> and <url>'
    }

    def 'every problem of every module is reported at once'() {
        given:
        fixture.release('org.example', 'core', '1.0.0').release('org.example', 'web', '1.0.0')
        fixture.file('org/example/web/1.0.0/web-1.0.0.pom', pom(artifactId: 'web', without: ['name', 'scm']))

        expect:
        check(pom(without: ['url'])) == [
                'org.example:core:1.0.0: the pom has no <url>',
                'org.example:web:1.0.0: the pom has no <name>',
                'org.example:web:1.0.0: the pom has no <scm> with <connection>, <developerConnection> and <url>',
        ]
    }

    def 'a jar without its #classifier jar is reported'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')
        new File(fixture.toFile(), "org/example/core/1.0.0/core-1.0.0-${classifier}.jar").delete()

        expect:
        check(pom()) == ["org.example:core:1.0.0: core-1.0.0-${classifier}.jar is missing; Maven Central requires it next to the jar" as String]

        where:
        classifier << ['sources', 'javadoc']
    }

    def 'a pom-only module, such as a BOM or a Gradle plugin marker, needs no jars'() {
        expect:
        check(pom(artifactId: 'bom', packaging: 'pom'), 'bom') == []
    }

    def 'a snapshot version is not a release'() {
        given:
        fixture.file('org/example/core/1.0.0-SNAPSHOT/core-1.0.0-SNAPSHOT.jar', 'jar')
                .file('org/example/core/1.0.0-SNAPSHOT/core-1.0.0-SNAPSHOT-sources.jar', 'sources')
                .file('org/example/core/1.0.0-SNAPSHOT/core-1.0.0-SNAPSHOT-javadoc.jar', 'javadoc')

        expect:
        check(pom(version: '1.0.0-SNAPSHOT'), 'core', '1.0.0-SNAPSHOT') == ['org.example:core:1.0.0-SNAPSHOT: Maven Central does not accept SNAPSHOT versions as a release']
    }

    def 'a pom that is not XML is reported, not thrown'() {
        expect:
        check('this is not a pom').first().startsWith('org.example:core:1.0.0: the pom cannot be read')
    }
}
