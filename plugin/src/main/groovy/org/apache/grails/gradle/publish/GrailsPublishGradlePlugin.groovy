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

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.namespace.QName
import groovy.transform.CompileStatic
import groovy.transform.PackageScope
import org.apache.grails.gradle.publish.internal.PluginMarkerPomAction
import org.codehaus.groovy.runtime.InvokerHelper
import org.apache.grails.gradle.publish.tasks.AbstractRemotePublishTask
import org.apache.grails.gradle.publish.tasks.PrepareStagingDirectory
import org.apache.grails.gradle.publish.tasks.UploadPublications
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.InvalidUserCodeException
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.XmlProvider
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.ConfigurationContainer
import org.gradle.api.artifacts.ModuleVersionIdentifier
import org.gradle.api.artifacts.PublishArtifact
import org.gradle.api.artifacts.result.DependencyResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.artifacts.dsl.RepositoryHandler
import org.gradle.api.artifacts.repositories.ArtifactRepository
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.artifacts.repositories.PasswordCredentials
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging
import org.gradle.api.component.SoftwareComponent
import org.gradle.api.component.SoftwareComponentVariant
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.CopySpec
import org.gradle.api.file.RegularFile
import org.gradle.api.internal.component.SoftwareComponentInternal
import org.gradle.api.artifacts.ConfigurablePublishArtifact
import org.gradle.api.file.Directory
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.file.FileCollection
import org.gradle.api.file.FileTreeElement
import org.gradle.api.plugins.ExtensionContainer
import org.gradle.api.plugins.ExtraPropertiesExtension
import org.gradle.api.plugins.JavaPlatformExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.plugins.PluginManager
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.specs.Spec
import org.gradle.api.publish.PublicationContainer
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenArtifact
import org.gradle.api.publish.maven.MavenPom
import org.gradle.api.publish.maven.MavenPomDeveloper
import org.gradle.api.publish.maven.MavenPomDeveloperSpec
import org.gradle.api.publish.maven.MavenPomIssueManagement
import org.gradle.api.publish.maven.MavenPomLicense
import org.gradle.api.publish.maven.MavenPomLicenseSpec
import org.gradle.api.publish.maven.MavenPomScm
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.plugins.MavenPublishPlugin
import org.gradle.api.publish.plugins.PublishingPlugin
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven
import org.gradle.api.publish.maven.tasks.GenerateMavenPom
import org.gradle.api.publish.maven.tasks.PublishToMavenLocal
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.api.publish.tasks.GenerateModuleMetadata
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.GroovySourceDirectorySet
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskContainer
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.GroovyCompile
import org.gradle.api.tasks.javadoc.Groovydoc
import org.gradle.api.tasks.javadoc.Javadoc
import org.gradle.api.tasks.util.PatternFilterable
import org.gradle.plugin.devel.GradlePluginDevelopmentExtension
import org.gradle.plugins.signing.Sign
import org.gradle.plugins.signing.SigningExtension
import org.gradle.plugins.signing.SigningPlugin
import org.gradle.plugins.signing.signatory.pgp.PgpSignatoryProvider

import javax.inject.Inject
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

import static org.gradle.api.plugins.BasePlugin.BUILD_GROUP

/**
 * A plugin to ease publishing Grails related artifacts - including source, groovydoc (as javadoc jars), and plugins
 */
@CompileStatic
class GrailsPublishGradlePlugin implements Plugin<Project> {

    private static final Logger LOG = Logging.getLogger(GrailsPublishGradlePlugin)

    public static String PLUGIN_ID = 'org.apache.grails.gradle.grails-publish'
    /** The repository, a directory of the build, every publication is staged in before it is uploaded */
    public static String STAGING_REPOSITORY_NAME = 'GrailsStaging'
    /** Stages every publication of the project; the root project's uploadPublications task uploads them */
    public static String STAGE_TASK = 'stagePublications'
    /** Empties the project's staging directory, so it only ever holds what the current build staged */
    public static String PREPARE_STAGING_TASK = 'prepareGrailsStaging'
    /** An ASCII armored private key to sign releases with, in process */
    public static String SIGNING_SECRET_KEY_VARIABLE = 'SIGNING_SECRET_KEY'
    public static String SIGNING_SECRET_KEY_PROPERTY = 'signing.secretKey'
    /** Set to false to publish a release without signing it */
    public static String SIGN_VARIABLE = 'GRAILS_PUBLISH_SIGN'
    public static String SIGN_PROPERTY = 'grailsPublishSign'
    /** Set to true to sign releases with the local gpg command, for a key that cannot be given to the build */
    public static String SIGN_WITH_GPG_VARIABLE = 'GRAILS_PUBLISH_SIGN_WITH_GPG'
    public static String SIGN_WITH_GPG_PROPERTY = 'grailsPublishSignWithGpg'
    public static String MAVEN_PUBLISH_PLUGIN_ID = 'maven-publish'
    public static String SIGNING_PLUGIN_ID = 'signing'
    public static String ENVIRONMENT_VARIABLE_BASED_RELEASE = 'GRAILS_PUBLISH_RELEASE'
    public static String SNAPSHOT_PUBLISH_TYPE_PROPERTY = 'snapshotPublishType'
    public static String RELEASE_PUBLISH_TYPE_PROPERTY = 'releasePublishType'
    /** The Gradle plugins under which the Grails compiler generates META-INF/grails-plugin.xml */
    public static List<String> GRAILS_PLUGIN_IDS = ['org.apache.grails.gradle.grails-plugin', 'org.grails.grails-plugin'].asImmutable()
    public static String PLUGIN_DESCRIPTOR_PATH = 'META-INF/grails-plugin.xml'
    public static String MAIN_GROOVY_COMPILE_TASK = 'compileGroovy'
    /** The build service holding the messages {@link #lifecycleOncePerBuild} has logged */
    private static final String MESSAGE_LOG_SERVICE = 'grailsPublishMessageLog'

    /**
     * Artifact types of the class and resource directory variants Gradle creates for a source set. The java
     * component leaves them out, since a directory cannot be published.
     */
    private static final Set<String> DIRECTORY_ARTIFACT_TYPES = [
            ArtifactTypeDefinition.JVM_CLASS_DIRECTORY,
            ArtifactTypeDefinition.JVM_RESOURCES_DIRECTORY,
            ArtifactTypeDefinition.DIRECTORY_TYPE,
    ] as Set<String>

    /**
     * Injected through a getter rather than the constructor, so plugins extending this one keep working with their own
     * constructors.
     */
    @Inject
    protected BuildFeatures getBuildFeatures() {
        throw new UnsupportedOperationException('Injected by Gradle')
    }

    /**
     * The resolved versions of each set of configurations, shared by the pom and the Gradle module metadata of a
     * publication so that its configurations are resolved once. Gradle creates a plugin instance per project.
     */
    private final Map<List<String>, Provider<Map<String, String>>> resolvedVersionProviders = [:]

    static String createErrorMessage(String missingSetting) {
        return """No '$missingSetting' was specified. Please provide a valid publishing configuration. Example:

grailsPublish {
    websiteUrl = 'https://example.com/myplugin'
    license {
        name = 'Apache-2.0'
    }
    issueTrackerUrl = 'https://github.com/myname/myplugin/issues'
    vcsUrl = 'https://github.com/myname/myplugin'
    title = 'My plugin title'
    desc = 'My plugin description'
    developers = [johndoe: 'John Doe']
}

or

grailsPublish {
    githubSlug = 'foo/bar'
    license {
        name = 'Apache-2.0'
    }
    title = 'My plugin title'
    desc = 'My plugin description'
    developers = [johndoe: 'John Doe']
}

By default snapshotPublishType is set to MAVEN_PUBLISH and releasePublishType is set to NEXUS_PUBLISH.  These can be overridden by setting the associated property to MAVEN_PUBLISH, NEXUS_PUBLISH, NEXUS3_PUBLISH or CENTRAL_PUBLISH.

The credentials and connection url must be specified as a property or an environment variable:

`MAVEN_PUBLISH` (a plain Maven repository, such as Artifactory) Environment Variables are:
    MAVEN_PUBLISH_USERNAME
    MAVEN_PUBLISH_PASSWORD
    MAVEN_PUBLISH_URL

`NEXUS_PUBLISH` (Sonatype Nexus Repository Manager 2 with staging) Environment Variables are:
    NEXUS_PUBLISH_USERNAME
    NEXUS_PUBLISH_PASSWORD
    NEXUS_PUBLISH_URL
    NEXUS_PUBLISH_SNAPSHOT_URL
    NEXUS_PUBLISH_STAGING_PROFILE_ID

`NEXUS3_PUBLISH` (Sonatype Nexus Repository 3 with staging) Environment Variables are:
    NEXUS3_PUBLISH_USERNAME
    NEXUS3_PUBLISH_PASSWORD
    NEXUS3_PUBLISH_URL
    NEXUS3_PUBLISH_STAGING_REPOSITORY
    NEXUS3_PUBLISH_RELEASE_REPOSITORY
    NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY

`CENTRAL_PUBLISH` (the Maven Central Publisher Portal) Environment Variables are:
    CENTRAL_PUBLISH_USERNAME
    CENTRAL_PUBLISH_PASSWORD

Releases are signed. Set SIGNING_SECRET_KEY to an ASCII armored private key, or SIGNING_KEYRING to the path of a keyring file with SIGNING_KEY as the key id, and SIGNING_PASSPHRASE if the key has one. Without either, the local gpg command signs with the key SIGNING_KEY.

Note: properties are read as Gradle properties (the root project's gradle.properties, the Gradle user home, -P or ORG_GRADLE_PROJECT_ environment variables), from the project applying this plugin (its build script, before the plugin is applied), or from a parent project's build script; the last is reported and not available with Isolated Projects.
"""
    }

