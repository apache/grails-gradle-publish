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
import org.apache.grails.gradle.publish.tasks.AbstractRemotePublishTask
import org.apache.grails.gradle.publish.tasks.DropPublications
import org.apache.grails.gradle.publish.tasks.PublicationStatus
import org.apache.grails.gradle.publish.tasks.ReleasePublications
import org.apache.grails.gradle.publish.tasks.UploadPublications
import org.gradle.api.Action
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.ArtifactView
import org.codehaus.groovy.runtime.InvokerHelper
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.Dependency
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.AttributeContainer
import org.gradle.api.attributes.Category
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.services.BuildServiceSpec
import org.gradle.api.provider.SetProperty
import org.gradle.api.publish.plugins.PublishingPlugin
import org.gradle.api.tasks.TaskContainer
import org.gradle.api.tasks.TaskProvider

/**
 * The build wide half of the Grails Publish plugin, for the root project: the tasks that send what the projects of
 * the build staged to the remote repository, and manage a release once it is uploaded.
 *
 * The plugin collects the staged output of every project that applies {@code org.apache.grails.gradle.grails-publish}
 * through dependency resolution, so it never reaches into another project and works with Isolated Projects. Which
 * projects publish is decided in those projects, by applying the plugin there.
 *
 * It is applied automatically when a project applies the Grails Publish plugin. Only builds that enable Isolated
 * Projects, where a project cannot apply a plugin to the root project, apply it themselves in the root project.
 */
@CompileStatic
class GrailsPublishRootPlugin implements Plugin<Project> {

    private static final Logger LOGGER = Logging.getLogger(GrailsPublishRootPlugin)

    public static final String PLUGIN_ID = 'org.apache.grails.gradle.grails-publish-root'
    public static final String TASK_GROUP = 'grails publish'

    public static final String UPLOAD_TASK = 'uploadPublications'
    public static final String RELEASE_TASK = 'releasePublications'
    public static final String DROP_TASK = 'dropPublications'
    public static final String STATUS_TASK = 'publicationStatus'

    /** The configuration of the root project that resolves the staged output of the other projects */
    public static final String STAGED_CONFIGURATION = 'grailsPublishStaged'
    /** The configuration of a publishing project that offers its staged output */
    public static final String STAGED_ELEMENTS_CONFIGURATION = 'grailsPublishStagedElements'

    public static final Attribute<String> STAGED_ATTRIBUTE = Attribute.of('org.apache.grails.gradle.publish.staged', String)
    public static final String STAGED_ATTRIBUTE_VALUE = 'maven-repository'
    public static final String STAGED_CATEGORY = 'grails-publish-staged'

    /** A directory every project stages into instead of its own build directory, to share it between builds */
    public static final String STAGING_DIRECTORY_PROPERTY = 'grailsPublishStagingDirectory'
    public static final String STAGING_DIRECTORY_VARIABLE = 'GRAILS_PUBLISH_STAGING_DIRECTORY'

    /** Registered with the build by this plugin, so that other projects can tell it is applied without reaching into the root project */
    public static final String MARKER_SERVICE = 'grailsPublishRoot'

    interface MarkerParameters extends BuildServiceParameters {
        /** The names of the build wide tasks of the root project that run in this build */
        SetProperty<String> getRootTasks()
    }

    /**
     * Tells the other projects that the root project applies this plugin, and which of its build wide tasks run in the
     * current build, without any project reaching into another.
     */
    static abstract class Marker implements BuildService<MarkerParameters> {

        /** Whether the root project's task of that name runs in this build */
        boolean covers(String taskName) {
            parameters.rootTasks.get().contains(taskName)
        }
    }

    /** Whether the root project of the build applies this plugin */
    static boolean isApplied(Project project) {
        project.gradle.sharedServices.registrations.findByName(MARKER_SERVICE) != null
    }

