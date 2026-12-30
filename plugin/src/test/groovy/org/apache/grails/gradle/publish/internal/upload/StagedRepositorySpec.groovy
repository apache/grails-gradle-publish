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

class StagedRepositorySpec extends Specification {

    List<StagedFixture> fixtures = []

    StagedFixture fixture() {
        StagedFixture fixture = new StagedFixture()
        fixtures << fixture
        fixture
    }

    def cleanup() {
        fixtures*.delete()
    }

    def 'the modules are found by their poms, across several directories'() {
        given:
        StagedFixture first = fixture().release('org.example', 'core', '1.0.0')
        StagedFixture second = fixture().release('org.example.plugins', 'web', '1.0.0')

        when:
        StagedRepository staged = StagedRepository.scan([first.toFile(), second.toFile()])

        then:
        staged.modules*.toString() == ['org.example:core:1.0.0', 'org.example.plugins:web:1.0.0']
        staged.groupIds == ['org.example', 'org.example.plugins'] as Set
        staged.commonVersion == '1.0.0'
        staged.allReleases
        !staged.allSnapshots
        staged.files*.path.contains('org/example/core/1.0.0/core-1.0.0.jar')
        staged.files*.path.contains('org/example/plugins/web/1.0.0/web-1.0.0.pom.asc')
    }

    def 'a sources or javadoc jar is empty when it holds nothing but what is under META-INF - #description'() {
        given:
        StagedFixture staged = fixture().release('org.example', 'core', '1.0.0')
        staged.jar('org/example/core/1.0.0/core-1.0.0.jar', ['META-INF/MANIFEST.MF'])
        staged.jar('org/example/core/1.0.0/core-1.0.0-sources.jar', sources)
        staged.jar('org/example/core/1.0.0/core-1.0.0-javadoc.jar', javadoc)

        expect: 'the jar of the classes is not judged: a project may only declare dependencies'
        StagedRepository.scan([staged.toFile()]).emptySourcesAndJavadocJars*.name == empty

        where:
        description               | sources                                             | javadoc                                  | empty
        'both have content'       | ['META-INF/MANIFEST.MF', 'org/example/Core.groovy'] | ['META-INF/MANIFEST.MF', 'index.html']   | []
        'only a manifest'         | ['META-INF/', 'META-INF/MANIFEST.MF']               | ['META-INF/MANIFEST.MF', 'index.html']   | ['core-1.0.0-sources.jar']
        'only directories'        | ['META-INF/MANIFEST.MF', 'org/', 'org/example/']    | ['META-INF/MANIFEST.MF']                 | ['core-1.0.0-javadoc.jar', 'core-1.0.0-sources.jar']
        'no entries at all'       | []                                                  | ['index.html']                           | ['core-1.0.0-sources.jar']
        'a license under META-INF' | ['META-INF/MANIFEST.MF', 'META-INF/LICENSE']       | ['META-INF/MANIFEST.MF', 'index.html']   | ['core-1.0.0-sources.jar']
    }

    def 'a snapshot is recognised by its version, whatever its timestamped file names'() {
        when:
        StagedRepository staged = StagedRepository.scan([fixture().snapshot('org.example', 'core', '1.0.0-SNAPSHOT').toFile()])

        then:
        staged.modules*.toString() == ['org.example:core:1.0.0-SNAPSHOT']
        staged.allSnapshots
        !staged.allReleases
    }

    def 'mixed snapshot and release modules are neither'() {
        when:
        StagedRepository staged = StagedRepository.scan([
                fixture().snapshot('org.example', 'core', '1.0.0-SNAPSHOT').toFile(),
                fixture().release('org.example', 'web', '1.0.0').toFile()])

        then:
        !staged.allSnapshots
        !staged.allReleases
        staged.commonVersion == null
    }

    def 'directories that do not exist, or are listed twice, are ignored'() {
        given:
        StagedFixture staged = fixture().release('org.example', 'core', '1.0.0')

        expect:
        StagedRepository.scan([staged.toFile(), staged.toFile(), new File(staged.toFile(), 'missing')]).modules.size() == 1
        StagedRepository.scan([new File(staged.toFile(), 'missing')]).empty
    }

    def 'the same file staged by two projects is an error naming both'() {
        given:
        StagedFixture first = fixture().release('org.example', 'core', '1.0.0')
        StagedFixture second = fixture().release('org.example', 'core', '1.0.0')

        when:
        StagedRepository.scan([first.toFile(), second.toFile()])

        then:
        IllegalStateException e = thrown()
        e.message.contains('was staged twice')
        e.message.contains('Two projects of this build publish the same coordinates')
    }

    def 'checksum files of chosen algorithms are left out'() {
        given:
        StagedRepository staged = StagedRepository.scan([fixture().release('org.example', 'core', '1.0.0').toFile()])

        when:
        List<String> paths = staged.filesWithout(['sha256', 'sha512'])*.path

        then:
        paths.contains('org/example/core/1.0.0/core-1.0.0.jar.md5')
        paths.contains('org/example/core/1.0.0/core-1.0.0.jar.sha1')
        paths.contains('org/example/core/1.0.0/core-1.0.0.jar.asc.sha1')
        !paths.any { it.endsWith('.sha256') || it.endsWith('.sha512') }

        and: 'nothing is left out when no algorithm is skipped'
        staged.filesWithout([]).size() == staged.files.size()
    }

    def 'files of a release without a signature are found; signatures, checksums and metadata need none'() {
        expect:
        StagedRepository.scan([fixture().release('org.example', 'core', '1.0.0', true).toFile()]).unsignedFiles.empty

        and:
        StagedRepository.scan([fixture().release('org.example', 'web', '1.0.0', false).toFile()]).unsignedFiles*.name.sort() ==
                ['web-1.0.0-javadoc.jar', 'web-1.0.0-sources.jar', 'web-1.0.0.jar', 'web-1.0.0.module', 'web-1.0.0.pom']
    }
}