    /**
     * Finds a property set via `ext` on the given project, a Gradle property, or, failing both, a property set via
     * `ext` on a parent project.
     *
     * The project's own extra properties are checked first, so a value set in its build script overrides a Gradle
     * property, as it does with {@link Project#findProperty}. Parent projects are read explicitly rather than through
     * that method: Gradle 10 removes its implicit lookup of parent project properties, and reading them at all is not
     * allowed with Isolated Projects, so a value found on a parent is reported (builds enabling Isolated Projects have
     * to declare the property on the project itself or as a Gradle property) and parents are not read when Isolated
     * Projects is active.
     *
     * @param quietly log a parent lookup at info instead of warn, for properties every project of a build is expected
     *                to inherit, such as `githubSlug`
     */
    @PackageScope
    Object findProjectProperty(Project project, String name, boolean quietly = false) {
        def extraProperties = project.extensions.extraProperties
        if (extraProperties.has(name)) {
            return extraProperties.get(name)
        }
        Object gradleProperty = project.providers.gradleProperty(name).orNull
        if (gradleProperty != null) {
            return gradleProperty
        }
        if (buildFeatures.isolatedProjects.active.get()) {
            // parent projects cannot be inspected, and such builds never relied on reading them
            return null
        }
        for (Project parent = project.parent; parent != null; parent = parent.parent) {
            if (parent.extensions.extraProperties.has(name)) {
                String message = 'Property `{}` of {} was read from {}. Declare it on the project itself, in its build script ' +
                        'before applying the Grails Publish plugin, or as a Gradle property (gradle.properties, -P{}=..., ' +
                        'ORG_GRADLE_PROJECT_{}): parent project properties cannot be read with Isolated Projects.'
                if (quietly) {
                    LOG.info(message, name, project, parent, name, name)
                } else {
                    LOG.warn(message, name, project, parent, name, name)
                }
                return parent.extensions.extraProperties.get(name)
            }
        }
        null
    }

    /**
     * Whether the project is published as a release: what the environment variable says if it is set, else whether
     * the version of the project, as it is when this is asked, is not a snapshot. A project without a version is
     * not published at all.
     */
    @PackageScope
    boolean isRelease(Project project, String releaseVariable) {
        if (releaseVariable != null) {
            // anything but `true`, a blank value included, is a snapshot
            return Boolean.parseBoolean(releaseVariable.trim())
        }
        checkVersion(project)
        !project.version.toString().endsWith('SNAPSHOT')
    }

    /**
     * Once the project is evaluated its version is final. One that still has none fails the build, whatever decides
     * between a release and a snapshot: nothing is published with the version `unspecified`.
     */
    private void checkVersion(Project project) {
        if (project.version == Project.DEFAULT_VERSION) {
            throw new InvalidUserDataException("Project ${project.name} has an unspecified version: set `version` for the project. " +
                    'The plugin does not publish a project as `unspecified`, and does not take its version from a property such as `projectVersion`.')
        }
    }

    /**
     * A project that is not published may still have publications that other plugins or the build declared. Their
     * publish tasks are skipped, but a skipped task still has what it depends on built first: the jars, the pom, the
     * signatures. A publish task without its publication depends on nothing, so the publication is taken from each of
     * them, for the publications and repositories there are now and those that are added later.
     */
    private void buildNothingToPublish(Project project) {
        final TaskContainer tasks = project.tasks
        final Set<String> detached = [] as Set<String>
        final Closure<Void> detach = {
            // by name and after the task was registered: the plugin registering a publish task sets its publication
            // when the task is created, after anything that is configured for every task of the type
            tasks.withType(AbstractPublishToMaven).names.each { String name ->
                if (detached.add(name)) {
                    tasks.named(name, AbstractPublishToMaven).configure { AbstractPublishToMaven task ->
                        task.publication = null
                    }
                }
            }
            null
        }
        final PublishingExtension publishing = project.extensions.getByType(PublishingExtension)
        // The publish tasks of a publication are registered as the publication and the repositories are added. Listening
        // for the repositories once per publication puts this after the listener that registers those tasks.
        publishing.publications.withType(MavenPublication).all { MavenPublication publication ->
            detach.call()
            publishing.repositories.all { ArtifactRepository repository -> detach.call() }
        }
    }

    /**
     * Sets up how a release is signed. A release is signed in process: that needs no gpg installation and starts no
     * process per file. The gpg command is only used when the build asks for it (GRAILS_PUBLISH_SIGN_WITH_GPG), for
     * keys that cannot be exported, such as those on a hardware token; the plugin never falls back to it on its own.
     * A build that chose how to sign itself (signing { useGpgCmd() } and the like), before or after applying this
     * plugin, is left alone.
     */
    private void configureSigning(Project project, boolean enabled) {
        final ExtraPropertiesExtension extraProperties = project.extensions.extraProperties
        final String signingKeyId = findProjectProperty(project, 'signing.keyId') ?: environmentVariable(project, 'SIGNING_KEY')
        final String signingSecretKey = findProjectProperty(project, SIGNING_SECRET_KEY_PROPERTY) ?: environmentVariable(project, SIGNING_SECRET_KEY_VARIABLE)
        final String signingPassphrase = findProjectProperty(project, 'signing.password') ?: environmentVariable(project, 'SIGNING_PASSPHRASE')
        final String secringFile = findProjectProperty(project, 'signing.secretKeyRingFile') ?: environmentVariable(project, 'SIGNING_KEYRING')
        final boolean inMemorySigning = signingSecretKey
        // not the Elvis operator: a property set to the Boolean false must not fall through to the environment variable
        final Object gpgProperty = findProjectProperty(project, SIGN_WITH_GPG_PROPERTY)
        final Object gpgValue = gpgProperty != null ? gpgProperty : environmentVariable(project, SIGN_WITH_GPG_VARIABLE)
        final boolean gpgRequested = gpgValue != null && gpgValue.toString().trim().equalsIgnoreCase('true')
        final boolean localSigning = !inMemorySigning && !secringFile && gpgRequested
        final boolean noKey = !inMemorySigning && !secringFile && !gpgRequested
        final SigningExtension signing = project.extensions.getByType(SigningExtension)
        final boolean buildConfigured = signing.signatories.getClass() != PgpSignatoryProvider
        boolean gpgKeyMissing = false
        if (!enabled) {
            lifecycleOncePerBuild(project, "Signing is disabled (${SIGN_VARIABLE}=false): the release is published unsigned.")
        } else {
            lifecycleOncePerBuild(project, 'Signing is enabled due to release configuration.')
            if (buildConfigured) {
                LOG.info('The signing configuration of {} is left as the build set it up', project)
            } else if (inMemorySigning) {
                lifecycleOncePerBuild(project, "A signing key (${SIGNING_SECRET_KEY_VARIABLE}) has been specified. Using java to sign.")
                signing.useInMemoryPgpKeys(signingKeyId ?: null, signingSecretKey, signingPassphrase ?: '')
            } else if (noKey) {
                // nothing is set up: the sign tasks fail with what to configure, unless the build sets up signing later
                LOG.info('No signing key (SIGNING_SECRET_KEY) or keyring file (SIGNING_KEYRING) has been specified for {}', project)
            } else if (localSigning) {
                lifecycleOncePerBuild(project, "No signing key (SIGNING_SECRET_KEY) or keyring file (SIGNING_KEYRING) has been specified, and ${SIGN_WITH_GPG_VARIABLE} is set. Using the local gpg command to sign.")
                if (signingKeyId) {
                    extraProperties.set('signing.keyId', signingKeyId)
                    extraProperties.set('signing.gnupg.keyName', signingKeyId)
                }
                // the gpg command is only used for a key that was named
                gpgKeyMissing = !signingKeyId && !findProjectProperty(project, 'signing.gnupg.keyName')
                signing.useGpgCmd()
            } else {
                lifecycleOncePerBuild(project, 'Keyring file has been specified. Using java to sign.')
                if (signingKeyId) {
                    extraProperties.set('signing.keyId', signingKeyId)
                }
                extraProperties.set('signing.secretKeyRingFile', secringFile)
                // Gradle requires the password property to exist; a key without a passphrase has an empty one
                extraProperties.set('signing.password', signingPassphrase ?: '')
            }
        }
        signing.required = enabled
        final boolean keyMissing = gpgKeyMissing
        project.tasks.withType(Sign).configureEach { Sign task ->
            task.onlyIf("signing is not disabled (${SIGN_VARIABLE})") { enabled }
            task.doFirst { Task signTask ->
                // asked when the task runs: by then the build may have chosen its own way of signing
                if (keyMissing || ((Sign) signTask).signatory == null) {
                    throw new InvalidUserDataException('A signing key is required to sign a release. Set SIGNING_SECRET_KEY to an armored private key, ' +
                            'or SIGNING_KEYRING to a keyring file with SIGNING_KEY as the id of the key. To sign with the local gpg command instead, ' +
                            "set ${SIGN_WITH_GPG_VARIABLE}=true with SIGNING_KEY as the id of the key. " +
                            'Set GRAILS_PUBLISH_SIGN=false to publish the release unsigned, or GRAILS_PUBLISH_RELEASE=false to publish a snapshot.')
                }
            }
        }
    }

    /** An environment variable, read through Gradle so that it is tracked as an input of the build's configuration */
    private static String environmentVariable(Project project, String name) {
        project.providers.environmentVariable(name).orNull
    }

