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
package org.apache.grails.gradle.publish.internal

import org.apache.grails.gradle.publish.internal.upload.Checksums

import java.nio.file.Files
import java.nio.file.Path

/**
 * Builds a staging directory the way Gradle's maven-publish plugin writes one: the files of a module, the signature
 * of each (optionally), the four checksums of every file, and the repository metadata.
 */
class StagedFixture {

    final Path directory

    StagedFixture(Path directory = Files.createTempDirectory('staged')) {
        this.directory = directory
    }

    /** Adds a release module: jar, sources, javadoc, pom and module metadata */
    StagedFixture release(String groupId, String artifactId, String version, boolean signed = true) {
        String base = "${groupId.replace('.', '/')}/${artifactId}/${version}/${artifactId}-${version}"
        ['.jar', '-sources.jar', '-javadoc.jar', '.pom', '.module'].each { String suffix ->
            file(base + suffix, suffix == '.pom' ? pom(groupId, artifactId, version) : "${artifactId}${suffix} content")
            if (signed) {
                file(base + suffix + '.asc', "signature of ${artifactId}${suffix}")
            }
        }
        metadata(groupId, artifactId, [version], version)
        this
    }

    /** A pom with everything Maven Central requires of one */
    static String pom(String groupId, String artifactId, String version) {
        """\
        <?xml version="1.0" encoding="UTF-8"?>
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>${groupId}</groupId>
          <artifactId>${artifactId}</artifactId>
          <version>${version}</version>
          <name>${artifactId}</name>
          <description>The ${artifactId} module</description>
          <url>https://example.org/${artifactId}</url>
          <licenses><license><name>Apache-2.0</name><url>https://www.apache.org/licenses/LICENSE-2.0.txt</url></license></licenses>
          <developers><developer><id>jdoe</id><name>Jane Doe</name></developer></developers>
          <scm>
            <connection>scm:git:https://example.org/${artifactId}.git</connection>
            <developerConnection>scm:git:https://example.org/${artifactId}.git</developerConnection>
            <url>https://example.org/${artifactId}</url>
          </scm>
        </project>
        """.readLines()*.trim().join('\n')
    }

    /** Adds a snapshot module with timestamped files, and the metadata of the snapshot version */
    StagedFixture snapshot(String groupId, String artifactId, String version, String timestamp = '20260101.120000') {
        String base = version - '-SNAPSHOT'
        String directoryPath = "${groupId.replace('.', '/')}/${artifactId}/${version}"
        ['.jar', '.pom', '.module'].each { String suffix ->
            file("${directoryPath}/${artifactId}-${base}-${timestamp}-1${suffix}", "${artifactId}${suffix} content")
        }
        file("${directoryPath}/maven-metadata.xml", """\
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata modelVersion="1.1.0">
              <groupId>${groupId}</groupId>
              <artifactId>${artifactId}</artifactId>
              <version>${version}</version>
              <versioning>
                <snapshot>
                  <timestamp>${timestamp}</timestamp>
                  <buildNumber>1</buildNumber>
                </snapshot>
                <lastUpdated>${timestamp.replace('.', '')}</lastUpdated>
              </versioning>
            </metadata>
            """.stripIndent())
        metadata(groupId, artifactId, [version], null)
        this
    }

    /** Adds the artifact level metadata listing the versions */
    StagedFixture metadata(String groupId, String artifactId, List<String> versions, String release, String lastUpdated = '20260101120000') {
        file("${groupId.replace('.', '/')}/${artifactId}/maven-metadata.xml", metadataXml(groupId, artifactId, versions, release, lastUpdated))
        this
    }

    static String metadataXml(String groupId, String artifactId, List<String> versions, String release, String lastUpdated = '20260101120000') {
        """\
        <?xml version="1.0" encoding="UTF-8"?>
        <metadata>
          <groupId>${groupId}</groupId>
          <artifactId>${artifactId}</artifactId>
          <versioning>
            <latest>${versions.last()}</latest>${release ? "\n            <release>${release}</release>" : ''}
            <versions>
        ${versions.collect { "      <version>${it}</version>" }.join('\n')}
            </versions>
            <lastUpdated>${lastUpdated}</lastUpdated>
          </versioning>
        </metadata>
        """.readLines()*.trim().join('\n')
    }

    /** Writes a file and its checksums */
    StagedFixture file(String path, String content) {
        Path target = directory.resolve(path)
        Files.createDirectories(target.parent)
        byte[] bytes = content.getBytes('UTF-8')
        Files.write(target, bytes)
        ['md5', 'sha1', 'sha256', 'sha512'].each { String extension ->
            Files.write(directory.resolve("${path}.${extension}"), Checksums.of(bytes, extension).getBytes('UTF-8'))
        }
        this
    }

    /** Replaces a staged file with a real jar holding the given entries (a path ending in a slash is a directory) */
    StagedFixture jar(String path, List<String> entries) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream()
        new java.util.zip.ZipOutputStream(bytes).withCloseable { zip ->
            entries.each { String entry ->
                zip.putNextEntry(new java.util.zip.ZipEntry(entry))
                if (!entry.endsWith('/')) {
                    zip.write("content of ${entry}".getBytes('UTF-8'))
                }
                zip.closeEntry()
            }
        }
        Path target = directory.resolve(path)
        Files.createDirectories(target.parent)
        Files.write(target, bytes.toByteArray())
        ['md5', 'sha1', 'sha256', 'sha512'].each { String extension ->
            Files.write(directory.resolve("${path}.${extension}"), Checksums.of(bytes.toByteArray(), extension).getBytes('UTF-8'))
        }
        this
    }

    File toFile() {
        directory.toFile()
    }

    void delete() {
        directory.toFile().deleteDir()
    }
}
