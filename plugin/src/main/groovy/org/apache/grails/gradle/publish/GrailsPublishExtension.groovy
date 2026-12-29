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
package org.apache.grails.gradle.publish

import groovy.transform.CompileStatic
import org.gradle.api.Action
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.publish.maven.MavenPomDeveloper
import org.gradle.api.tasks.Nested

import javax.inject.Inject

@CompileStatic
class GrailsPublishExtension {

    /**
     * The organization that produces the project
     */
    @Nested
    final Organization organization

    /**
     * The slug from github
     */
    final Property<String> githubSlug

    /**
     * The website URL of the published project; defaulted by the github slug if not set
     */
    final Property<String> websiteUrl

    /**
     * The SCM url, defaults based on the github slug to https://github.com/${githubSlug}
     */
    final Property<String> scmUrl

    /**
     * The url to connect via SCM tool, defaults based on the github slug to "scm:git@github.com:${githubSlug}.git"
     */
    final Property<String> scmUrlConnection

    /**
     * The source control URL of the project
     */
    final Property<String> vcsUrl

    /**
     * The license of the plugin
     */
    License license = new License()

    /**
     * The developers of the project
     */
    @Nested
    final ListProperty<MavenPomDeveloper> developers

    /**
     * Title of the project, defaults to the project name
     */
    final Property<String> title

    /**
     * Description of the plugin
     */
    final Property<String> desc

    /**
     * The issue tracker name; github if github slug is set and not overridden
     */
    final Property<String> issueTrackerName

    /**
     * The issue tracker URL
     */
    final Property<String> issueTrackerUrl

    /**
     * Overrides the artifactId of the published artifact
     */
    final Property<String> artifactId

    /**
     * Overrides the groupId of the published artifact
     */
    final Property<String> groupId

    /**
     * Whether to publish test sources with a "tests" classifier
     */
    final Property<Boolean> publishTestSources

    /**
     * An optional closure to be invoked via pom.withXml { } to allow further customization
     */
    final Property<Closure> pomCustomization

    /**
     * If another process will add the components set this to false so only the publication is created.
     * When the java-gradle-plugin adds the java component to its pluginMaven publication, only that component is left out.
     */
    final Property<Boolean> addComponents

    /**
     * The name of the publication. Defaults to 'pluginMaven' when the java-gradle-plugin is applied with automated
     * publishing, so its publication is configured instead of publishing the same artifacts a second time, and to
     * 'maven' otherwise.
     */
    final Property<String> publicationName

    /**
     * The Grails plugin descriptor (META-INF/grails-plugin.xml) published as the extra `-plugin.xml` artifact.
     * Defaults to the descriptor the Grails compiler writes into the main Groovy classes when the Grails plugin
     * Gradle plugin is applied and a plugin class ({@code *GrailsPlugin.groovy}) exists, so the artifact is built
     * together with the classes. A build producing the descriptor itself can set it from the producing task, e.g.
     * {@code tasks.named('compileGroovy', GroovyCompile).flatMap { it.destinationDirectory.file('META-INF/grails-plugin.xml') }}.
     * When unset, a descriptor that already exists in the compiled classes is still published.
     */
    final RegularFileProperty pluginDescriptor

    /**
     * If set, a local repository will be setup for the given path with the name 'TestCaseMavenRepo'. This can be useful
     * when testing plugins locally with builds that can't make use of includedBuild
     */
    final Property<Directory> testRepositoryPath

    /**
     * Validate that any transitive dependency has a version set in the pom & try to set it if not defined
     */
    final Property<Boolean> transitiveDependencies

    /**
     * Whether the project is published; true unless set otherwise. For a build that applies the plugin to all of its
     * projects by convention, a project sets this to false to stay out: it then has no publication, is not staged,
     * uploaded or installed, and needs none of the other settings.
     */
    final Property<Boolean> enabled

    /**
     * Additional publications published alongside the primary publication, each under its own
     * artifactId with its own dependency graph; registered via {@link #additionalPublication}
     */
    final List<AdditionalPublication> additionalPublications = []

    private ObjectFactory objects
    private Project project