    @Override
    void apply(Project project) {
        LOG.info('Applying Grails Publish Gradle Plugin for `{}`...', project.name)
        if (project.extensions.findByName('grailsPublish') == null) {
            project.extensions.create('grailsPublish', GrailsPublishExtension)
        }
        GrailsPublishExtension extension = project.extensions.getByType(GrailsPublishExtension)
        extension.githubSlug.convention(project.provider { findProjectProperty(project, 'githubSlug', true) as String })
        extension.pluginDescriptor.convention(defaultPluginDescriptor(project))

        // Whether the project is published as a release is not decided here but read when a task needs it: from the
        // environment variable if it is set, else from the version the project has by then. A project is free to set
        // its version after applying the plugin.
        // a variable that is set decides, also a blank one (not a release), here and for the upload tasks alike
        final Provider<String> releaseVariable = project.providers.environmentVariable(ENVIRONMENT_VARIABLE_BASED_RELEASE)
        final Provider<Boolean> release = project.provider { isRelease(project, releaseVariable.orNull) }
        if (releaseVariable.present) {
            lifecycleOncePerBuild(project, "Environment Variable `${ENVIRONMENT_VARIABLE_BASED_RELEASE}` detected - using variable instead of project version.")
        }

        // Required for the pom always
        final PluginManager projectPluginManager = project.pluginManager
        projectPluginManager.apply(MavenPublishPlugin)
        orderPublishTasksSharingCoordinates(project)

        // A release is signed. How is set up once the project is evaluated and known to be a release (see
        // configureSigning): a snapshot build, and whatever it signs itself, is left alone.
        final Provider<Boolean> signingEnabled = project.provider {
            // not the Elvis operator: a property set to the Boolean false must not fall through to the environment variable
            Object property = findProjectProperty(project, SIGN_PROPERTY)
            Object value = property != null ? property : environmentVariable(project, SIGN_VARIABLE)
            !(value != null && value.toString().trim().equalsIgnoreCase('false'))
        }
        if (project.pluginManager.hasPlugin(SIGNING_PLUGIN_ID)) {
            LOG.debug('Signing Plugin already applied to project {}', project.name)
        } else {
            projectPluginManager.apply(SigningPlugin)
        }
        // When publications share an artifact, their sign tasks write the same signature file, and Gradle rejects a
        // publish task reading another publication's signature without an ordering, see
        // https://github.com/gradle/gradle/issues/26091. The plugin's own publications no longer share artifacts,
        // but a build can still add one to several publications. This only orders the tasks and adds no work.
        project.tasks.withType(AbstractPublishToMaven).configureEach { AbstractPublishToMaven task ->
            task.mustRunAfter(project.tasks.withType(Sign))
        }

        addInstallTaskAliases(project)
        // registered as soon as the Java plugin is there; it checks when the project is published
        projectPluginManager.withPlugin('java') {
            registerGroovydocValidation(project)
        }

        // The markers the java-gradle-plugin publishes for each plugin get the description of the project too
        final Provider<Map<String, Object>> markerMetadata = project.provider { pluginMarkerMetadata(extension) }
        project.extensions.configure(PublishingExtension) { PublishingExtension publishing ->
            publishing.publications.withType(MavenPublication).configureEach { MavenPublication publication ->
                if (publication.name.endsWith('PluginMarkerMaven')) {
                    publication.pom.withXml(new PluginMarkerPomAction(markerMetadata))
                }
            }
        }

        // Publications are staged in a directory of the build, and uploaded from there by the root project
        final File sharedStagingDirectory = GrailsPublishRootPlugin.sharedStagingDirectory(project)
        final Provider<Directory> stagingDirectory = sharedStagingDirectory != null ?
                project.layout.dir(project.provider { sharedStagingDirectory }) :
                project.layout.buildDirectory.dir('grails-publish/staging')
        project.extensions.configure(PublishingExtension) { PublishingExtension publishing ->
            // every publication is staged here; the uploadPublications tasks ship it
            publishing.repositories.maven { MavenArtifactRepository repository ->
                repository.name = STAGING_REPOSITORY_NAME
                repository.setUrl((Object) stagingDirectory)
            }
        }
        final String stageAllTaskName = "publishAllPublicationsTo${STAGING_REPOSITORY_NAME}Repository"
        final TaskProvider<Task> stage = project.tasks.register(STAGE_TASK) { Task task ->
            task.group = GrailsPublishRootPlugin.TASK_GROUP
            task.description = 'Stages the publications of this project in the build, ready to be uploaded by the uploadPublications task of the root project.'
            task.dependsOn(stageAllTaskName)
        }
        // Whether the project is published is read when the tasks run: a project that is not has nothing published,
        // staged, signed or installed, whichever publications it or other plugins declare
        final Provider<Boolean> projectPublished = extension.enabled
        project.tasks.withType(AbstractPublishToMaven).configureEach { AbstractPublishToMaven task ->
            task.onlyIf('the project is published (grailsPublish.enabled)') { projectPublished.get() }
        }
        if (sharedStagingDirectory == null) {
            // the directory only ever holds what the current build staged; a shared directory is managed by its owner
            TaskProvider<PrepareStagingDirectory> prepareStaging = project.tasks.register(PREPARE_STAGING_TASK, PrepareStagingDirectory) { PrepareStagingDirectory task ->
                task.description = 'Empties the staging directory of this project.'
                task.stagingDirectory.set(stagingDirectory)
                task.published.set(projectPublished)
            }
            final String stagingTaskSuffix = "To${STAGING_REPOSITORY_NAME}Repository"
            project.tasks.withType(PublishToMavenRepository).configureEach { PublishToMavenRepository task ->
                if (task.name.endsWith(stagingTaskSuffix)) {
                    task.dependsOn(prepareStaging)
                }
            }
            // also when there is nothing to stage, so that what an earlier build staged is not uploaded again
            stage.configure { Task task -> task.dependsOn(prepareStaging) }
        }
        if (project.parent == null) {
            // the root project uploads what it staged itself directly
            projectPluginManager.apply(GrailsPublishRootPlugin)
            project.tasks.named(GrailsPublishRootPlugin.UPLOAD_TASK, UploadPublications).configure { UploadPublications task ->
                task.stagedDirectories.from(project.files(stagingDirectory).builtBy(stage))
            }
        } else {
            // other projects offer what they staged to the root project, which resolves it without reaching into them
            project.configurations.create(GrailsPublishRootPlugin.STAGED_ELEMENTS_CONFIGURATION) { Configuration configuration ->
                configuration.description = 'The staged publications of this project'
                configuration.canBeConsumed = true
                configuration.canBeResolved = false
                GrailsPublishRootPlugin.stagedAttributes(project, configuration.attributes)
                configuration.outgoing.artifact(stagingDirectory) { ConfigurablePublishArtifact artifact ->
                    artifact.builtBy(stage)
                    artifact.type = ArtifactTypeDefinition.DIRECTORY_TYPE
                }
            }
            final boolean isolated = buildFeatures.isolatedProjects.active.get()
            if (isolated) {
                // a project cannot apply a plugin to another project: the build applies the root plugin itself
                if (!GrailsPublishRootPlugin.isApplied(project)) {
                    lifecycleOncePerBuild(project, "Isolated Projects is enabled, and the root project does not apply the plugin ${GrailsPublishRootPlugin.PLUGIN_ID}: " +
                            'every project is uploaded on its own, as a release of its own. Apply that plugin in the root project to upload them together.')
                }
            } else {
                // By id first: a build that loads the plugin in more than one class loader (subprojects with their own
                // buildscript classpath) has another class of the root plugin applied already
                if (!project.rootProject.pluginManager.hasPlugin(GrailsPublishRootPlugin.PLUGIN_ID)) {
                    project.rootProject.pluginManager.apply(GrailsPublishRootPlugin)
                }
            }
            // the project can also be published on its own: `:core:publish` uploads this project only
            TaskProvider<UploadPublications> uploadProject = GrailsPublishRootPlugin.registerRemoteTasks(project, project.toString(), !isolated) { UploadPublications task ->
                task.stagedDirectories.from(project.files(stagingDirectory).builtBy(stage))
            }
            project.tasks.named(PublishingPlugin.PUBLISH_LIFECYCLE_TASK_NAME).configure { Task task ->
                task.dependsOn(uploadProject)
            }
            if (sharedStagingDirectory != null) {
                // the shared directory holds what every project, and other builds, staged: it is not this project's alone
                final String sharedPath = sharedStagingDirectory.path
                final String projectPath = project.path
                uploadProject.configure { UploadPublications task ->
                    task.doFirst {
                        throw new InvalidUserDataException("Project ${projectPath} cannot be uploaded on its own: with ${GrailsPublishRootPlugin.STAGING_DIRECTORY_VARIABLE} " +
                                "the projects are staged together in ${sharedPath}, which the root project uploads as one (`uploadPublications` or `publish` " +
                                "of the root project; with Isolated Projects that needs the plugin ${GrailsPublishRootPlugin.PLUGIN_ID}). " +
                                'Run `stagePublications` to only stage this project.')
                    }
                }
            }
            // a project that is not published has nothing of its own to upload, release, drop or report on
            final Provider<Boolean> published = extension.enabled
            project.tasks.withType(AbstractRemotePublishTask).configureEach { AbstractRemotePublishTask task ->
                task.onlyIf('the project is published (grailsPublish.enabled)') { published.get() }
            }
        }

        // reaching into the root project is not possible with Isolated Projects; such builds collect the tasks in their root project
        if (project.parent != null && !buildFeatures.isolatedProjects.active.get()) {
            // by name: for a task the root project has now or gets later, and one this project gets if a test repository is set
            final String testRepositoryTask = 'publishAllPublicationsToTestCaseMavenRepoRepository'
            project.rootProject.tasks.named { String name -> name == testRepositoryTask }.configureEach { Task task ->
                task.dependsOn(project.tasks.named { String name -> name == testRepositoryTask })
            }
        }

        // The one place the plugin waits for the project to be evaluated, for what Gradle offers no lazy API for:
        // creating the publications, choosing how a release is signed (which needs the final version), and adding the
        // sources and javadoc jars without taking the names of tasks the build registers itself.
        project.afterEvaluate {
            final ExtensionContainer extensionContainer = project.extensions

            if (!extension.enabled.get()) {
                // no publication is created, so there is nothing to stage, sign, upload or install
                LOG.info('Project {} is not published: grailsPublish.enabled is false', project.path)
                buildNothingToPublish(project)
                return
            }
            checkVersion(project)
            // The version of the project is final now. Whether it is a release decides one thing that Gradle does not let
            // a plugin leave for later: the publications are only wired to the sign tasks for a release, since that
            // wiring makes Gradle read the components of the publications, which a snapshot build may still change.
            final boolean signedRelease = release.get()
            LOG.info('Project {} will be a {}.', project.name, signedRelease ? 'release' : 'snapshot')
            if (signedRelease) {
                configureSigning(project, signingEnabled.get())
            }
            // The sources and javadoc jars are set up now, not when the Java plugin is applied: a build or another plugin
            // that registers a `sourcesJar` or `javadocJar` task of its own after this plugin was applied keeps it.
            if (project.pluginManager.hasPlugin('java')) {
                configureJavaProject(project)
            }
            validateProjectPublishable(project as Project)

            project.extensions.configure(PublishingExtension) { PublishingExtension pe ->
                final GrailsPublishExtension gpe = extensionContainer.findByType(GrailsPublishExtension)

                pe.repositories { RepositoryHandler repoHandler ->
                    def testRepoPath = gpe.testRepositoryPath.getOrNull()
                    if (testRepoPath) {
                        repoHandler.maven { MavenArtifactRepository repo ->
                            repo.name = 'TestCaseMavenRepo'
                            repo.url = testRepoPath
                        }
                    }
                }

                pe.publications { PublicationContainer publications ->
                    for (AdditionalPublication additional : gpe.additionalPublications) {
                        if (additional.name == gpe.publicationName.get()) {
                            throw new InvalidUserDataException("Additional publication `${additional.name}` conflicts with the primary publication name. Rename one of the publications.")
                        }
                    }

                    List<String> primaryConfigurations = ['compileClasspath', 'runtimeClasspath',
                                                          'testFixturesCompileClasspath', 'testFixturesRuntimeClasspath']
                    Action<MavenPublication> configurePrimaryPublication = { MavenPublication publication ->
                        publication.artifactId = gpe.artifactId.get()
                        publication.groupId = gpe.groupId.get()

                        if (gpe.addComponents.get()) {
                            doAddArtefact(project, publication)
                            addExtraArtifact(project, gpe, publication)

                            configureVersionMapping(project, publication, 'runtimeClasspath')
                        }

                        configurePom(project, gpe, publication, gpe.title, gpe.desc, gpe.pomCustomization, primaryConfigurations)
                    } as Action<MavenPublication>

                    // the java-gradle-plugin creates its pluginMaven publication itself when it is applied before this
                    // plugin, so configure that one instead of failing on the duplicate name
                    String primaryPublicationName = gpe.publicationName.get()
                    MavenPublication existingPublication = isComponentAddedByJavaGradlePlugin(project, primaryPublicationName) ?
                            publications.findByName(primaryPublicationName) as MavenPublication : null
                    if (existingPublication) {
                        configurePrimaryPublication.execute(existingPublication)
                    } else {
                        publications.create(primaryPublicationName, MavenPublication, configurePrimaryPublication)
                    }
                    configureModuleMetadataVersions(project, gpe, primaryPublicationName, primaryConfigurations)

                    for (AdditionalPublication additional : gpe.additionalPublications) {
                        publications.create(additional.name, MavenPublication) { MavenPublication publication ->
                            publication.artifactId = additional.artifactId.get()
                            publication.groupId = gpe.groupId.get()

                            if (gpe.addComponents.get()) {
                                String componentName = additional.componentName.get()
                                def component = project.components.findByName(componentName)
                                if (component == null) {
                                    throw new InvalidUserDataException("Additional publication `${additional.name}` of project `${project.name}` requires a software component named `${componentName}`, but none exists. Create the component (e.g. via SoftwareComponentFactory.adhoc) before the project is evaluated, or set `componentName` to an existing component.")
                                }
                                // Checked when the pom of the publication is about to be generated, which every way of
                                // publishing it needs: reading the component's variants earlier would lock it against
                                // changes the build still makes.
                                String additionalName = additional.name
                                String pomTaskName = "generatePomFileFor${additionalName.capitalize()}Publication"
                                project.tasks.withType(GenerateMavenPom).configureEach { GenerateMavenPom task ->
                                    if (task.name == pomTaskName) {
                                        requireNoDirectoryArtifacts(project, additionalName, component)
                                    }
                                }
                                publication.from(component)
                                attachDocsJars(project, publication, additional)

                                configureVersionMapping(project, publication, additional.runtimeClasspathName.get())
                            }

                            configurePom(project, gpe, publication, additional.title, additional.desc, additional.pomCustomization,
                                    [additional.compileClasspathName.get(), additional.runtimeClasspathName.get()])
                        }
                        configureModuleMetadataVersions(project, gpe, additional.name,
                                [additional.compileClasspathName.get(), additional.runtimeClasspathName.get()])
                    }
                }
            }

            if (signedRelease) {
                // a live collection: every publication is signed, also one added later (a plugin marker)
                extensionContainer.getByType(SigningExtension).sign(project.extensions.getByType(PublishingExtension).publications)
            }
        }
    }

