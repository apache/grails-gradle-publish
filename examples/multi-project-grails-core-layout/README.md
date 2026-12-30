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

# multi-project-grails-core-layout

The layout of the grails-core build: the root build script applies the plugin to the subprojects on an allow list,
and a shared script configures the extension. The subprojects are a Groovy module with test fixtures, a BOM, a
dependency-only starter and a Gradle plugin.

## What to look at

- `build.gradle` (root): `publishedProjects` and `subprojects { if (name in publishedProjects) { apply plugin: ... } }`.
  The plugin is applied before the build script of the subproject runs, so before its component plugin is applied
  and its version is set; the plugin reads both once the subproject is evaluated.
- `gradle/publish-conventions.gradle`: configures the extension by name (`extensions.configure('grailsPublish')`),
  reading `pomTitle`, `pomDescription` and `pomCustomization` from the `ext` of each subproject.
- `acme-core/build.gradle`: `java-test-fixtures`; the fixtures are published as `acme-core-<version>-test-fixtures.jar`.
- `acme-bom/build.gradle`: constraints on the sibling projects; its `pomCustomization` replaces every managed
  version by a Maven property.
- `acme-starter/build.gradle`: only dependencies. It disables `sourcesJar` and `javadocJar`, so the two jars are not
  published; left enabled they would be empty, and an empty sources or javadoc jar fails the upload to any target.
  Maven Central requires both next to every jar, so `CENTRAL_PUBLISH` refuses a release of this build.
- `acme-gradle-plugin/build.gradle`: `java-gradle-plugin`; the plugin completes its `pluginMaven` publication.
- `consumer/`: a separate build that resolves the starter, the BOM, the test fixtures and the Gradle plugin from
  the repository this build published to.

Published: `acme-core`, `acme-bom` (pom and module only), `acme-starter` (jar, pom and module),
`acme-gradle-plugin` and its plugin marker.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
# the consumer build, against the test repository in build/local-maven
../../gradlew publishAllPublicationsToTestCaseMavenRepoRepository
cd consumer
../../../gradlew resolve acmeHello -PpublishedRepositoryUrl=file://$PWD/../build/local-maven -PpublishedVersion=1.0.0-SNAPSHOT
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`, which runs it twice: with the plugin applied from the root, as it is here, and with the root
`apply plugin:` line removed and the plugin added to the `plugins { }` block of each subproject. Also
`CentralPublishSpec` (the refused release), `Nexus3PublishSpec` and `SigningScenariosSpec`.