    @Override
    void apply(Project project) {
        if (project.parent != null) {
            throw new InvalidUserDataException("The plugin ${PLUGIN_ID} is for the root project of a build, but was applied to ${project}. " +
                    "Apply ${GrailsPublishGradlePlugin.PLUGIN_ID} to the projects that publish instead.")
        }
        def taskGraph = project.gradle.taskGraph
        project.gradle.sharedServices.registerIfAbsent(MARKER_SERVICE, Marker) { BuildServiceSpec<MarkerParameters> spec ->
            // evaluated once the task graph is complete; the root project asks about its own tasks only
            spec.parameters.rootTasks.set(project.provider {
                [UPLOAD_TASK, RELEASE_TASK, DROP_TASK, STATUS_TASK].findAll { String name -> taskGraph.hasTask(":${name}") } as Set<String>
            })
        }

        // The `publish` task of the root project is what uploads the build. The root project may have one already, get
        // one later (from Gradle's publishing plugin, or one its build script registers itself), or never have one: so
        // nothing is registered here that such a task would clash with. One is created by a rule if it is asked for and
        // the root project has none, and whichever `publish` task there is uploads (see below).
        final TaskContainer tasks = project.tasks
        tasks.addRule('Pattern: publish: Publishes all publications produced by this build.') { String name ->
            if (name == PublishingPlugin.PUBLISH_LIFECYCLE_TASK_NAME && !tasks.names.contains(name)) {
                Task task = tasks.create(name)
                task.group = PublishingPlugin.PUBLISH_TASK_GROUP
                task.description = 'Publishes all publications produced by this build.'
            }
        }

        // Only names and paths of the other projects are read, which Isolated Projects allows. The configuration is a
        // detached one: it can only be resolved leniently (most projects offer nothing to it), so it is kept away from
        // tools that resolve every configuration of a project, and out of the `dependencies` report.
        Dependency[] projects = project.subprojects.collect { Project other ->
            project.dependencies.project([path: other.path] as Map<String, ?>)
        } as Dependency[]
        Configuration staged = project.configurations.detachedConfiguration(projects)
        staged.description = 'The staged publications of every project of the build that publishes'
        stagedAttributes(project, staged.attributes)
        // projects that do not publish have nothing to offer and are left out
        ArtifactView view = staged.incoming.artifactView { ArtifactView.ViewConfiguration configuration ->
            configuration.lenient(true)
        }
        // Only what this plugin offered: a variant of another project that declares attributes but no category is
        // compatible with any request, and must never be taken for something to upload
        Provider<List<File>> stagedDirectories = view.artifacts.resolvedArtifacts.map { Set<ResolvedArtifactResult> results ->
            results.findAll { ResolvedArtifactResult result ->
                result.variant.attributes.getAttribute(STAGED_ATTRIBUTE) == STAGED_ATTRIBUTE_VALUE
            }.collect { ResolvedArtifactResult result -> result.file }
        }
        FileCollection stagedFiles = view.files

        TaskProvider<UploadPublications> upload = registerRemoteTasks(project, 'the build', false) { UploadPublications task ->
            task.stagedDirectories.from(project.files(stagedDirectories).builtBy(stagedFiles))
            File shared = sharedStagingDirectory(project)
            if (shared != null) {
                task.stagedDirectories.from(shared)
            }
        }
        // by name, for a task that exists now or is added later, without creating any other task
        project.tasks.named { String name -> name == PublishingPlugin.PUBLISH_LIFECYCLE_TASK_NAME }.configureEach { Task task ->
            task.dependsOn(upload)
        }
    }

    /**
     * Registers the tasks that upload what was staged, and release, drop and report on an uploaded release.
     *
     * The root project has them for the whole build. Every other publishing project has them for itself, so that a
     * single project can be published on its own ({@code :core:publish}); those step aside when the root project's
     * task of the same name runs in the same build, which covers the project already.
     *
     * @param scope what the tasks act on, for their descriptions
     * @param readParents whether settings may be read from {@code ext} of parent projects (not with Isolated Projects)
     * @param staged adds what the upload task uploads
     */
    static TaskProvider<UploadPublications> registerRemoteTasks(Project project, String scope, boolean readParents,
                                                                Action<? super UploadPublications> staged) {
        Provider<Directory> workDirectory = project.layout.buildDirectory.dir('grails-publish')
        boolean root = project.parent == null
        Action<AbstractRemotePublishTask> common = { AbstractRemotePublishTask task ->
            task.group = TASK_GROUP
            configure(project, task, workDirectory, readParents)
            def marker = root ? null : project.gradle.sharedServices.registrations.findByName(MARKER_SERVICE)
            if (marker != null) {
                String taskName = task.name
                // Called by name: a build that loads the plugin in more than one class loader (two subprojects with
                // their own buildscript classpath) registers the service with the class of the first of them
                Provider<BuildService<BuildServiceParameters>> service = marker.service as Provider<BuildService<BuildServiceParameters>>
                task.usesService(service)
                task.supersededByRoot.set(service.map { BuildService<BuildServiceParameters> rootMarker ->
                    InvokerHelper.invokeMethod(rootMarker, 'covers', taskName) as Boolean
                })
                task.onlyIf('the task of the same name of the root project, which covers this project, does not run') { Task candidate ->
                    !((AbstractRemotePublishTask) candidate).supersededByRoot.getOrElse(false)
                }
            }
        } as Action<AbstractRemotePublishTask>
        TaskProvider<UploadPublications> upload = project.tasks.register(UPLOAD_TASK, UploadPublications) { UploadPublications task ->
            task.description = "Uploads the staged publications of ${scope} to the repository it publishes to. " +
                    'A release to Nexus staging or Maven Central is left closed or validated, not released.'
            staged.execute(task)
            common.execute(task)
        }
        project.tasks.register(RELEASE_TASK, ReleasePublications) { ReleasePublications task ->
            task.description = "Makes the uploaded release of ${scope} public: releases the Nexus staging repository, moves the tagged components in Nexus 3, or publishes the Maven Central deployment."
            common.execute(task)
        }
        project.tasks.register(DROP_TASK, DropPublications) { DropPublications task ->
            task.description = "Discards the uploaded release of ${scope} that was not released."
            common.execute(task)
        }
        project.tasks.register(STATUS_TASK, PublicationStatus) { PublicationStatus task ->
            task.description = "Reports the state of the uploaded release of ${scope} on the remote side."
            common.execute(task)
        }
        // `publish releasePublications` in one build uploads first
        [RELEASE_TASK, DROP_TASK, STATUS_TASK].each { String name ->
            project.tasks.named(name).configure { Task task -> task.mustRunAfter(upload) }
        }
        upload
    }