    /**
     * A component built with addVariantsFromConfiguration includes the class and resource directory variants of the
     * configuration unless they are skipped. Maven publishing silently leaves the directories out, publishing variants
     * without files, and signing fails on them, so fail early with a message explaining the fix.
     */
    static void requireNoDirectoryArtifacts(Project project, String publicationName, SoftwareComponent component) {
        if (!(component instanceof SoftwareComponentInternal)) {
            return
        }
        for (SoftwareComponentVariant variant : ((SoftwareComponentInternal) component).usages) {
            PublishArtifact directory = variant.artifacts.find { PublishArtifact artifact -> artifact.type in DIRECTORY_ARTIFACT_TYPES }
            if (directory) {
                throw new InvalidUserDataException("Publication `${publicationName}` of ${project} contains the directory " +
                        "`${project.relativePath(directory.file)}` from variant `${variant.name}` of component `${component.name}`, " +
                        'which cannot be published. When adding variants with addVariantsFromConfiguration, skip the variants ' +
                        "whose artifact type is one of ${DIRECTORY_ARTIFACT_TYPES.join(', ')}, as the java component does.")
            }
        }
    }

    static void cloneDeveloper(MavenPomDeveloper source, MavenPomDeveloper target) {
        source.metaClass.properties.each {
            if(!Modifier.isPublic(it.modifiers)) {
                return
            }

            String propertyName = it.name
            def sourceProperty = it.getProperty(source)
            if(sourceProperty == null || !Provider.isAssignableFrom(sourceProperty.class)) {
                return
            }

            if (!target.hasProperty(propertyName)) {
                return
            }

            def targetProperty = ((GroovyObject)target).getProperty(propertyName)
            switch (sourceProperty) {
                case Property:
                    (targetProperty as Property).set((sourceProperty as Property).orNull)
                    break
                case SetProperty:
                    (targetProperty as SetProperty).addAll((sourceProperty as SetProperty).getOrElse([] as Set))
                    break
                case ListProperty:
                    (targetProperty as ListProperty).addAll((sourceProperty as ListProperty).getOrElse([]))
                    break
                case MapProperty:
                    (targetProperty as MapProperty).putAll((sourceProperty as MapProperty).getOrElse([:]) as Map)
                    break
                default:
                    throw new IllegalStateException("Could not handle type [${targetProperty.class}] for property [${propertyName}]")
            }
        }
    }

    /**
     * Configures the pom metadata shared by every publication (primary and additional) from the
     * extension, with the title, description, and pom customization supplied per publication.
     */
    protected void configurePom(Project project, GrailsPublishExtension gpe, MavenPublication publication,
                                Provider<String> title, Provider<String> desc, Provider<Closure> pomCustomization,
                                List<String> versionResolutionConfigurations) {
        publication.pom { MavenPom pom ->
            pom.name.set(title.get())
            pom.description.set(desc.get())
            pom.url.set(gpe.websiteUrl.get())

            def organization = gpe.organization
            if (organization.name.isPresent() || organization.url.isPresent()) {
                pom.organization { org ->
                    if (organization.name.isPresent()) {
                        org.name.set(organization.name)
                    }
                    if (organization.url.isPresent()) {
                        org.url.set(organization.url)
                    }
                }
            }

            def license = gpe.license
            def concreteLicense = License.LICENSES.get(license?.name)
            if (concreteLicense) {
                pom.licenses { MavenPomLicenseSpec licenses ->
                    licenses.license { MavenPomLicense pomLicense ->
                        pomLicense.name.set(concreteLicense.name)
                        pomLicense.url.set(concreteLicense.url)
                        pomLicense.distribution.set(concreteLicense.distribution)
                    }
                }
            } else if (license?.name && license?.url) {
                pom.licenses { MavenPomLicenseSpec licenses ->
                    licenses.license { MavenPomLicense pomLicense ->
                        pomLicense.name.set(license.name)
                        pomLicense.url.set(license.url)
                        pomLicense.distribution.set(license.distribution)
                    }
                }
            } else {
                // a known license name, or an explicit name + url pair, is required so the
                // published pom always carries a <licenses> section
                throw new InvalidUserDataException(createErrorMessage('license'))
            }

            pom.scm { MavenPomScm scm ->
                scm.url.set(gpe.scmUrl.get())
                scm.connection.set(gpe.scmUrlConnection.get())
                scm.developerConnection.set(gpe.scmUrlConnection.get())
            }

            pom.issueManagement { MavenPomIssueManagement issue ->
                issue.system.set(gpe.issueTrackerName.get())
                issue.url.set(gpe.issueTrackerUrl.get())
            }

            List<MavenPomDeveloper> developers = gpe.developers.getOrElse([])
            if (developers) {
                pom.developers { MavenPomDeveloperSpec devs ->
                    for (MavenPomDeveloper source : developers) {
                        devs.developer { MavenPomDeveloper target ->
                            cloneDeveloper(source, target)
                        }
                    }
                }
            } else {
                throw new InvalidUserDataException(createErrorMessage('developers'))
            }

            // the action runs when the pom is generated, so it is given values and providers only: with the
            // configuration cache, neither the project nor this extension is available then
            boolean javaPlatform = project.extensions.findByType(JavaPlatformExtension) != null
            Provider<Boolean> transitiveDependencies = gpe.transitiveDependencies
            if (overridesProjectDependencyVersions()) {
                // the deprecated hook a subclass overrides is still called, with the project, when the pom is generated
                pom.withXml(new PomXmlAction(pom, javaPlatform, pomCustomization, project.provider { false },
                        project.provider { [:] as Map<String, String> }))
                pom.withXml { XmlProvider xml ->
                    if (transitiveDependencies.get()) {
                        setDependencyVersions(xml.asNode(), project, versionResolutionConfigurations)
                    }
                }
                String pomTaskName = "generatePomFileFor${publication.name.capitalize()}Publication"
                project.tasks.withType(GenerateMavenPom).configureEach { GenerateMavenPom task ->
                    if (task.name == pomTaskName) {
                        task.notCompatibleWithConfigurationCache("${getClass().name} overrides the deprecated setDependencyVersions(Node, Project, List), which reads the project when the pom is generated")
                    }
                }
            } else {
                pom.withXml(new PomXmlAction(pom, javaPlatform, pomCustomization, transitiveDependencies,
                        sharedResolvedVersionsProvider(project, transitiveDependencies, versionResolutionConfigurations)))
            }
        }
    }

