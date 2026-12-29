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

import groovy.namespace.QName
import groovy.transform.CompileStatic
import org.gradle.api.Action
import org.gradle.api.XmlProvider
import org.gradle.api.provider.Provider

/**
 * Completes the pom of a Gradle plugin marker (the {@code <plugin id>.gradle.plugin} artifact the java-gradle-plugin
 * publishes for every plugin) with the description of the project: name, description, url, license, developers and
 * scm. Gradle writes none of these for a marker beyond the plugin's display name and description, and Maven Central
 * requires all of them of every pom.
 *
 * Only what the pom lacks is added, when the pom is generated, so it does not matter in which order the plugins are
 * applied. The action holds a provider of plain values only, which keeps it compatible with the configuration cache.
 */
@CompileStatic
class PluginMarkerPomAction implements Action<XmlProvider> {

    private final Provider<Map<String, Object>> metadata

    /**
     * @param metadata name, description, url, licenseName, licenseUrl, licenseDistribution, scmUrl, scmConnection
     * (strings) and developers (a list of maps with id and name); entries may be missing
     */
    PluginMarkerPomAction(Provider<Map<String, Object>> metadata) {
        this.metadata = metadata
    }

    @Override
    void execute(XmlProvider xml) {
        Node pom = xml.asNode()
        Map<String, Object> values = metadata.get()

        ['name', 'description', 'url'].each { String element ->
            if (!has(pom, element) && values[element]) {
                pom.appendNode(element, values[element])
            }
        }
        if (!has(pom, 'licenses') && values.licenseName && values.licenseUrl) {
            Node license = pom.appendNode('licenses').appendNode('license')
            license.appendNode('name', values.licenseName)
            license.appendNode('url', values.licenseUrl)
            if (values.licenseDistribution) {
                license.appendNode('distribution', values.licenseDistribution)
            }
        }
        List<Map<String, String>> developers = (values.developers ?: []) as List<Map<String, String>>
        if (!has(pom, 'developers') && developers) {
            Node parent = pom.appendNode('developers')
            for (Map<String, String> developer : developers) {
                Node node = parent.appendNode('developer')
                if (developer.id) {
                    node.appendNode('id', developer.id)
                }
                if (developer.name) {
                    node.appendNode('name', developer.name)
                }
            }
        }
        if (!has(pom, 'scm') && values.scmUrl && values.scmConnection) {
            Node scm = pom.appendNode('scm')
            scm.appendNode('connection', values.scmConnection)
            scm.appendNode('developerConnection', values.scmConnection)
            scm.appendNode('url', values.scmUrl)
        }
    }

    /** Whether the pom has a child element of that name, with or without the pom namespace */
    private static boolean has(Node pom, String element) {
        pom.children().any { Object child ->
            if (!(child instanceof Node)) {
                return false
            }
            Object name = ((Node) child).name()
            (name instanceof QName ? ((QName) name).localPart : name.toString()) == element
        }
    }
}