    /** The attributes that identify staged publications, on both the offering and the resolving configuration */
    static void stagedAttributes(Project project, AttributeContainer attributes) {
        attributes.attribute(STAGED_ATTRIBUTE, STAGED_ATTRIBUTE_VALUE)
        // a category of its own, so the variants of other plugins (a library's jar) never match
        attributes.attribute(Category.CATEGORY_ATTRIBUTE, project.objects.named(Category, STAGED_CATEGORY))
    }

    /** The directory configured for every project to stage into, or null if each uses its own build directory */
    static File sharedStagingDirectory(Project project) {
        String configured = setting(project, STAGING_DIRECTORY_PROPERTY, STAGING_DIRECTORY_VARIABLE).orNull
        configured ? project.rootDir.toPath().resolve(configured).normalize().toFile() : null
    }

    private static void configure(Project project, AbstractRemotePublishTask task, Provider<Directory> workDirectory, boolean readParents) {
        task.releaseOverride.set(project.providers.environmentVariable(GrailsPublishGradlePlugin.ENVIRONMENT_VARIABLE_BASED_RELEASE))
        // read like the project plugin reads them (own ext, Gradle property, parent ext), so that both agree
        task.snapshotPublishType.set(setting(project, GrailsPublishGradlePlugin.SNAPSHOT_PUBLISH_TYPE_PROPERTY, null, readParents))
        task.releasePublishType.set(setting(project, GrailsPublishGradlePlugin.RELEASE_PUBLISH_TYPE_PROPERTY, null, readParents))

        task.mavenUrl.set(setting(project, 'mavenPublishUrl', 'MAVEN_PUBLISH_URL', readParents))
        // the names Gradle itself reads the credentials of a repository named `maven` from are accepted as well
        task.mavenUsername.set(setting(project, 'mavenPublishUsername', 'MAVEN_PUBLISH_USERNAME', readParents).orElse(project.providers.gradleProperty('mavenUsername')))
        task.mavenPassword.set(setting(project, 'mavenPublishPassword', 'MAVEN_PUBLISH_PASSWORD', readParents).orElse(project.providers.gradleProperty('mavenPassword')))

        task.nexusUrl.set(setting(project, 'nexusPublishUrl', 'NEXUS_PUBLISH_URL', readParents))
        task.nexusSnapshotUrl.set(setting(project, 'nexusPublishSnapshotUrl', 'NEXUS_PUBLISH_SNAPSHOT_URL', readParents))
        task.nexusUsername.set(setting(project, 'nexusPublishUsername', 'NEXUS_PUBLISH_USERNAME', readParents))
        task.nexusPassword.set(setting(project, 'nexusPublishPassword', 'NEXUS_PUBLISH_PASSWORD', readParents))
        task.nexusStagingProfileId.set(setting(project, 'nexusPublishStagingProfileId', 'NEXUS_PUBLISH_STAGING_PROFILE_ID', readParents))
        task.nexusDescription.set(setting(project, 'nexusPublishDescription', 'NEXUS_PUBLISH_DESCRIPTION', readParents))
        task.nexusSha2Checksums.set(setting(project, 'nexusPublishSha2Checksums', 'NEXUS_PUBLISH_SHA2_CHECKSUMS', readParents))

        task.nexus3Url.set(setting(project, 'nexus3PublishUrl', 'NEXUS3_PUBLISH_URL', readParents))
        task.nexus3Username.set(setting(project, 'nexus3PublishUsername', 'NEXUS3_PUBLISH_USERNAME', readParents))
        task.nexus3Password.set(setting(project, 'nexus3PublishPassword', 'NEXUS3_PUBLISH_PASSWORD', readParents))
        task.nexus3StagingRepository.set(setting(project, 'nexus3PublishStagingRepository', 'NEXUS3_PUBLISH_STAGING_REPOSITORY', readParents))
        task.nexus3ReleaseRepository.set(setting(project, 'nexus3PublishReleaseRepository', 'NEXUS3_PUBLISH_RELEASE_REPOSITORY', readParents))
        task.nexus3SnapshotRepository.set(setting(project, 'nexus3PublishSnapshotRepository', 'NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY', readParents))
        task.nexus3Tag.set(setting(project, 'nexus3PublishTag', 'NEXUS3_PUBLISH_TAG', readParents))

        task.centralUrl.set(setting(project, 'centralPublishUrl', 'CENTRAL_PUBLISH_URL', readParents))
        task.centralSnapshotUrl.set(setting(project, 'centralPublishSnapshotUrl', 'CENTRAL_PUBLISH_SNAPSHOT_URL', readParents))
        task.centralUsername.set(setting(project, 'centralPublishUsername', 'CENTRAL_PUBLISH_USERNAME', readParents))
        task.centralPassword.set(setting(project, 'centralPublishPassword', 'CENTRAL_PUBLISH_PASSWORD', readParents))
        task.centralDescription.set(setting(project, 'centralPublishDescription', 'CENTRAL_PUBLISH_DESCRIPTION', readParents))
        task.centralPublishingType.set(setting(project, 'centralPublishPublishingType', 'CENTRAL_PUBLISH_PUBLISHING_TYPE', readParents))

        task.deploymentId.set(setting(project, 'grailsPublishDeploymentId', 'GRAILS_PUBLISH_DEPLOYMENT_ID', readParents))
        task.buildName.set(project.name)
        task.baseDirectory.set(project.layout.projectDirectory.dir(project.rootDir.absolutePath))
        task.parallelism.set(setting(project, 'grailsPublishParallelUploads', 'GRAILS_PUBLISH_PARALLEL_UPLOADS', readParents))
        task.maxAttempts.set(setting(project, 'grailsPublishUploadAttempts', 'GRAILS_PUBLISH_UPLOAD_ATTEMPTS', readParents))
        task.retryDelayMillis.set(setting(project, 'grailsPublishRetryDelayMillis', null, readParents))
        task.requestTimeoutSeconds.set(setting(project, 'grailsPublishRequestTimeoutSeconds', 'GRAILS_PUBLISH_REQUEST_TIMEOUT_SECONDS', readParents))
        task.transitionTimeoutSeconds.set(setting(project, 'grailsPublishTransitionTimeoutSeconds', 'GRAILS_PUBLISH_TRANSITION_TIMEOUT_SECONDS', readParents))
        task.pollIntervalMillis.set(setting(project, 'grailsPublishPollIntervalMillis', null, readParents))
        task.allowInsecureProtocol.set(setting(project, 'grailsPublishAllowInsecureProtocol', null, readParents))

        task.stateFile.set(workDirectory.map { Directory directory -> directory.file('publish-state.json') })
        task.workDirectory.set(workDirectory)
        // `clean publish` must not delete the record of the upload half way through
        // by name, without creating the other tasks of the project
        task.mustRunAfter(project.tasks.named { String name -> name == 'clean' })
    }