    /**
     * Whether a subclass overrides the deprecated {@link #setDependencyVersions(Node, Project, List)}, which the
     * plugin then still calls instead of reading the versions from a provider.
     */
    private boolean overridesProjectDependencyVersions() {
        for (Class<?> type = getClass(); type != null && type != GrailsPublishGradlePlugin; type = type.superclass) {
            if (type.declaredMethods.any { Method method ->
                method.name == 'setDependencyVersions' && method.parameterTypes.toList() == [Node, Project, List]
            }) {
                return true
            }
        }
        false
    }

    /** The provider of the versions resolved by the configurations, shared by the publications using the same ones */
    private Provider<Map<String, String>> sharedResolvedVersionsProvider(Project project, Provider<Boolean> enabled, List<String> configurationNames) {
        List<String> key = new ArrayList<>(configurationNames)
        Provider<Map<String, String>> provider = resolvedVersionProviders.get(key)
        if (provider == null) {
            provider = resolvedVersionsProvider(project, enabled, key)
            resolvedVersionProviders.put(key, provider)
        }
        provider
    }

    /**
     * With the configuration cache, the tasks of a project run in parallel. Publications with the same coordinates
     * publish into the same location of a repository, so their publish tasks run one after the other (in the order of
     * their names): otherwise the files of one publication could end up next to the signatures or checksums of the
     * other.
     */
    protected static void orderPublishTasksSharingCoordinates(Project project) {
        TaskContainer tasks = project.tasks
        tasks.withType(AbstractPublishToMaven).configureEach { AbstractPublishToMaven task ->
            // a live collection, filtered once the task graph is built and the publications are complete
            task.mustRunAfter(tasks.withType(AbstractPublishToMaven).matching({ AbstractPublishToMaven other ->
                other.name < task.name && publishSameTarget(task, other) && sameCoordinates(task.publication, other.publication)
            } as Spec<AbstractPublishToMaven>))
        }
    }

    private static boolean publishSameTarget(AbstractPublishToMaven task, AbstractPublishToMaven other) {
        if (task instanceof PublishToMavenLocal) {
            return other instanceof PublishToMavenLocal
        }
        task instanceof PublishToMavenRepository && other instanceof PublishToMavenRepository &&
                ((PublishToMavenRepository) task).repository?.name == ((PublishToMavenRepository) other).repository?.name
    }

    private static boolean sameCoordinates(MavenPublication publication, MavenPublication other) {
        publication != null && other != null && publication.groupId == other.groupId &&
                publication.artifactId == other.artifactId && publication.version == other.version
    }

    /**
     * Ensure Gradle module metadata includes resolved versions for all dependencies. Without this,
     * dependencies declared without an explicit version (relying on a platform/BOM) are published
     * with no version in the .module file, causing resolution failures for consumers since Gradle
     * prefers .module over .pom.
     */
    protected static void configureVersionMapping(Project project, MavenPublication publication, String runtimeClasspathName) {
        if (!project.extensions.findByType(JavaPlatformExtension)) {
            publication.versionMapping { strategy ->
                strategy.usage('java-api') { variant ->
                    variant.fromResolutionOf(runtimeClasspathName)
                }
                strategy.usage('java-runtime') { variant ->
                    variant.fromResolutionResult()
                }
            }
        }
    }

    /**
     * Creates (or reuses) the sources and javadoc jars for an additional publication's source set
     * and attaches them to the publication with the `sources`/`javadoc` classifiers required by
     * Maven Central. The additional publication's software component must not already contain
     * sources or javadoc variants.
     */
    protected void attachDocsJars(Project project, MavenPublication publication, AdditionalPublication additional) {
        SourceSetContainer sourceSets = findSourceSets(project)
        String sourceSetName = additional.sourceSetName.get()
        SourceSet sourceSet = sourceSets.findByName(sourceSetName)
        if (sourceSet == null) {
            throw new InvalidUserDataException("Additional publication `${additional.name}` of project `${project.name}` requires source set `${sourceSetName}` to build its sources and javadoc jars, but it does not exist. Set `sourceSetName` if the sources live in a differently named source set.")
        }

        TaskContainer tasks = project.tasks

        TaskProvider<Jar> sourcesJarTask
        if (tasks.names.contains(sourceSet.sourcesJarTaskName)) {
            sourcesJarTask = tasks.named(sourceSet.sourcesJarTaskName, Jar)
        } else {
            sourcesJarTask = tasks.register(sourceSet.sourcesJarTaskName, Jar) { Jar jar ->
                configureReproducibleJar(jar)
                jar.group = BUILD_GROUP
                jar.duplicatesStrategy = DuplicatesStrategy.EXCLUDE
                jar.archiveBaseName.set(additional.artifactId)
                jar.archiveClassifier.set('sources')
                jar.from(sourceSet.allSource)
            }
        }
        publication.artifact(sourcesJarTask) { MavenArtifact artifact ->
            artifact.classifier = 'sources'
        }

        TaskProvider<Jar> javadocJarTask
        if (tasks.names.contains(sourceSet.javadocJarTaskName)) {
            javadocJarTask = tasks.named(sourceSet.javadocJarTaskName, Jar)
        } else {
            TaskProvider<? extends Task> docTask = registerDocTask(project, sourceSet)
            javadocJarTask = tasks.register(sourceSet.javadocJarTaskName, Jar) { Jar jar ->
                configureReproducibleJar(jar)
                jar.group = BUILD_GROUP
                jar.archiveBaseName.set(additional.artifactId)
                jar.archiveClassifier.set('javadoc')
                jar.from(docTask)
            }
        }
        publication.artifact(javadocJarTask) { MavenArtifact artifact ->
            artifact.classifier = 'javadoc'
        }
    }

    /**
     * Registers the documentation task backing an additional publication's javadoc jar —
     * groovydoc when the source set has Groovy sources (matching how the primary javadoc jar
     * packages groovydoc), plain javadoc otherwise.
     */
    private TaskProvider<? extends Task> registerDocTask(Project project, SourceSet sourceSet) {
        TaskContainer tasks = project.tasks
        def groovySources = sourceSet.extensions.findByType(GroovySourceDirectorySet)
        if (groovySources != null) {
            String taskName = "${sourceSet.name}Groovydoc"
            if (tasks.names.contains(taskName)) {
                return tasks.named(taskName)
            }
            return tasks.register(taskName, Groovydoc) { Groovydoc groovydoc ->
                groovydoc.source(groovySources)
                // Ensure the java sources are included in the groovydoc, matching the primary javadoc jar
                groovydoc.source(project.files(sourceSet.java.srcDirs))
                groovydoc.classpath = sourceSet.compileClasspath
                groovydoc.destinationDir = project.layout.buildDirectory.dir("docs/${taskName}").get().asFile
            }
        }

        String taskName = sourceSet.javadocTaskName
        if (tasks.names.contains(taskName)) {
            return tasks.named(taskName)
        }
        return tasks.register(taskName, Javadoc) { Javadoc javadoc ->
            javadoc.source = sourceSet.allJava
            javadoc.classpath = sourceSet.compileClasspath.plus(sourceSet.output)
            javadoc.destinationDir = project.layout.buildDirectory.dir("docs/${taskName}").get().asFile
        }
    }

    protected static void configureReproducibleJar(Jar jar) {
        jar.reproducibleFileOrder = true
        jar.preserveFileTimestamps = false
        // to avoid platform specific defaults, set the permissions consistently
        jar.filePermissions { permissions ->
            permissions.unix(0644)
        }
        jar.dirPermissions { permissions ->
            permissions.unix(0755)
        }
    }

    /**
     * Sets the versions of the pom dependencies declared without one from the versions resolved by the named
     * configurations of the project.
     *
     * @deprecated reads the project when the pom is generated, which the configuration cache does not allow; the
     *             plugin itself uses {@link #setDependencyVersions(Node, Provider)}
     */
    @Deprecated
    protected void setDependencyVersions(Node pomNode, Project project, List<String> configurationNames) {
        setDependencyVersions(pomNode, project.provider { resolvedVersions(project, configurationNames) })
    }

