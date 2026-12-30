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

# simple-library

A Groovy and Java library in a single project, applying the plugin in the `plugins { }` block. This is the smallest
complete setup, and the project most of the publishing target tests run.

## What to look at

- `settings.gradle`: `pluginManagement` resolves the plugin from the local Maven repository and sets its version.
- `build.gradle`: `version = projectVersion`. The plugin does not read `projectVersion` itself; the build sets
  `version`, and a version ending in `SNAPSHOT` is published as a snapshot, any other as a release.
- `build.gradle`: the `grailsPublish { }` block is all the pom needs: `githubSlug`, `license`, `title`, `desc`,
  `developers`.
- `build.gradle`: the `if (findProperty('skipSigning'))` block disables the `Sign` tasks, which publishes a release
  unsigned.

Published: the jar, a sources jar, a javadoc jar built from the groovydoc, the pom and the Gradle module metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

A release instead: add `-PprojectVersion=1.2.3` and either the `SIGNING_*` variables or `-PskipSigning=true`, and the
variables of the release target; the [index](../README.md#publishing-targets) lists every combination.

## Tested by

`PublishTargetsSpec`, `CentralPublishSpec`, `Nexus3PublishSpec`, `SigningScenariosSpec`, `ContainerizedReleaseSpec`.
