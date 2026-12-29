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

import groovy.transform.CompileStatic
import org.apache.maven.model.Model
import org.apache.maven.model.io.xpp3.MavenXpp3Reader

/**
 * What Maven Central requires of a release, checked on the staged files before anything is uploaded, so that a
 * release Maven Central would reject fails with every problem listed instead of after an upload and a wait.
 *
 * See https://central.sonatype.org/publish/requirements/
 */
@CompileStatic
class CentralRequirements {

    /**
     * @return the problems found, one line each, naming the module; empty if the staged release meets the requirements
     */
    static List<String> check(StagedRepository staged) {
        List<String> problems = []
        Set<String> paths = staged.files*.path as Set<String>
        for (StagedModule module : staged.modules) {
            String base = "${module.directory}/${module.artifactId}-${module.version}"
            StagedFile pomFile = staged.files.find { it.path == "${base}.pom" as String }
            if (pomFile == null) {
                problems << "${module}: no pom was staged".toString()
                continue
            }
            if (module.snapshot) {
                problems << "${module}: Maven Central does not accept SNAPSHOT versions as a release".toString()
            }
            Model pom
            try {
                pom = pomFile.file.withInputStream { InputStream stream -> new MavenXpp3Reader().read(stream, false) }
            } catch (Exception e) {
                problems << "${module}: the pom cannot be read (${e.message})".toString()
                continue
            }
            checkPom(module, pom, problems)
            // every jar needs its sources and javadoc; a pom-only module (a BOM, a Gradle plugin marker) has none
            boolean jar = (pom.packaging ?: 'jar') == 'jar' && paths.contains("${base}.jar" as String)
            if (jar) {
                ['sources', 'javadoc'].each { String classifier ->
                    if (!paths.contains("${base}-${classifier}.jar" as String)) {
                        problems << "${module}: ${module.artifactId}-${module.version}-${classifier}.jar is missing; Maven Central requires it next to the jar".toString()
                    }
                }
            }
        }
        problems
    }

    private static void checkPom(StagedModule module, Model pom, List<String> problems) {
        Closure<Void> require = { boolean present, String element ->
            if (!present) {
                problems << "${module}: the pom has no ${element}".toString()
            }
            null
        }
        require(pom.name as boolean, '<name>')
        require(pom.description as boolean, '<description>')
        require(pom.url as boolean, '<url>')
        require(pom.licenses && pom.licenses.every { it.name && it.url }, '<licenses> with a <name> and a <url> for each license')
        require(pom.developers && pom.developers.every { it.name }, '<developers> with a <name> for each developer')
        require(pom.scm != null && pom.scm.connection && pom.scm.developerConnection && pom.scm.url,
                '<scm> with <connection>, <developerConnection> and <url>')
    }
}