    /**
     * Sets the versions of the pom dependencies declared without one.
     *
     * @param resolvedVersions the resolved versions, keyed by `group:name`; only queried when a dependency has no version
     */
    protected static void setDependencyVersions(Node pomNode, Provider<Map<String, String>> resolvedVersions) {
        def mavenPomNamespace = 'http://maven.apache.org/POM/4.0.0'
        def dependenciesQName = new QName(mavenPomNamespace, 'dependencies')
        def dependencyQName = new QName(mavenPomNamespace, 'dependency')
        def versionQName = new QName(mavenPomNamespace, 'version')
        def groupIdQName = new QName(mavenPomNamespace, 'groupId')
        def artifactIdQName = new QName(mavenPomNamespace, 'artifactId')

        NodeList nodes = pomNode.getAt(dependenciesQName) as NodeList
        if (nodes.isEmpty()) {
            return
        }
        NodeList dependencyNodes = (nodes.get(0) as Node).getAt(dependencyQName) as NodeList

        List<Node> dependenciesWithoutVersion = dependencyNodes.findAll { dependencyNode ->
            NodeList versionNodes = (dependencyNode as Node)[versionQName] as NodeList
            return versionNodes.size() == 0 || (versionNodes.first() as Node).text().trim().isEmpty()
        } as List<Node>
        if (dependenciesWithoutVersion.isEmpty()) {
            return
        }
        Map<String, String> versions = resolvedVersions.get()
        for (Node dependencyNode : dependenciesWithoutVersion) {
            def groupId = (dependencyNode[groupIdQName].first() as Node).text()
            def artifactId = (dependencyNode[artifactIdQName].first() as Node).text()

            String managedVersion = versions["${groupId}:${artifactId}" as String]
            if (!managedVersion) {
                throw new InvalidUserDataException("No version found for dependency $groupId:$artifactId.")
            }

            NodeList versionNode = dependencyNode[versionQName]
            if (versionNode) {
                (versionNode.first() as Node).value = managedVersion
            } else {
                dependencyNode.appendNode('version', managedVersion)
            }
        }
    }

    /**
     * `install` is a shortcut for `publishToMavenLocal`. It is added by a rule, when it is asked for and the build has
     * no task of that name, so a build that defines its own `install` task, before or after applying the plugin, keeps
     * it.
     */
    protected void addInstallTaskAliases(Project project) {
        final TaskContainer taskContainer = project.tasks
        taskContainer.addRule('Pattern: install: Publishes to the local Maven repository (publishToMavenLocal).') { String name ->
            if (name == 'install' && !taskContainer.names.contains('install')) {
                // created, not registered: a rule answers a request for the task, which is wanted now
                Task task = taskContainer.create('install')
                task.dependsOn(taskContainer.named('publishToMavenLocal'))
                task.setGroup('publishing')
            }
        }
    }

    protected void registerValidationTask(Project project, String taskName, Closure c) {
        project.pluginManager.withPlugin(MAVEN_PUBLISH_PLUGIN_ID) {
            TaskProvider<? extends Task> publishTask = project.tasks.named('publish')

            TaskProvider validateTask = project.tasks.register(taskName, c)
            publishTask.configure {
                it.dependsOn validateTask
            }
        }
    }

    protected void doAddArtefact(Project project, MavenPublication publication) {
        GrailsPublishExtension gpe = project.extensions.findByType(GrailsPublishExtension)
        if (project.extensions.findByType(JavaPlatformExtension)) {
            if (gpe.additionalPublications) {
                throw new InvalidUserDataException('Additional publications are not supported for BOM publishes.')
            }
            publication.from(project.components.named('javaPlatform').get())

            if (gpe.publishTestSources.get()) {
                throw new InvalidUserDataException('BOM publishes may only contain dependencies.')
            }

            return
        }

        def javaComponent = project.components.named('java').get()
        if (isComponentAddedByJavaGradlePlugin(project, publication.name)) {
            if (gpe.additionalPublications) {
                throw new InvalidUserDataException("Additional publications are not supported for project `${project.name}`, " +
                        "since the java-gradle-plugin adds the java component to its `${publication.name}` publication, and " +
                        'additional publications require this plugin to add a component that links to them.')
            }
            // the java-gradle-plugin adds the java component itself
        } else if (gpe.additionalPublications) {
            if (!(javaComponent instanceof SoftwareComponentInternal)) {
                throw new GradleException("Additional publications require the `java` component to implement SoftwareComponentInternal, but it is a ${javaComponent.class.name}. This Gradle version is not supported for additional publications.")
            }
            // Declare the additional publications' components as children of the primary
            // component so the project's published components form a single tree — the only
            // shape Gradle can resolve a project dependency against when one project publishes
            // multiple coordinates (see GrailsRootSoftwareComponent).
            List<SoftwareComponent> childComponents = gpe.additionalPublications.collect { AdditionalPublication additional ->
                String componentName = additional.componentName.get()
                SoftwareComponent component = project.components.findByName(componentName)
                if (component == null) {
                    throw new InvalidUserDataException("Additional publication `${additional.name}` of project `${project.name}` requires a software component named `${componentName}`, but none exists. Create the component (e.g. via SoftwareComponentFactory.adhoc) before the project is evaluated, or set `componentName` to an existing component.")
                }
                component
            }
            publication.from(new GrailsRootSoftwareComponent((SoftwareComponentInternal) javaComponent, childComponents))
        } else {
            publication.from(javaComponent)
        }

        if (gpe.publishTestSources.get()) {
            publication.artifact(project.tasks.named('testSourcesJar', Jar))
        }
    }

    /**
     * Whether the java-gradle-plugin adds the java component to the publication, which it does for its pluginMaven
     * publication unless its automated publishing is disabled.
     */
    protected static boolean isComponentAddedByJavaGradlePlugin(Project project, String publicationName) {
        GradlePluginDevelopmentExtension gradlePlugin = project.extensions.findByType(GradlePluginDevelopmentExtension)
        publicationName == 'pluginMaven' && gradlePlugin != null && gradlePlugin.automatedPublishing
    }

    /**
     * Logs a message about how the build publishes once per build, not once for every project applying the plugin: in a
     * build publishing many projects, the same lines for each of them bury the rest of its output. A project that
     * publishes differently from the others still logs its own message, once.
     */
    private void lifecycleOncePerBuild(Project project, String message) {
        // Called by name: the service may have been registered with this class from another class loader
        Object log = project.gradle.sharedServices.registerIfAbsent(MESSAGE_LOG_SERVICE, MessageLog) { }.get()
        if (InvokerHelper.invokeMethod(log, 'firstTime', message)) {
            LOG.lifecycle(message)
        }
    }

    /** Remembers the messages already logged in this build; shared by the projects without one reaching into another */
    static abstract class MessageLog implements BuildService<BuildServiceParameters.None> {

        private final Set<String> logged = ConcurrentHashMap.newKeySet()

        boolean firstTime(String message) {
            logged.add(message)
        }
    }

    private static SourceSetContainer findSourceSets(Project project) {
        JavaPluginExtension plugin = project.extensions.getByType(JavaPluginExtension)
        SourceSetContainer sourceSets = plugin?.sourceSets
        return sourceSets
    }

    protected Map<String, String> getDefaultExtraArtifact(Project project) {
        if (project.extensions.findByType(JavaPlatformExtension)) {
            return null
        }

        SourceSetContainer sourceSets = findSourceSets(project)

        def main = sourceSets.named('main').get()
        def groovy = main.getExtensions().findByType(GroovySourceDirectorySet)
        if (!groovy) {
            return null
        }

        def pluginXml = groovy.classesDirectory.get().file('META-INF/grails-plugin.xml').asFile
        pluginXml.exists() ? [
                source    : pluginXml.canonicalPath,
                classifier: getDefaultClassifier(),
                extension : 'xml'
        ] : null
    }

    /**
     * The descriptor the Grails compiler writes while compiling the main Groovy sources of a Grails plugin project.
     * The compiler only writes it when it compiles a (non-abstract) plugin class, i.e. a class named
     * {@code *GrailsPlugin}, so the default is present only when the Grails plugin Gradle plugin is applied and
     * such a Groovy source exists; a project applying the plugin for other reasons (grails-gsp-spring-boot in
     * grails-core, for instance) publishes no descriptor. The provider is derived from the compile task's output
     * directory (not from a mapped task output, which Gradle refuses to query before the task ran) and carries the
     * task as its producer, so publishing builds the descriptor first.
     */
    protected Provider<RegularFile> defaultPluginDescriptor(Project project) {
        project.provider {
            GRAILS_PLUGIN_IDS.any { String id -> project.pluginManager.hasPlugin(id) } &&
                    project.tasks.names.contains(MAIN_GROOVY_COMPILE_TASK) &&
                    hasGrailsPluginClass(project)
        }.flatMap { Boolean grailsPlugin ->
            grailsPlugin ?
                    project.tasks.named(MAIN_GROOVY_COMPILE_TASK, GroovyCompile).flatMap { GroovyCompile compile ->
                        compile.destinationDirectory.file(PLUGIN_DESCRIPTOR_PATH)
                    } :
                    project.provider { (RegularFile) null }
        }
    }

    /** Whether the main Groovy sources declare a plugin descriptor class ({@code *GrailsPlugin.groovy}) */
    private static boolean hasGrailsPluginClass(Project project) {
        JavaPluginExtension java = project.extensions.findByType(JavaPluginExtension)
        SourceSet main = java?.sourceSets?.findByName(SourceSet.MAIN_SOURCE_SET_NAME)
        GroovySourceDirectorySet groovy = main?.extensions?.findByType(GroovySourceDirectorySet)
        groovy != null && !groovy.matching { PatternFilterable pattern -> pattern.include('**/*GrailsPlugin.groovy') }.isEmpty()
    }

    /**
     * Attaches the extra artifact of the primary publication: the configured plugin descriptor, built by whatever
     * produces it, or (for builds that create the descriptor some other way) a descriptor that already exists.
     */
    protected void addExtraArtifact(Project project, GrailsPublishExtension gpe, MavenPublication publication) {
        if (project.extensions.findByType(JavaPlatformExtension)) {
            return
        }
        if (gpe.pluginDescriptor.isPresent()) {
            publishExtraArtifactCopy(project, publication, gpe.pluginDescriptor, 'grails-plugin.xml', getDefaultClassifier(), 'xml')
            return
        }

        Map<String, String> extraArtifact = getDefaultExtraArtifact(project)
        if (extraArtifact) {
            File source = new File(extraArtifact.source)
            publishExtraArtifactCopy(project, publication, source, source.name, extraArtifact.classifier, extraArtifact.extension)
        }
    }