    /**
     * A setting of the build: a value set with {@code ext} in the build script of the project (or, where allowed, of
     * a parent project), else the Gradle property (gradle.properties, -P, ORG_GRADLE_PROJECT_), else the environment
     * variable. The Gradle property and the environment variable are read when a task needs them, not when the build
     * is configured.
     */
    static Provider<String> setting(Project project, String property, String environmentVariable, boolean readParents = false) {
        for (Project candidate = project; candidate != null; candidate = readParents ? candidate.parent : null) {
            def extraProperties = candidate.extensions.extraProperties
            if (extraProperties.has(property)) {
                String value = extraProperties.get(property)?.toString()
                if (value) {
                    if (candidate != project) {
                        // said when a task that needs the setting is configured, not whenever the build is
                        LOGGER.warn('Property `{}` of {} was read from {}. Declare it on the project itself, in its build script, or as a ' +
                                'Gradle property (gradle.properties, -P{}=..., ORG_GRADLE_PROJECT_{}): parent project properties cannot be ' +
                                'read with Isolated Projects.', property, project, candidate, property, property)
                    }
                    return project.providers.provider { value }
                }
            }
        }
        Provider<String> gradleProperty = project.providers.gradleProperty(property).map { String value -> value.trim() ? value : null }
        environmentVariable == null ? gradleProperty :
                gradleProperty.orElse(project.providers.environmentVariable(environmentVariable).map { String value -> value.trim() ? value : null })
    }
}
