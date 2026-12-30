<!--
SPDX-License-Identifier: Apache-2.0

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
-->

Apache Grails - Gradle Plugin - Grails Publish
========

Grails Publish is a Gradle plugin for publishing open source to Maven repositories: Artifactory and other plain Maven
repositories, Sonatype Nexus Repository 2 and 3 with their staging workflows, and Maven Central. A project that applies
it is published with its jar, a sources jar, a javadoc jar (generated from the groovydoc for projects that apply the
`groovy` plugin, and from the javadoc otherwise), a complete pom and, for a release, a signature for every file.

The plugin builds on Gradle's own `maven-publish` and `signing` plugins and talks to the repositories itself; it needs
no other plugin. It requires Gradle 9, and works with the configuration cache and with Isolated Projects.

Quick Start
---

**1. Apply the plugin** to every project that is published, in that project's build script:

```groovy
plugins {
    id 'java-library' // or 'groovy', or 'java-platform' for a BOM
    id 'org.apache.grails.gradle.grails-publish' version "$latestVersion"
}
```

The plugin is published to Maven Central, so the `plugins` block needs `mavenCentral()` among the
`pluginManagement { repositories { } }` of `settings.gradle`. Or, without the `plugins` block:

```groovy
buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath "org.apache.grails.gradle:grails-publish:$latestVersion"
    }
}

apply plugin: 'org.apache.grails.gradle.grails-publish'
```