    /**
     * The extra artifact usually lives in a classes directory, such as META-INF/grails-plugin.xml. Publishing it from
     * there would write its signature into that directory, which other tasks read, such as the jar tasks, so publish a
     * copy instead. The source may be a file or a provider carrying the task that produces it.
     */
    private static void publishExtraArtifactCopy(Project project, MavenPublication publication, Object source, String fileName, String classifier, String extension) {
        TaskProvider<Copy> copyTask = project.tasks.register('grailsPublishExtraArtifact', Copy) { Copy copy ->
            copy.from(source, { CopySpec spec ->
                spec.rename { String name -> fileName }
            } as Action<? super CopySpec>)
            copy.into(project.layout.buildDirectory.dir('grails-publish/extra-artifact'))
            // the file is written while building the main classes: grails-plugin.xml by compileGroovy, and
            // grails-core's profile.yml by compileProfile, which its profile plugin adds to `classes`
            copy.dependsOn(project.tasks.named('classes'))
        }
        Provider<File> copied = copyTask.map { Copy copy -> new File(copy.destinationDir, fileName) }
        publication.artifact(copied) { MavenArtifact artifact ->
            artifact.classifier = classifier
            artifact.extension = extension
            artifact.builtBy(copyTask)
        }
    }

    /**
     * Gradle module metadata is generated from version mapping, which resolves every `java-api` variant from the
     * main runtime classpath. Dependencies of other variants that are managed by a platform and absent from that
     * classpath (test fixtures, for example) are therefore written without a version. Fill them in from the same
     * resolved classpaths the pom is completed from.
     */
    protected void configureModuleMetadataVersions(Project project, GrailsPublishExtension gpe, String publicationName, List<String> configurationNames) {
        // the action runs when the module metadata is generated, so it is given values and providers only: with the
        // configuration cache, neither the project nor this extension is available then
        Provider<Boolean> transitiveDependencies = gpe.transitiveDependencies
        Provider<Map<String, String>> resolvedVersions = sharedResolvedVersionsProvider(project, transitiveDependencies, configurationNames)
        project.tasks.withType(GenerateModuleMetadata).configureEach { GenerateModuleMetadata task ->
            if (task.publication.orNull?.name != publicationName) {
                return
            }
            task.doLast(new ModuleMetadataVersionsAction(publicationName, transitiveDependencies, resolvedVersions))
        }
    }

    /**
     * Pretty prints the JSON the way Gradle writes module metadata: two spaces per level (JsonOutput uses four) and
     * a trailing newline, so a rewritten file only differs from an untouched one where a version was added.
     */
    protected static String formatLikeGradle(String json) {
        String pretty = JsonOutput.prettyPrint(json)
        pretty.readLines().collect { String line ->
            int indent = line.length() - line.stripLeading().length()
            (' ' * (indent.intdiv(2))) + line.stripLeading()
        }.join('\n') + '\n'
    }

    /**
     * The versions of the components resolved by the named configurations, keyed by `group:name`. Nothing is resolved
     * until the provider is queried, and nothing at all while `transitiveDependencies` is disabled; the configurations
     * are resolved once, however often the provider is queried. A task action reads the versions through this provider
     * instead of the project: with the configuration cache, the provider is evaluated when the cache entry is stored,
     * and a build reusing the entry reads the stored versions. A dependency that cannot be resolved fails the query,
     * and so the storing of the entry, rather than leaving its version out.
     */
    protected static Provider<Map<String, String>> resolvedVersionsProvider(Project project, Provider<Boolean> enabled, List<String> configurationNames) {
        ConfigurationContainer configurations = project.configurations
        List<String> names = new ArrayList<>(configurationNames)
        AtomicReference<Map<String, String>> resolved = new AtomicReference<>()
        project.provider {
            if (!enabled.get()) {
                return [:] as Map<String, String>
            }
            Map<String, String> versions = resolved.get()
            if (versions == null) {
                versions = resolvedVersions(configurations, names)
                resolved.compareAndSet(null, versions)
            }
            versions
        }
    }

    /** The versions of the components resolved by the named configurations, keyed by `group:name` */
    protected static Map<String, String> resolvedVersions(Project project, List<String> configurationNames) {
        resolvedVersions(project.configurations, configurationNames)
    }

    /**
     * The versions of the components resolved by the named configurations, keyed by `group:name`; for a module
     * resolved by more than one of them, the version of the configuration listed first. Configurations that do not
     * exist are skipped, and a dependency that cannot be resolved fails, as resolving the configuration's artifacts
     * would.
     */
    protected static Map<String, String> resolvedVersions(ConfigurationContainer configurations, List<String> configurationNames) {
        Map<String, String> versions = [:]
        for (String configurationName : configurationNames) {
            Configuration configuration = configurations.findByName(configurationName)
            if (configuration != null) {
                collectResolvedVersions(configuration, configuration.incoming.resolutionResult.rootComponent.get(), versions)
            }
        }
        versions
    }

    /**
     * Adds the version of every component the root component depends on, directly or transitively, and fails on the
     * dependencies that could not be resolved
     */
    private static void collectResolvedVersions(Configuration configuration, ResolvedComponentResult root, Map<String, String> versions) {
        Set<ResolvedComponentResult> visited = [] as Set<ResolvedComponentResult>
        List<UnresolvedDependencyResult> unresolved = []
        Deque<ResolvedComponentResult> pending = new ArrayDeque<>()
        pending.add(root)
        while (!pending.isEmpty()) {
            ResolvedComponentResult component = pending.poll()
            for (DependencyResult dependency : component.dependencies) {
                if (dependency instanceof UnresolvedDependencyResult) {
                    unresolved << (UnresolvedDependencyResult) dependency
                    continue
                }
                if (!(dependency instanceof ResolvedDependencyResult)) {
                    continue
                }
                ResolvedComponentResult selected = ((ResolvedDependencyResult) dependency).selected
                if (!visited.add(selected)) {
                    continue
                }
                ModuleVersionIdentifier id = selected.moduleVersion
                if (id != null) {
                    versions.putIfAbsent("${id.group}:${id.name}" as String, id.version)
                }
                pending.add(selected)
            }
        }
        if (unresolved) {
            String dependencies = unresolved.collect { UnresolvedDependencyResult dependency ->
                "${dependency.attempted.displayName}: ${dependency.failure.message}"
            }.unique().join('\n  - ')
            throw new GradleException("Could not resolve the versions to publish from ${configuration}:\n  - ${dependencies}",
                    unresolved.first().failure)
        }
    }

    protected String getDefaultClassifier() {
        'plugin'
    }

    protected validateProjectPublishable(Project project) {
        def javaPlugin = project.extensions.findByType(JavaPluginExtension)
        def javaPlatform = project.extensions.findByType(JavaPlatformExtension)

        if (!javaPlugin && !javaPlatform) {
            throw new InvalidUserCodeException('Grails Publish Plugin requires the Java Platform or Java Plugin to be applied to the project.')
        }
    }

    /** What the pom of a Gradle plugin marker is completed with: the description of the project, as plain values */
    private static Map<String, Object> pluginMarkerMetadata(GrailsPublishExtension gpe) {
        License license = gpe.license
        License known = License.LICENSES.get(license?.name)
        License effective = known ?: (license?.name && license?.url ? license : null)
        [
                name               : gpe.title.orNull,
                description        : gpe.desc.orNull,
                url                : gpe.websiteUrl.orNull,
                licenseName        : effective?.name,
                licenseUrl         : effective?.url,
                licenseDistribution: effective?.distribution,
                scmUrl             : gpe.scmUrl.orNull,
                scmConnection      : gpe.scmUrlConnection.orNull,
                developers         : gpe.developers.getOrElse([]).collect { MavenPomDeveloper developer ->
                    [id: developer.id.orNull, name: developer.name.orNull] as Map<String, String>
                },
        ] as Map<String, Object>
    }