    @Inject
    GrailsPublishExtension(ObjectFactory objects, Project project) {
        this.objects = objects
        this.project = project

        enabled = objects.property(Boolean).convention(true)
        // the plugin replaces this convention with its full property lookup (build script and parent project ext)
        githubSlug = objects.property(String).convention(project.providers.gradleProperty('githubSlug'))
        websiteUrl = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? "https://github.com/$githubSlug" as String : null
        })
        scmUrl = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? "https://github.com/$githubSlug" as String : null
        })
        scmUrlConnection = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? "scm:git@github.com:${githubSlug}.git" as String : null
        })
        vcsUrl = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? "git@github.com:${githubSlug}.git" as String : null
        })
        developers = objects.listProperty(MavenPomDeveloper).convention([])
        title = objects.property(String).convention(project.provider { project.name })
        desc = objects.property(String).convention(project.provider {
            title.getOrNull()
        })
        issueTrackerName = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? 'GitHub Issues' : 'Issues'
        })
        issueTrackerUrl = objects.property(String).convention(project.provider {
            String githubSlug = githubSlug.getOrNull()
            githubSlug ? "https://github.com/$githubSlug/issues" as String : null
        })
        artifactId = objects.property(String).convention(project.provider {
            project.name
        })
        groupId = objects.property(String).convention(project.provider {
            project.group as String
        })
        publishTestSources = objects.property(Boolean).convention(false)
        pluginDescriptor = objects.fileProperty()
        testRepositoryPath = objects.directoryProperty().convention(null as Directory)
        pomCustomization = objects.property(Closure).convention(null as Closure)
        addComponents = objects.property(Boolean).convention(true)
        publicationName = objects.property(String).convention(project.provider {
            GrailsPublishGradlePlugin.isComponentAddedByJavaGradlePlugin(project, 'pluginMaven') ? 'pluginMaven' : 'maven'
        })
        transitiveDependencies = objects.property(Boolean).convention(true)
        organization = objects.newInstance(Organization)
    }

    void organization(Action<? super Organization> action) {
        action.execute(organization)
    }

    License getLicense() {
        return license
    }

    /**
     * Configures the license
     *
     * @param configurer The configurer
     * @return the license instance
     */
    License license(@DelegatesTo(License) Closure configurer) {
        configurer.delegate = license
        configurer.resolveStrategy = Closure.DELEGATE_FIRST
        configurer.call()
        return license
    }

    void setLicense(License license) {
        this.license = license
    }

    void setLicense(String license) {
        this.license.name = license
    }

    /**
     * Convenience method to maintain backwards compatibility
     */
    void setDevelopers(Map<String, String> developers) {
        developers.each { entry ->
            developer {
                it.id.set(entry.key)
                it.name.set(entry.value)
            }
        }
    }

    /**
     * Syntactic sugar to allow for easier developer creation
     */
    void developer(Action<? super MavenPomDeveloper> action) {
        MavenPomDeveloper dev = objects.newInstance(MavenPomDeveloper)
        action.execute(dev)
        developers.add(dev)
    }

    /**
     * Registers an additional publication published alongside the primary publication under its
     * own artifactId, built from a named software component (and source set for the sources &
     * javadoc jars). By convention the component, source set, and classpath configuration names
     * all derive from the publication name.
     *
     * @param name the publication name, e.g. 'cli'
     * @param action the configurer
     */
    void additionalPublication(String name, Action<? super AdditionalPublication> action) {
        Objects.requireNonNull(name, 'The additional publication name must not be null')
        if (additionalPublications.any { it.name == name }) {
            throw new InvalidUserDataException("An additional publication named `$name` is already registered.")
        }

        AdditionalPublication publication = new AdditionalPublication(name, objects, project, this)
        action.execute(publication)
        additionalPublications.add(publication)
    }

    /**
     * Registers an additional publication
     *
     * @see #additionalPublication(String, Action)
     */
    void additionalPublication(String name, @DelegatesTo(value = AdditionalPublication, strategy = Closure.DELEGATE_FIRST) Closure configurer) {
        Action<AdditionalPublication> action = { AdditionalPublication publication ->
            configurer.delegate = publication
            configurer.resolveStrategy = Closure.DELEGATE_FIRST
            configurer.call(publication)
        } as Action<AdditionalPublication>
        additionalPublication(name, action)
    }
}