In a multi-project build, apply it to each project that is published and to no other; the root project needs nothing
(see [The Root Plugin](#the-root-plugin)).

**2. Describe the project.** This is what goes into the pom:

```groovy
group = 'org.example'
version = '1.0.0-SNAPSHOT'

grailsPublish {
    githubSlug = 'myname/myplugin'
    license {
        name = 'Apache-2.0'
    }
    title = 'My plugin title'
    desc = 'My plugin description'
    developers = [janedoe: 'Jane Doe']
}
```

The project needs a `version`: one ending in `SNAPSHOT` is published as a snapshot, any other as a release.

**3. Say where to publish**, with environment variables (or Gradle properties). Nothing is published anywhere by
default. For a snapshot to a plain Maven repository, such as Artifactory:

```shell
export MAVEN_PUBLISH_URL=https://repo.example.org/snapshots
export MAVEN_PUBLISH_USERNAME=... MAVEN_PUBLISH_PASSWORD=...
./gradlew publish
```

**4. Publish a release.** A release is signed, uploaded, and then left for you to check before it becomes public. For
a Nexus 2 staging server, which is the default for releases:

```shell
export NEXUS_PUBLISH_URL=https://repository.apache.org/service/local/
export NEXUS_PUBLISH_USERNAME=... NEXUS_PUBLISH_PASSWORD=...
export SIGNING_SECRET_KEY="$(gpg --armor --export-secret-keys <key id>)" SIGNING_PASSPHRASE=...

./gradlew publish               # signs, uploads, closes the staging repository; nothing is public yet
./gradlew publicationStatus     # reports where the release stands
./gradlew releasePublications   # makes it public; this cannot be undone
# or, instead of releasing it:
./gradlew dropPublications      # discards it
```

Other targets work the same way with their own variables: set the property `releasePublishType` to `MAVEN_PUBLISH`,
`NEXUS3_PUBLISH` or `CENTRAL_PUBLISH` (see [Where to Publish](#where-to-publish)).

**To try a build without publishing anywhere**, `./gradlew publishToMavenLocal` publishes to `~/.m2`, and
`MAVEN_PUBLISH_URL` also accepts a directory.

Examples
---
The [examples](examples/README.md) directory contains standalone Gradle projects for every supported project shape
(single and multi-project builds, BOMs, Grails plugins, Gradle plugins, companion artifacts, test fixtures, Kotlin DSL,
a subclassed plugin, and the layout of the grails-core build) together with a matrix of every publishing target
(snapshot and release; Maven repositories, Nexus 2, Nexus 3 and Maven Central; every way of signing;
`publishToMavenLocal`). The functional tests of this repository run all of them against local repository endpoints,
so they always reflect what the plugin supports.

How Publishing Works
---

Publishing happens in two steps, so that the projects of a build never need to know about each other:

1. **Stage.** Every project that applies the plugin publishes its publications, signed if it is a release, into a
   directory of its own build directory (`build/grails-publish/staging`), using Gradle's `maven-publish` plugin. Which
   projects of a build are published is decided in those projects: a project is published if it applies the plugin.
2. **Upload.** The root project collects what was staged and uploads it, several files at a time, to the repository
   the build is configured for. Nothing else is uploaded: projects that do not apply the plugin are left out.

| Task | Where | What it does |
|------|-------|--------------|
| `publishToMavenLocal`, `install` | every publishing project | Publishes to the local Maven repository (`~/.m2`). No remote repository, credentials or network are involved. |
| `stagePublications` | every publishing project | Stages the publications of the project. Nothing leaves the machine. |
| `uploadPublications` | root project, and every publishing project | Stages and uploads. A snapshot, or a release to a plain Maven repository, is published once this is done. A release to Nexus staging or Maven Central is left closed or validated, **not released**, so it can be verified first. |
| `publish` | root project, and every publishing project | Gradle's publish task: the same as `uploadPublications`. |
| `releasePublications` | root project, and every publishing project | Makes an uploaded release public: releases the Nexus 2 staging repository, moves the tagged components in Nexus 3, or publishes the Maven Central deployment. This cannot be undone. |
| `dropPublications` | root project, and every publishing project | Discards an uploaded release that was not released. |
| `publicationStatus` | root project, and every publishing project | Reports the state of the uploaded release on the remote side. |

A build is published as a whole or project by project:

- `./gradlew publish` (or `uploadPublications`) publishes every publishing project of the build together: one upload
  by the root project, and for a release one staging repository, tag or deployment for all of them. The tasks of the
  projects are skipped, since the root project covers them.
- `./gradlew :core:publish` publishes that project on its own, as a release of its own, without building or
  uploading any other project. It is then released, dropped or reported on with the tasks of that project
  (`:core:releasePublications` and so on).

### The Root Plugin

There are two plugin ids, and almost every build only ever writes the first:

| Plugin id | Applied to | What it does |
|-----------|------------|--------------|
| `org.apache.grails.gradle.grails-publish` | every project that is published | Creates the publication, the sources and javadoc jars, the pom and the signatures, and stages them. |
| `org.apache.grails.gradle.grails-publish-root` | the root project, **automatically** | Gives the root project the tasks that act on the build as a whole: `uploadPublications`, `releasePublications`, `dropPublications`, `publicationStatus`, and a `publish` that uploads every publishing project together. |

The first project that applies `org.apache.grails.gradle.grails-publish` applies the root plugin to the root project.
The root project does not apply or configure anything itself, does not have to be published, and needs no `version`
or `group`.

**The one build that applies the root plugin itself** is a build with Gradle's
[Isolated Projects](https://docs.gradle.org/current/userguide/isolated_projects.html) enabled. There, a project is not
allowed to apply a plugin to another project, so the root build script does it:

```groovy
// root build.gradle, only with Isolated Projects enabled
plugins {
    id 'org.apache.grails.gradle.grails-publish-root'
}
```

That is why the [multi-project-isolated](examples/multi-project-isolated) example applies it, and why no other
example does. An Isolated Projects build that leaves it out still publishes, but each project is then uploaded on its
own, as a release of its own, and the build says so.

`releasePublications`, `dropPublications` and `publicationStatus` act on the release the last `uploadPublications` of
the same project uploaded, which is recorded in `build/grails-publish/publish-state.json` of that project (the root
project for a build published as a whole). A build
without that record, such as another CI job, names the release with the environment variable
`GRAILS_PUBLISH_DEPLOYMENT_ID` (or the property `grailsPublishDeploymentId`): the Nexus 2 staging repository id, the
Nexus 3 tag, or the Maven Central deployment id, each of which `uploadPublications` logs.

A build that applies the plugin to all of its projects by convention keeps a project out with
`grailsPublish { enabled = false }`: that project has no publication, is not staged, uploaded or installed, and needs
none of the other settings. Publications that the build or another plugin declares for such a project are not
published either, and nothing is built for them.

The plugin is meant for publishing open source, which is published with its sources and its documentation. A sources
or javadoc jar that has nothing in it fails the upload, to any target, before anything is sent. A project that has
neither, such as one that only declares dependencies, disables its `sourcesJar` and `javadocJar` tasks, which takes
the two jars out of its publication. (Maven Central requires both next to every jar, so `CENTRAL_PUBLISH` refuses a
release of such a project.)

The plugin never chooses a location to publish to: a build that has not configured the URL of its target fails before
anything is uploaded. The one exception is `CENTRAL_PUBLISH`, whose target is Maven Central by definition.

Plugin Configuration
---

### Project Metadata

The `grailsPublish` extension describes the project for its pom. Any of these forms works:

Example Configuration:

    grailsPublish {
        websiteUrl = 'http://foo.com/myplugin'
        license {
            name = 'Apache-2.0'
        }
        issueTrackerUrl = 'https://github.com/myname/myplugin/issues'
        vcsUrl = 'https://github.com/myname/myplugin'
        title = 'My plugin title'
        desc = 'My plugin description'
        developers = [janedoe: 'Jane Doe', johndoe: 'John Doe']
    }

or

    grailsPublish {
        githubSlug = 'foo/bar'
        license {
            name = 'Apache-2.0'
        }
        title = 'My plugin title'
        desc = 'My plugin description'
        developers = [janedoe: 'Jane Doe', johndoe: 'John Doe']
        organization {
            name = 'My Company'
            url = 'http://mycompany.com'
        }
    }

or

    grailsPublish {
        githubSlug = 'foo/bar'
        license {
            name = 'Apache-2.0'
        }
        title = 'My plugin title'
        desc = 'My plugin description'
        developer {
            id = 'janedoe'
            name = 'Jane Doe'
        }
        developer {
            id = 'johndoe'
            name = 'John Doe'
        }
        organization {
            name = 'My Company'
            url = 'http://mycompany.com'
        }
    }

    

### Where to Publish

By default, this plugin will publish to the specified `MAVEN_PUBLISH` instance for snapshots, and `NEXUS_PUBLISH` for
releases. To change the snapshot publish behavior, set the property `snapshotPublishType`; to change the release
publish behavior, set the property `releasePublishType`. Each takes one of:

| Type | Repository | A release is |
|------|------------|--------------|
| `MAVEN_PUBLISH` | A plain Maven repository: Artifactory, Nexus Repository 3 without staging, a directory | published once uploaded |
| `NEXUS_PUBLISH` | Sonatype Nexus Repository Manager 2 with staging, such as `repository.apache.org` | uploaded into a new staging repository, which is closed; then released or dropped |
| `NEXUS3_PUBLISH` | Sonatype Nexus Repository 3 with staging (licensed editions) | uploaded into a staging repository and tagged; then moved to the release repository, or deleted |
| `CENTRAL_PUBLISH` | The Maven Central Publisher Portal | uploaded as one deployment, which is validated; then published or dropped |

Snapshots are uploaded as plain files to the snapshot repository of the chosen type.

The credentials and connection url must be specified as a project property or an environment variable.

Project properties are read from:

- the root project's `gradle.properties`, the one in the Gradle user home, `-P` or `ORG_GRADLE_PROJECT_` environment
  variables
- the project applying the plugin: its own `gradle.properties`, or `ext` in its build script before the plugin is applied

- a parent project's `ext`, as a fallback: Gradle 10 removes the implicit lookup of parent project properties that
  used to find these, so the plugin reads them explicitly and reports it (at warn level, or info for
  `githubSlug`, which every project of a build is expected to inherit). With Isolated Projects enabled, parent
  projects cannot be read at all, so such builds must declare the properties on the project itself or as Gradle
  properties.

A property, from any of these, takes precedence over the matching environment variable.

The settings of the repository are read by the root project: from `ext` in its build script, Gradle properties, or
environment variables.

`MAVEN_PUBLISH` Environment Variables are:

    MAVEN_PUBLISH_USERNAME
    MAVEN_PUBLISH_PASSWORD
    MAVEN_PUBLISH_URL

`MAVEN_PUBLISH_URL` is an `https` URL, a `file:` URL, or the path of a directory. The credentials can also be given as
the Gradle properties `mavenUsername` and `mavenPassword`; a repository that needs none is published to without any.
The `md5` and `sha1` checksums are uploaded.

`NEXUS_PUBLISH` (Nexus Repository Manager 2) Environment Variables are:

    NEXUS_PUBLISH_USERNAME
    NEXUS_PUBLISH_PASSWORD
    NEXUS_PUBLISH_URL                  the staging API, ending in /service/local/
    NEXUS_PUBLISH_SNAPSHOT_URL         the snapshot repository, for snapshots
    NEXUS_PUBLISH_STAGING_PROFILE_ID   optional: found by the group ids being published if not set
    NEXUS_PUBLISH_DESCRIPTION          optional: the description of the staging repository
    NEXUS_PUBLISH_SHA2_CHECKSUMS       optional: `false` leaves out the sha256 and sha512 checksums

`NEXUS3_PUBLISH` (Nexus Repository 3) Environment Variables are:

    NEXUS3_PUBLISH_USERNAME
    NEXUS3_PUBLISH_PASSWORD
    NEXUS3_PUBLISH_URL                 the root of the Nexus server
    NEXUS3_PUBLISH_STAGING_REPOSITORY  the hosted repository a release is uploaded into
    NEXUS3_PUBLISH_RELEASE_REPOSITORY  the hosted repository a release is moved to by releasePublications
    NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY the hosted repository for snapshots
    NEXUS3_PUBLISH_TAG                 optional: the tag of the release; made of the build name, version and time if not set

`dropPublications` only ever deletes from the staging repository: a release that was moved to the release repository
is not touched.

`CENTRAL_PUBLISH` (Maven Central) Environment Variables are:

    CENTRAL_PUBLISH_USERNAME           the name of a Maven Central user token
    CENTRAL_PUBLISH_PASSWORD           the password of the token
    CENTRAL_PUBLISH_DESCRIPTION        optional: the name of the deployment
    CENTRAL_PUBLISH_URL                optional: another server implementing the Publisher API, instead of https://central.sonatype.com
    CENTRAL_PUBLISH_SNAPSHOT_URL       optional: another snapshot repository, instead of the one of Maven Central
    CENTRAL_PUBLISH_PUBLISHING_TYPE    optional: USER_MANAGED (the default) or AUTOMATIC

With `USER_MANAGED`, a deployment is published by `releasePublications`, and can be dropped with `dropPublications`
until then. With `AUTOMATIC`, Maven Central publishes it as soon as it is validated, and it cannot be dropped. A
release published to Maven Central is permanent. Maven Central only accepts signed releases, so an unsigned one is
refused before it is uploaded.

Each variable has a matching property, the name in camel case with `Publish` after the type: `mavenPublishUrl`,
`nexusPublishStagingProfileId`, `nexus3PublishTag`, `centralPublishUsername`. Credentials given as Gradle properties
or environment variables are read when a task runs, and are not stored in the configuration cache.

### Release or Snapshot

By default, a `release` or `snapshot` build is determined by the `project.version`. To override this behavior, use the environment variable `GRAILS_PUBLISH_RELEASE` with a boolean value to indicate if the build is a `release` or `snapshot`.

The plugin decides this once the project is evaluated, from the version the project has then: a project is free to
set `version` after applying the plugin. A version ending in `SNAPSHOT` is a snapshot. When
`GRAILS_PUBLISH_RELEASE` is set, it decides: `true` is a release, and anything else, a blank value included, is a
snapshot.

A published project that still has no version by then fails the build, also when `GRAILS_PUBLISH_RELEASE` is set:
nothing is published with the version `unspecified`. The plugin does not take the version from a property such as
`projectVersion`; the build sets it (`version = projectVersion`).

### Release Signing

`release` builds are signed by this build, in the build's own process. The plugin signs with the first of these that
is configured:

| | Configuration | Signs with |
|-|---------------|------------|
| 1 | `SIGNING_SECRET_KEY` (or the property `signing.secretKey`): an ASCII armored private key, as `gpg --armor --export-secret-keys <key id>` prints it | Java, in the build's own process |
| 2 | `SIGNING_KEYRING` (or `signing.secretKeyRingFile`): the path of a keyring file, with the key id in `SIGNING_KEY` (or `signing.keyId`) | Java, in the build's own process |
| 3 | `GRAILS_PUBLISH_SIGN_WITH_GPG=true` (or the property `grailsPublishSignWithGpg`), with the key id in `SIGNING_KEY` | the local `gpg` command, one process per file |

`SIGNING_PASSPHRASE` (or `signing.password`) is the passphrase of the key for 1 and 2; a key without a passphrase
needs none: leave the variable unset. `SIGNING_KEY` is optional for 1, where it selects a subkey.

Signing in process needs no `gpg` installation and is faster, since no process is started for every file. The `gpg`
command is never chosen by the plugin: a build asks for it, for a key that cannot be given to the build, such as a
key on a hardware token. A release with none of the three configured fails when it is signed, with these options
listed.

A keyring file can be created with `gpg --keyring secring.gpg --export-secret-keys > ./secring.gpg`. For CI
environments, it is often stored in base64 format as a secret and decoded at runtime into a local file. The key id can
be found with `gpg --list-keys --keyid-format short | grep -Eo '[A-F0-9]{8}' | head -n 1`.

Other cases:

- **An unsigned release.** Set `GRAILS_PUBLISH_SIGN=false` (or the property `grailsPublishSign`). Maven Central does
  not accept unsigned releases.
- **A build with its own signing configuration.** A build that chooses its signatory itself, for example with
  `signing { useInMemoryPgpKeys(...) }` or `signing { useGpgCmd() }`, is left as it is; the plugin still signs every
  publication of a release with it.
- **Snapshots** are never signed.

### Tuning Uploads

Uploads can be tuned with these, as environment variables or the properties `grailsPublishParallelUploads`,
`grailsPublishUploadAttempts`, `grailsPublishRequestTimeoutSeconds` and `grailsPublishTransitionTimeoutSeconds`:

    GRAILS_PUBLISH_PARALLEL_UPLOADS            files uploaded at the same time (default 4)
    GRAILS_PUBLISH_UPLOAD_ATTEMPTS             attempts per request before giving up (default 4)
    GRAILS_PUBLISH_REQUEST_TIMEOUT_SECONDS     time allowed for one request (default 600)
    GRAILS_PUBLISH_TRANSITION_TIMEOUT_SECONDS  time to wait for a repository to close, validate or release (default 1800)

An upload to a Nexus 2 staging repository that fails half way continues in the same staging repository when
`uploadPublications` is run again, uploading only what is missing. A staging repository does not allow replacing a
file: one that changed since it was uploaded fails the upload, and the release is dropped and uploaded again.

### Releasing Several Builds Together

Several builds can release together, as the builds of grails-core do, by staging into one directory: set
`GRAILS_PUBLISH_STAGING_DIRECTORY` (or the property `grailsPublishStagingDirectory`) to the same directory in each,
run `stagePublications` in all but the last, and `publish` in the last, which uploads everything in the directory.
The plugin does not empty a directory given this way. What is in it is uploaded as one by the root project: a single
project (`:core:publish`) cannot be uploaded on its own from a shared directory.

### Grails Plugin Descriptors

A Grails plugin project publishes its `META-INF/grails-plugin.xml` descriptor as an extra artifact with the `plugin`
classifier (`<artifactId>-<version>-plugin.xml`). The Grails compiler writes the descriptor while compiling the main
Groovy sources (when it compiles a `*GrailsPlugin` class), so when the Grails plugin Gradle plugin
(`org.apache.grails.gradle.grails-plugin`) is applied and such a class exists, the artifact is wired to
`compileGroovy` and is published from a clean checkout. A build that produces the descriptor
some other way can point the plugin at it, with a provider that carries the producing task:

```groovy
grailsPublish {
    pluginDescriptor = tasks.named('compileGroovy', GroovyCompile).flatMap {
        it.destinationDirectory.file('META-INF/grails-plugin.xml')
    }
}
```

Without either, a descriptor that already exists in the compiled classes when the project is configured is still
published.

### Gradle Plugin Projects

The `java-gradle-plugin` creates its own `pluginMaven` publication from the `java` component, plus a marker publication
for each plugin. When it is applied, and its `automatedPublishing` isn't disabled, `publicationName` defaults to
`pluginMaven`, so this plugin configures that publication instead of creating a second one with the same artifacts, and
leaves adding the `java` component to the `java-gradle-plugin`. Everything else, such as the test sources jar and the
pom, is still added. The plugins can be applied in either order.

Additional publications are not supported in this setup, since they need this plugin to add a component that links to
them.

### Additional Publications

A project can publish companion artifacts under their own Maven coordinates — for example a `-cli`
artifact built from a dedicated `cli` source set — alongside the primary publication. Each additional
publication has its own pom & Gradle module metadata, so its dependency graph stays off the primary
artifact entirely, and it is signed and staged exactly like the primary publication. Sources and
javadoc (groovydoc for Groovy source sets) jars are created automatically from the publication's
source set, as required by Maven Central.

The build must supply a software component holding the variants to publish. The typical setup uses a
[feature variant](https://docs.gradle.org/current/userguide/feature_variants.html) whose configurations
are exposed through an [adhoc component](https://docs.gradle.org/current/userguide/publishing_customization.html#sec:publishing-custom-components)
and skipped from the default `java` component:

```groovy
sourceSets {
    cli
}

java {
    registerFeature('cli') {
        usingSourceSet(sourceSets.cli)
        capability(project.group.toString(), "${project.name}-cli", project.version.toString())
    }
}

// keep the cli variants out of the primary publication
components.java.withVariantsFromConfiguration(configurations.cliApiElements) { skip() }
components.java.withVariantsFromConfiguration(configurations.cliRuntimeElements) { skip() }

// expose the cli variants as their own component named `cli`
// (requires a small plugin class to inject SoftwareComponentFactory — see
// examples/additional-publication)
// cliComponent.addVariantsFromConfiguration(configurations.cliApiElements) {
//     if (isDirectoryVariant(it)) { it.skip() } else { it.mapToMavenScope('compile') }
// }
// cliComponent.addVariantsFromConfiguration(configurations.cliRuntimeElements) {
//     if (isDirectoryVariant(it)) { it.skip() } else { it.mapToMavenScope('runtime') }
// }

grailsPublish {
    // ... primary configuration ...

    additionalPublication('cli') {
        // all optional — the defaults derive from the publication name:
        artifactId = "${project.name}-cli"   // the published coordinate
        componentName = 'cli'                // the software component to publish
        sourceSetName = 'cli'                // used for the sources & javadoc jars
        desc = 'The cli companion artifact'  // defaults to the primary description
    }
}
```

A feature's configurations also carry variants for its compiled class and resource directories. The
`java` component leaves those out, but an adhoc component includes them unless they are skipped, as
`isDirectoryVariant` does in the example project by checking for the artifact types
`ArtifactTypeDefinition.JVM_CLASS_DIRECTORY` and `ArtifactTypeDefinition.JVM_RESOURCES_DIRECTORY`. A directory cannot be
published or signed, so the plugin fails the build when an additional publication's component contains one.

Because one project now publishes multiple coordinates, the plugin publishes the primary component as
the root of a component tree with each additional publication's component as a child (the same model
Kotlin Multiplatform uses). The primary Gradle module metadata therefore lists the additional
variants as `available-at` redirects to their own coordinates; those variants carry the feature's
capability, so consumers that do not explicitly request the capability are unaffected. This component
tree is also what allows Gradle to resolve a project dependency (including a self dependency such as
`cliApi project(path)`) on a project with multiple publications.

### Configuration Cache

The plugin is compatible with the [configuration cache](https://docs.gradle.org/current/userguide/configuration_cache.html),
publishing included. The versions written into the pom and the Gradle module metadata for dependencies declared without
one (when `transitiveDependencies` is enabled, the default) are resolved when the configuration cache entry is stored,
and a build reusing the entry publishes them without resolving the configurations again.

The `pomCustomization` closure is stored with the task generating the pom, so it must only use its `XmlProvider`
argument and the pom it is delegated to, not the project or other state of the build script. Read any other value it
needs into a local variable beforehand, as the [bom](examples/bom/build.gradle) example does.

With the configuration cache, the tasks of a project run in parallel. Publications with the same coordinates publish to
the same location, so the plugin publishes them one after the other, to each repository.

A dependency that cannot be resolved while the versions are resolved fails the build, and with the configuration cache
storing the entry, so a temporary repository failure is never stored in an entry.

Uploading, releasing and dropping are compatible with the configuration cache as well.

Some builds still cannot store a configuration cache entry, because of the plugins this one works with:

- The Spring dependency management plugin (`io.spring.dependency-management`) adds a pom customization referencing the
  project to every Maven publication, even with `generatedPomCustomization` disabled. A build applying it has to
  publish with `--no-configuration-cache`, or manage its versions with Gradle platforms instead.

Upgrading from 1.x
---

Version 2 no longer wraps the Nexus publish plugin (`io.github.gradle-nexus.publish-plugin`), so its tasks and its
`nexusPublishing { }` extension are gone. A build that applied or configured that plugin itself removes that code:
the settings it passed are read from the same `NEXUS_PUBLISH_*` environment variables as before. The root project no
longer needs a `version` or `group` for publishing.

| 1.x | 2.x |
|-----|-----|
| `publishToSonatype`, `publish<Publication>PublicationToSonatypeRepository` | `publish` (or `uploadPublications`), which also closes the staging repository |
| `initializeSonatypeStagingRepository`, `findSonatypeStagingRepository`, `retrieveSonatypeStagingProfile` | not needed: the staging repository is created by the upload, and later builds find it by the record of that upload or by `GRAILS_PUBLISH_DEPLOYMENT_ID` |
| `closeSonatypeStagingRepository` | part of `publish` / `uploadPublications` |
| `releaseSonatypeStagingRepository`, `closeAndReleaseSonatypeStagingRepository` | `releasePublications` |
| dropping a staging repository with `curl` or in the Nexus UI | `dropPublications` |
| `publishMavenPublicationToMavenRepository`, `publishAllPublicationsToMavenRepository` | `publish` (or `uploadPublications`); the publications are staged by `publish<Publication>PublicationToGrailsStagingRepository` |
| several builds finding one staging repository by `NEXUS_PUBLISH_DESCRIPTION` | the builds stage into one `GRAILS_PUBLISH_STAGING_DIRECTORY`, and the last one uploads |

Other changes:

- A release to Nexus that is published with `publish` is closed by it. Releasing is always a separate task.
- `NEXUS_PUBLISH_URL` and, for snapshots, `NEXUS_PUBLISH_SNAPSHOT_URL` have no default: the plugin never chooses a
  location to publish to.
- Publishing to Maven Central through its compatibility service for the old staging API
  (`https://ossrh-staging-api.central.sonatype.com/service/local/` as `NEXUS_PUBLISH_URL`) keeps working with
  `NEXUS_PUBLISH`. `CENTRAL_PUBLISH` uses the Publisher API of Maven Central directly instead, which can drop a
  deployment reliably; switching is a change of `releasePublishType` and of the variable names of the credentials.
- `MAVEN_PUBLISH_URL` is an `https` URL (or `http`, see below), a `file:` URL or a directory. The other transports of
  Gradle's own repositories (`s3://`, `gcs://`, `sftp://`) are not supported.
- A release is signed in process from `SIGNING_SECRET_KEY` or `SIGNING_KEYRING`; a key without a passphrase works
  with both. The `gpg` command is no longer used when neither is set: a build that signs with it sets
  `GRAILS_PUBLISH_SIGN_WITH_GPG=true` next to `SIGNING_KEY`.
- A published project needs a `version` of its own. The `projectVersion` property is no longer read by the plugin, and
  nothing is published with the version `unspecified`.
- A sources or javadoc jar with nothing in it fails the upload.
- An additional publication whose component contains class or resource directories fails when the project is
  published, no longer whenever it is built.
- The plugin requires Gradle 9.

Development Setup
---
If obtaining the source from the source distribution and you intend to build from source, you also need to download and install Gradle and use it to execute the bootstrap step so the correct version of Gradle is used. This command will bootstrap gradle: 

```shell
gradle -p gradle-bootstrap
```

Building
---
Building runs the functional tests, which require Docker (as the grails-core build does): one of them releases an
example project from inside a container to prove signing with the `gpg` command in an isolated environment. No other
tool is needed on the machine; keys and certificates are generated by the tests themselves. To build this project,
execute the following command:

```shell
./gradlew clean build
```

Publishing Locally
---
This project can be published to your local Maven repository by running:

```shell
./gradlew publishToMavenLocal
```

Publishing This Plugin
---
This repository publishes the plugin with the plugin itself. A project cannot apply the plugin it builds, so this
takes two builds:

- The plugin project (`plugin/`) creates its publications with Gradle's `maven-publish` plugin, signs them for a
  release with the `signing` plugin, and only stages them, in `build/staging`.
- The build in `release/` includes this build, which makes Gradle build the plugin from the sources of the checkout,
  and applies `org.apache.grails.gradle.grails-publish-root`. Its tasks upload, release and drop what was staged.

```shell
./gradlew -p release publish               # stages, then uploads; a release is left closed in the staging repository
./gradlew -p release publicationStatus
./gradlew -p release releasePublications   # or dropPublications
```

The release build takes the same settings as any build using the plugin: `GRAILS_PUBLISH_RELEASE`, the
`MAVEN_PUBLISH_*` variables for a snapshot and the `NEXUS_PUBLISH_*` variables for a release. A release is signed in
process with the armored private key in `SIGNING_SECRET_KEY`; `SIGNING_PASSPHRASE` is only set for a key that has
one. No other plugin is involved in publishing.

Grails Publish Release Verification
---

To verify a staged release of `Grails Publish` is reproducible, you can use a containerized environment such as docker to run in an environment equivalent to GitHub actions. First, ensure the gradle wrapper is downloaded by running:

```shell
gradle -p gradle-bootstrap
```

Then, run the container that matches the CI environment:

```shell
docker build -t grails:testing -f etc/bin/Dockerfile . && docker run -it --rm -v $(pwd):/home/groovy/project -p 8080:8080 grails:testing bash
```

Once in an environment with similar settings to the CI environment, you can run the following commands to verify a release:

```shell
cd grails-verify
verify.sh v0.0.1 .
```
