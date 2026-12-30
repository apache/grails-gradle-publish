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
import org.apache.maven.artifact.repository.metadata.Metadata
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path

/**
 * Publishing a version must keep the versions a repository already lists.
 */
class MavenMetadataMergerSpec extends Specification {

    StagedFixture fixture = new StagedFixture()
    Path remote = Files.createTempDirectory('remote-repo')

    def cleanup() {
        fixture.delete()
        remote.toFile().deleteDir()
    }

    private Metadata merged(List<StagedFile> files, String path) {
        StagedFile file = files.find { it.path == path }
        MavenMetadataMerger.read(file.content ?: file.file.bytes, path)
    }

    def 'the versions already in the repository are kept, in front of the new one'() {
        given:
        fixture.release('org.example', 'core', '1.2.0')
        new StagedFixture(remote).metadata('org.example', 'core', ['1.0.0', '1.1.0'], '1.1.0', '20250101000000')

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))
        Metadata metadata = merged(files, 'org/example/core/maven-metadata.xml')

        then:
        metadata.versioning.versions == ['1.0.0', '1.1.0', '1.2.0']
        metadata.versioning.latest == '1.2.0'
        metadata.versioning.release == '1.2.0'
        metadata.versioning.lastUpdated == '20260101120000'
        metadata.groupId == 'org.example'
        metadata.artifactId == 'core'
    }

    def 'publishing a version again does not list it twice'() {
        given:
        fixture.release('org.example', 'core', '1.1.0')
        new StagedFixture(remote).metadata('org.example', 'core', ['1.0.0', '1.1.0'], '1.1.0')

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))

        then:
        merged(files, 'org/example/core/maven-metadata.xml').versioning.versions == ['1.0.0', '1.1.0']
    }

    def 'the checksums of merged metadata are those of the merged content'() {
        given:
        fixture.release('org.example', 'core', '1.2.0')
        new StagedFixture(remote).metadata('org.example', 'core', ['1.0.0'], '1.0.0')

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))
        byte[] content = files.find { it.path == 'org/example/core/maven-metadata.xml' }.content

        then:
        ['md5', 'sha1', 'sha256', 'sha512'].every { String extension ->
            new String(files.find { it.path == "org/example/core/maven-metadata.xml.${extension}" }.content, 'UTF-8') == Checksums.of(content, extension)
        }

        and: 'every other file is uploaded as staged'
        files.findAll { !it.metadata }.every { it.file != null && it.content == null }
        files.size() == StagedRepository.scan([fixture.toFile()]).files.size()
    }

    def 'a first publication uploads the staged metadata unchanged'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))

        then:
        files.every { it.file != null }
    }

    def 'a snapshot keeps the staged metadata of its version, and merges the list of versions'() {
        given:
        fixture.snapshot('org.example', 'core', '1.1.0-SNAPSHOT')
        new StagedFixture(remote)
                .snapshot('org.example', 'core', '1.1.0-SNAPSHOT', '20251231.235959')
                .metadata('org.example', 'core', ['1.0.0', '1.1.0-SNAPSHOT'], '1.0.0')

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))

        then: 'the snapshot version points at the files of this build'
        StagedFile versionMetadata = files.find { it.path == 'org/example/core/1.1.0-SNAPSHOT/maven-metadata.xml' }
        versionMetadata.file != null
        versionMetadata.file.text.contains('<timestamp>20260101.120000</timestamp>')

        and: 'the release already published stays listed, and stays the latest release'
        Metadata metadata = merged(files, 'org/example/core/maven-metadata.xml')
        metadata.versioning.versions == ['1.0.0', '1.1.0-SNAPSHOT']
        metadata.versioning.release == '1.0.0'
        metadata.versioning.latest == '1.1.0-SNAPSHOT'
    }

    def 'metadata in the repository that cannot be read is replaced'() {
        given:
        fixture.release('org.example', 'core', '1.0.0')
        Files.createDirectories(remote.resolve('org/example/core'))
        remote.resolve('org/example/core/maven-metadata.xml').text = 'this is <not xml'

        when:
        List<StagedFile> files = MavenMetadataMerger.merge(StagedRepository.scan([fixture.toFile()]).files, new FileRepositoryAccess(remote))

        then:
        files.find { it.path == 'org/example/core/maven-metadata.xml' }.file != null
    }
}
