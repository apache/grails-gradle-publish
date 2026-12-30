<!--
 Licensed to the Apache Software Foundation (ASF) under one
 or more contributor license agreements.  See the NOTICE file
 distributed with this work for additional information
 regarding copyright ownership.  The ASF licenses this file
 to you under the Apache License, Version 2.0 (the
 "License"); you may not use this file except in compliance
 with the License.  You may obtain a copy of the License at

   https://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing,
 software distributed under the License is distributed on an
 "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 KIND, either express or implied.  See the License for the
 specific language governing permissions and limitations
 under the License.
-->

Grails Publish - Example Projects
=================================

Each directory is a complete, standalone Gradle project that publishes with the Grails Publish plugin. They
document what the plugin supports, and the functional tests of this repository run every one of them
(`plugin/src/functionalTest/groovy/org/apache/grails/gradle/publish/examples`), so they are guaranteed to work with
the plugin at the same commit.

Running an example
------------------

The examples resolve the plugin from the local Maven repository, so publish it there first, from the root of
this repository:

```shell
./gradlew publishToMavenLocal
```

`grailsPublishVersion` in each example's `gradle.properties` must match the version that was published. Then run
any example with the wrapper of this repository, for instance a snapshot publish to a directory:

```shell
cd examples/simple-library
GRAILS_PUBLISH_RELEASE=false MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

or a signed release, staged and released on Nexus:

```shell
cd examples/simple-library
export NEXUS_PUBLISH_URL=https://repository.apache.org/service/local/
export NEXUS_PUBLISH_USERNAME=... NEXUS_PUBLISH_PASSWORD=... NEXUS_PUBLISH_STAGING_PROFILE_ID=...
export SIGNING_KEY=... SIGNING_KEYRING=/path/to/secring.gpg SIGNING_PASSPHRASE=...
../../gradlew -PprojectVersion=1.2.3 publish
# the staging repository is now closed and can be verified; then either
../../gradlew -PprojectVersion=1.2.3 releasePublications
# or
../../gradlew -PprojectVersion=1.2.3 dropPublications
```

Every example accepts the same environment variables and project properties as any build using the plugin; see the
[plugin configuration](../README.md#plugin-configuration) section of the main README.

Project shapes
--------------

| Example                                                          | Demonstrates                                                                                                                                                                                     |
|------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| [simple-library](simple-library)                                 | A Groovy and Java library: jar, sources jar, javadoc jar (built from the groovydoc), pom and Gradle module metadata. Used for every publishing target below. Shows how to disable signing.    |
| [java-library](java-library)                                     | A Java only project; the javadoc jar is built by the `javadoc` task.                                                                                                                             |
| [kotlin-dsl](kotlin-dsl)                                         | Configuring the plugin from a `build.gradle.kts` build script (`setLicense`, `developer { }`, `organization { }`).                                                                               |
| [multi-project-root-configured](multi-project-root-configured)   | The plugin applied and configured for every subproject from a `subprojects { }` block of the root build script; project dependencies; the `testRepositoryPath` repository and its aggregate task. |
| [multi-project-per-subproject](multi-project-per-subproject)     | Each subproject applying the plugin in its own `plugins { }` block: which projects are published is decided in those projects. The root project applies and configures nothing.              |
| [multi-project-isolated](multi-project-isolated)                 | The same with Gradle's Isolated Projects enabled, which is the only kind of build whose root project applies `org.apache.grails.gradle.grails-publish-root` itself (every other build gets it automatically); a subproject that does not apply the plugin is not published.     |
| [multi-project-grails-core-layout](multi-project-grails-core-layout) | The layout of the grails-core build: the root applies the plugin to allow-listed subprojects before their own build scripts run; a shared convention script configures the extension; a Groovy module with `java-test-fixtures`, a BOM constraining the sibling modules (versions rewritten to Maven properties), a dependency-only starter (which disables its sources and javadoc jars, so they are not published), a Gradle plugin; a root aggregate task for the test repository; and a standalone `consumer/` build resolving everything that was published. |
| [extended-plugin](extended-plugin)                               | A subclass of the plugin overriding `getDefaultExtraArtifact` / `getDefaultClassifier` to publish an extra `-profile.yml` artifact, the way the Grails profile publishing plugin does.          |
| [bom](bom)                                                       | A `java-platform` bill of materials: a pom only publication that keeps its `dependencyManagement` section, with a `pomCustomization`.                                                            |
| [grails-plugin](grails-plugin)                                   | A project with a `META-INF/grails-plugin.xml` descriptor, published as the extra `-plugin.xml` artifact (classifier `plugin`).                                                                    |
| [additional-publication](additional-publication)                 | A `cli` companion artifact published under its own coordinate from a feature variant, with its own dependency graph, sources and javadoc.                                                       |
| [managed-dependency-versions](managed-dependency-versions)       | Versionless dependencies managed by a Gradle platform and by the Spring dependency management plugin; the pom and module metadata carry the resolved versions, `dependencyManagement` is removed. |
| [custom-pom](custom-pom)                                         | Overridden `groupId`, `artifactId` and `publicationName`; explicit urls instead of a `githubSlug`; a custom license; the full `developer { }` model; `organization`; `pomCustomization`.          |
| [test-sources](test-sources)                                     | `publishTestSources = true`: the compiled test classes are published as a `-tests.jar`.                                                                                                          |
| [gradle-plugin](gradle-plugin)                                   | A Gradle plugin (`java-gradle-plugin`) whose `pluginMaven` publication is completed by the plugin, in either application order.                                                               |

Publishing targets
------------------

All of these are exercised by the functional tests (`PublishTargetsSpec`, `CentralPublishSpec`, `Nexus3PublishSpec`,
`SigningScenariosSpec`, `MultiProjectPublishSpec`, `IsolatedProjectsSpec`) against local repository endpoints: real
HTTP servers (over TLS) implementing the Nexus 2 staging API, the Nexus 3 staging API and the Maven Central Publisher
API. The signed ones verify the signatures with the key the test generated.

| Build state                       | Target                                  | How                                                                                                              | Result                                                                                       |
|-----------------------------------|-----------------------------------------|------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------|
| snapshot (`-SNAPSHOT` version)    | Maven repository (default)              | `MAVEN_PUBLISH_URL` (a directory, or https with `MAVEN_PUBLISH_USERNAME` / `MAVEN_PUBLISH_PASSWORD`); `./gradlew publish` | timestamped snapshot artifacts, unsigned; the versions already in the repository stay listed |
| snapshot                          | Nexus 2 snapshot repository             | `-PsnapshotPublishType=NEXUS_PUBLISH`, `NEXUS_PUBLISH_*`; `./gradlew publish`                                    | uploaded to `NEXUS_PUBLISH_SNAPSHOT_URL`, no staging repository                              |
| snapshot                          | Nexus 3 snapshot repository             | `-PsnapshotPublishType=NEXUS3_PUBLISH`, `NEXUS3_PUBLISH_*`; `./gradlew publish`                                  | uploaded to `NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY`, untagged                                   |
| snapshot                          | Maven Central snapshot repository       | `-PsnapshotPublishType=CENTRAL_PUBLISH`, `CENTRAL_PUBLISH_*`; `./gradlew publish`                                | uploaded as plain files                                                                      |
| release                           | Nexus 2 staging repository (default)    | `NEXUS_PUBLISH_*`, `SIGNING_*`; `./gradlew publish`                                                              | a staging repository described by `NEXUS_PUBLISH_DESCRIPTION`, signed artifacts, closed      |
| release, later                    | Nexus 2 staging repository              | `./gradlew releasePublications`, `dropPublications` or `publicationStatus`                                      | the closed staging repository is released, dropped or reported on                            |
| release                           | Nexus 3 staging                         | `-PreleasePublishType=NEXUS3_PUBLISH`, `NEXUS3_PUBLISH_*`, `SIGNING_*`; `./gradlew publish`                      | signed artifacts in the staging repository, tagged                                           |
| release, later                    | Nexus 3 staging                         | `./gradlew releasePublications` or `dropPublications`                                                           | everything with the tag is moved to the release repository, or deleted from staging          |
| release                           | Maven Central                           | `-PreleasePublishType=CENTRAL_PUBLISH`, `CENTRAL_PUBLISH_*`, `SIGNING_*`; `./gradlew publish`                    | one signed bundle, validated by Maven Central, not published                                 |
| release, later                    | Maven Central                           | `./gradlew releasePublications` or `dropPublications`                                                           | the deployment is published (permanently), or dropped                                        |
| release, from another CI job      | any of the three                        | `GRAILS_PUBLISH_DEPLOYMENT_ID` set to the staging repository id, tag or deployment id                           | released or dropped without the record of the upload                                         |
| release, several builds           | one staging repository or deployment    | every build sets the same `GRAILS_PUBLISH_STAGING_DIRECTORY`; all but the last run `stagePublications`, the last `publish` | all modules are uploaded together (grails-core, grails-gradle and grails-forge release this way) |
| release                           | Maven repository                        | `-PreleasePublishType=MAVEN_PUBLISH`, `MAVEN_PUBLISH_URL`, `SIGNING_*`; `./gradlew publish`                      | signed release artifacts with `.asc` signatures                                              |
| release, unsigned                 | Maven repository, Nexus                 | `GRAILS_PUBLISH_SIGN=false`, or the `Sign` tasks disabled (see `simple-library/build.gradle`)                    | unsigned release artifacts; Maven Central refuses them before the upload                     |
| release, no signing key           | any                                     | no `SIGNING_*` set                                                                                               | the build fails before publishing: `A signing key is required to sign a release`             |
| release forced by the environment | Maven repository                        | `GRAILS_PUBLISH_RELEASE=true` with a `-SNAPSHOT` version                                                         | the snapshot version is published signed                                                     |
| snapshot forced by the environment| Maven repository                        | `GRAILS_PUBLISH_RELEASE=false` with a release version                                                            | the release version is published unsigned                                                    |
| any                               | local Maven repository (`~/.m2`)        | `./gradlew publishToMavenLocal` or its alias `./gradlew install`                                                 | artifacts in the local repository; no remote repository is involved                          |
| release, signing disabled         | local Maven repository                  | `publishToMavenLocal` with the `Sign` tasks disabled                                                             | the reproducible build check of grails-core: a release version, published locally, unsigned |
| release, in a clean container     | Nexus 2 staging repository, signed by `gpg` | `GRAILS_PUBLISH_SIGN_WITH_GPG=true` and `SIGNING_KEY`, the key in the gpg keyring. `ContainerizedReleaseSpec`: a Gradle + gpg image (built with Testcontainers) imports a throwaway key and runs the release | the gpg command path in an isolated environment                                              |

Signing (see `SigningScenariosSpec`): an armored key in `SIGNING_SECRET_KEY`, with or without a passphrase and key id;
a keyring file in `SIGNING_KEYRING`, with or without a passphrase; the `gpg` command; `GRAILS_PUBLISH_SIGN=false`; and
a build configuring its own signatory.

The tests run no external commands on the machine: keys and the TLS certificate are generated in process, and the
only gpg involved runs inside the container of `ContainerizedReleaseSpec`. Docker is therefore required to run the
functional tests, as it is for the grails-core build.

Things to know
--------------

- **Signing** applies to releases only. Release artifacts are signed in process with the key in
  `SIGNING_SECRET_KEY`, or else the keyring file in `SIGNING_KEYRING`. The local `gpg` command is only used when the
  build asks for it with `GRAILS_PUBLISH_SIGN_WITH_GPG=true`.
- **Multi-project builds.** A project is published if it applies the plugin, wherever that happens: in its own build
  script, or from a `subprojects { }` block of the root. The root project needs no plugin, version or group for
  publishing; the first project applying the plugin gives it the tasks that upload, release and drop, by applying
  the plugin `org.apache.grails.gradle.grails-publish-root` to it. Do not copy that id into a root build script: only
  a build with Isolated Projects enabled, where a project may not apply a plugin to another, writes it itself (the
  `multi-project-isolated` example).
- **All or one.** `./gradlew publish` uploads every publishing project of the build together, as one release;
  `./gradlew :core:publish` publishes that project on its own, and `:core:releasePublications` or
  `:core:dropPublications` then act on that release.
- **Gradle plugins.** The plugin completes the `pluginMaven` publication of `java-gradle-plugin` on its own, in either
  application order (`gradle-plugin/build.gradle`).
- **Additional publications.** The jar of a feature variant carries the source set name as its classifier; publish it
  unclassified so the companion coordinate has a primary jar for Maven consumers (`additional-publication/build.gradle`).
- **Grails plugin descriptors.** With the Grails plugin Gradle plugin applied, the `-plugin.xml` artifact is built by
  `compileGroovy` and published from a clean checkout. A build producing the descriptor itself sets
  `grailsPublish.pluginDescriptor` (`grails-plugin/build.gradle`).
- **Kotlin DSL.** `license { }` and `developers = [:]` are Groovy closures and map based shorthands; from Kotlin use
  `setLicense("Apache-2.0")` (or `license.name`/`license.url`), `developer { }` and `organization { }`.
- **Applying from the root.** The root build script can apply the plugin to subprojects (as grails-core does), or
  each subproject can apply it itself; the build publishes the same either way, and the functional tests run the
  grails-core layout both ways. No subproject has a version when the root applies the plugin, which is fine: the
  plugin reads the version once the subproject is evaluated, and fails if it has none by then. A `gradle/*.gradle` script plugin cannot import `GrailsPublishExtension` (classes from a
  `plugins { }` block are not visible to script plugins), so configure the extension by name:
  `extensions.configure('grailsPublish') { it... }`, or use a binary convention plugin.
- **Dependency-only projects.** A sources or javadoc jar with nothing in it fails the upload, whatever the target: a
  project is published with its sources and its documentation. A project that has neither, such as a starter that
  only declares dependencies, disables its `sourcesJar` and `javadocJar` tasks, which takes the two jars out of the
  publication. Maven Central requires both next to every jar, so such a project cannot be released to Maven Central
  directly: that release is refused before it is uploaded, with every missing file listed.
- **Test fixtures.** A `java-test-fixtures` project publishes its fixtures as the `<artifactId>-test-fixtures`
  capability variant. Versions of fixture-only dependencies are resolved from the test fixtures classpaths, in the
  pom and in the Gradle module metadata.
- **Repositories.** The test endpoints are served over TLS with a generated certificate that the builds trust through
  the standard `javax.net.ssl.trustStore` system properties, the way a Nexus behind a private CA is used. The plugin
  refuses to publish over plain http to any host but the local machine, unless the build sets
  `grailsPublishAllowInsecureProtocol=true`. Credentials are ignored for a `file:` repository or a directory.