    /**
     * Sets a Java project up for publishing, once the project is evaluated: the sources and javadoc jars (those the
     * build registered itself are kept), the groovydoc in place of the javadoc, and the jar of the test classes.
     */
    protected void configureJavaProject(Project project) {
        project.extensions.configure(JavaPluginExtension) {
            it.withJavadocJar()
            it.withSourcesJar()
        }

        final TaskContainer tasks = project.tasks
        // Read when the tasks run: a project that is not published does not build its documentation and sources jars
        // for publishing, and is not held to what publishing requires
        final Provider<Boolean> published = project.extensions.getByType(GrailsPublishExtension).enabled
        tasks.named('javadoc').configure {
            if (tasks.names.contains('groovydoc')) {
                LOG.info('Configuring javadocJar task for project {} to include groovydoc', project.name)
                it.enabled = false
            }
        }

        tasks.named('javadocJar', Jar).configure { Jar jar ->
            configureReproducibleJar(jar)

            Groovydoc groovyDocTask = tasks.findByName('groovydoc') as Groovydoc
            if (groovyDocTask) {
                jar.dependsOn(groovyDocTask)

                // Ensure the java source set is included in the groovydoc source set
                SourceSetContainer sourceSets = project.extensions.getByType(SourceSetContainer)
                groovyDocTask.source(project.files(sourceSets.named('main').get().java.srcDirs))

                // Read the destination lazily so the jar follows a `groovydoc.destinationDir` that is
                // retargeted after this block has configured the jar
                Provider<File> groovyDocDir = project.provider { groovyDocTask.destinationDir }
                ConfigurableFileCollection groovyDocFiles = project.files(groovyDocDir)
                jar.from(groovyDocFiles)

                // The `javadoc` task's output is wired into this jar by `withJavadocJar()` - either the
                // call above, or one the consumer made in their own build script before applying this
                // plugin - and that wiring cannot be removed afterwards. Keeping the standard tasks in
                // place is deliberate, since it is what lets the rest of Gradle depend on them; only the
                // jar's content is swapped for the groovydoc. But `javadoc` is disabled above, and a
                // disabled task never cleans its output directory, so anything an earlier build left in
                // `build/docs/javadoc` would still be packaged next to the groovydoc - shipping stale
                // pages, and failing the jar outright for consumers that set `DuplicatesStrategy.FAIL`.
                //
                // A javadoc task that does not run has nothing to contribute, so its contribution is
                // dropped and the groovydoc replaces it outright. What is dropped is the javadoc tree's
                // own view of a file, not every file that happens to sit under its destination: within
                // that tree an element's path is its path below `javadoc.destinationDir`, whereas the
                // groovydoc `from()` above presents its files at its own root. Comparing the two is what
                // keeps this exact even when one destination contains the other - excluding by location
                // alone would either take the groovydoc down with the javadoc and leave an empty jar, or
                // package it twice. Read lazily, because `javadoc` is disabled after this block has
                // configured the jar.
                TaskProvider<Task> javadocTask = tasks.named('javadoc')
                Provider<Boolean> javadocRuns = project.provider { javadocTask.get().enabled }
                Provider<File> javadocDir = project.provider {
                    Task task = javadocTask.get()
                    task instanceof Javadoc ? ((Javadoc) task).destinationDir : null
                }
                jar.exclude { FileTreeElement element ->
                    if (javadocRuns.get()) {
                        return false
                    }
                    File javadocDestination = javadocDir.orNull
                    if (javadocDestination == null) {
                        return false
                    }
                    Path javadocRoot = javadocDestination.absoluteFile.toPath().normalize()
                    Path candidate = element.file.absoluteFile.toPath().normalize()
                    return candidate == javadocRoot.resolve(element.relativePath.pathString)
                }
            }
        }

        tasks.named('sourcesJar', Jar).configure { Jar jar ->
            SourceSetContainer sourceSets = GrailsPublishGradlePlugin.findSourceSets(project)
            configureReproducibleJar(jar)
            jar.duplicatesStrategy = DuplicatesStrategy.EXCLUDE

            // don't only include main, but any source set — except source sets that are
            // published separately by an additional publication with their own sources jar
            // Collected when the jar is built, not when this task happens to be configured: an eager
            // `tasks.withType(Jar) { }` earlier in a build script must not miss source sets or additional
            // publications declared after it.
            GrailsPublishExtension gpe = project.extensions.getByType(GrailsPublishExtension)
            // The source directories of the source sets an additional publication publishes with its own sources jar,
            // read when the jar is built
            Provider<Set<File>> separatelyPublished = project.provider {
                Set<String> names = gpe.additionalPublications.collect { it.sourceSetName.get() } as Set<String>
                sourceSets.matching { SourceSet sourceSet -> sourceSet.name in names }
                        .collectMany { SourceSet sourceSet -> sourceSet.allSource.srcDirs } as Set<File>
            }
            // Every source set, also one declared later. The source directory sets themselves are added: the main one
            // is there already (withSourcesJar), and the jar takes a tree it is given twice once.
            sourceSets.all { SourceSet sourceSet ->
                jar.from(sourceSet.allSource)
            }
            jar.exclude { FileTreeElement element ->
                java.nio.file.Path file = element.file.toPath()
                separatelyPublished.get().any { File directory -> file.startsWith(directory.toPath()) }
            }
        }

        project.tasks.register('testSourcesJar', Jar).configure { Jar jar ->
            // capture the provider at configuration time, the project is not available to onlyIf with the configuration cache
            Provider<Boolean> publishTestSources = project.extensions.getByType(GrailsPublishExtension).publishTestSources
            // (A check for the jar having nothing to package used to follow; it never held, since the source of a jar
            // always includes its manifest, and the publication carries the jar whenever the test sources are published.)
            jar.onlyIf('the test sources are published (grailsPublish.publishTestSources)') { published.get() && publishTestSources.get() }
            configureReproducibleJar(jar)
            SourceSetContainer sourceSets = GrailsPublishGradlePlugin.findSourceSets(project)
            def testSourceSet = sourceSets.named('test').get()
            // The test output, and with it the tasks compiling the tests, is only an input while the jar is published.
            // A skipped task still runs its dependencies, so a build depending on every Jar task of the project (as
            // grails-core does for its checksums) would otherwise compile the tests of every project just to skip this
            // jar. The output carries the tasks that build it, so no explicit dependency on testClasses is declared.
            FileCollection noTestOutput = project.objects.fileCollection()
            jar.from(publishTestSources.map { Boolean publish -> publish ? testSourceSet.output : noTestOutput })
            jar.archiveClassifier.set('tests')
            jar.group = BUILD_GROUP
        }
    }

    /** A project that documents itself with groovydoc must not have it disabled when it is published */
    private void registerGroovydocValidation(Project project) {
        final Provider<Boolean> published = project.extensions.getByType(GrailsPublishExtension).enabled
        registerValidationTask(project, 'grailsPublishValidation') { Task task ->
            // checked when the project is published, not whenever the build is configured
            Provider<Boolean> groovydocDisabled = project.provider {
                Task groovyDocTask = project.tasks.findByName('groovydoc')
                groovyDocTask != null && !groovyDocTask.enabled
            }
            task.onlyIf('the project is published (grailsPublish.enabled)') { published.get() }
            task.doLast {
                if (groovydocDisabled.get()) {
                    throw new InvalidUserDataException('Groovydoc task is disabled. Please enable it to ensure javadoc can be published correctly with the Grails Publish Plugin.')
                }
            }
        }
    }

    /**
     * Completes the generated pom: removes the dependencyManagement section (unless the project is a platform),
     * applies the pom customization, and fills in the versions of dependencies declared without one.
     *
     * The action is part of the state of the pom generation task, so it only holds values and providers, which keeps
     * it compatible with the configuration cache. The versions are read from a provider, which the configuration
     * cache evaluates when it stores the task.
     */
    @PackageScope
    static class PomXmlAction implements Action<XmlProvider> {

        private final MavenPom pom
        private final boolean javaPlatform
        private final Provider<Closure> pomCustomization
        private final Provider<Boolean> transitiveDependencies
        private final Provider<Map<String, String>> resolvedVersions

        PomXmlAction(MavenPom pom, boolean javaPlatform, Provider<Closure> pomCustomization,
                     Provider<Boolean> transitiveDependencies, Provider<Map<String, String>> resolvedVersions) {
            this.pom = pom
            this.javaPlatform = javaPlatform
            this.pomCustomization = pomCustomization
            this.transitiveDependencies = transitiveDependencies
            this.resolvedVersions = resolvedVersions
        }

        @Override
        void execute(XmlProvider xml) {
            Node pomNode = xml.asNode()

            if (!javaPlatform) {
                // Spring boot dependency management plugin will add the dependencyManagement section,
                // we do not want to publish this information as we will determine the specific versions
                // and set them instead
                NodeList dependencyManagement = (NodeList) pomNode.get('dependencyManagement')
                if (dependencyManagement) {
                    dependencyManagement.replaceNode {}
                }
            }

            if (pomCustomization.isPresent()) {
                Closure customization = pomCustomization.get()
                customization.delegate = pom
                customization.resolveStrategy = Closure.DELEGATE_FIRST
                customization.call(xml)
            }

            // fill in the versions of dependencies declared without one, as the Spring dependency management plugin
            // and platforms leave them, see https://github.com/gradle/gradle/issues/23030
            if (transitiveDependencies.get()) {
                setDependencyVersions(pomNode, resolvedVersions)
            }
        }
    }

    /**
     * Fills in the versions the Gradle module metadata is missing, see
     * {@link #configureModuleMetadataVersions(Project, GrailsPublishExtension, String, List)}.
     *
     * The action is part of the state of the module metadata task, so it only holds values and providers, which keeps
     * it compatible with the configuration cache. The versions are read from a provider, which the configuration
     * cache evaluates when it stores the task.
     */
    @PackageScope
    static class ModuleMetadataVersionsAction implements Action<Task> {

        private final String publicationName
        private final Provider<Boolean> transitiveDependencies
        private final Provider<Map<String, String>> resolvedVersions

        ModuleMetadataVersionsAction(String publicationName, Provider<Boolean> transitiveDependencies,
                                     Provider<Map<String, String>> resolvedVersions) {
            this.publicationName = publicationName
            this.transitiveDependencies = transitiveDependencies
            this.resolvedVersions = resolvedVersions
        }

        @Override
        void execute(Task task) {
            if (!transitiveDependencies.get()) {
                return
            }
            File moduleFile = ((GenerateModuleMetadata) task).outputFile.get().asFile
            Map module = new JsonSlurper().parse(moduleFile, 'UTF-8') as Map
            boolean changed = setModuleDependencyVersions(module, publicationName, resolvedVersions)
            if (changed) {
                moduleFile.setText(formatLikeGradle(JsonOutput.toJson(module)), 'UTF-8')
            }
        }
    }

    /**
     * Sets the version of the dependencies of the Gradle module metadata that are declared without one, keeping any
     * other constraint of their version, such as `rejects`.
     *
     * @param resolvedVersions the resolved versions, keyed by `group:name`; only queried when a dependency has no version
     * @return whether a version was set
     */
    protected static boolean setModuleDependencyVersions(Map module, String publicationName, Provider<Map<String, String>> resolvedVersions) {
        Map<String, String> versions = null
        boolean changed = false
        for (Map variant : (module.variants ?: []) as List<Map>) {
            for (Map dependency : (variant.dependencies ?: []) as List<Map>) {
                Map version = dependency.version as Map
                if (version?.requires || version?.strictly || version?.prefers) {
                    continue
                }
                if (versions == null) {
                    versions = resolvedVersions.get()
                }
                String resolved = versions["${dependency.group}:${dependency.module}" as String]
                if (!resolved) {
                    throw new InvalidUserDataException("No version found for dependency ${dependency.group}:${dependency.module} of variant ${variant.name} in the module metadata of publication ${publicationName}.")
                }
                Map<String, Object> constraints = [requires: (Object) resolved]
                version?.each { Object key, Object value ->
                    if (key != 'requires') {
                        constraints.put(key as String, value)
                    }
                }
                dependency.version = constraints
                changed = true
            }
        }
        changed
    }
}
