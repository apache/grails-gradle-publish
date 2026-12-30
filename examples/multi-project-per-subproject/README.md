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

# multi-project-per-subproject

A multi-project build in which each subproject (`core`, `extras`) applies and configures the plugin in its own
build script. Which projects are published is decided in those projects.

## What to look at

- `build.gradle` (root): only `id 'org.apache.grails.gradle.grails-publish' apply false`, which puts the plugin on
  the classpath. The root project applies and configures nothing; the first subproject applying the plugin gives it
  the tasks that upload, release and drop.
- `core/build.gradle`, `extras/build.gradle`: the plugin in the `plugins { }` block, `version = projectVersion`, and
  a `grailsPublish { }` block each.
- `extras/build.gradle`: `api project(':core')` is published as a dependency on `core` with that project's version.

Published: `core` and `extras`, uploaded together by `:uploadPublications` of the root project; a release goes
into one staging repository. `../../gradlew :core:publish` publishes `core` on its own.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`, `CentralPublishSpec`, `Nexus3PublishSpec`, `SigningScenariosSpec`, and `IsolatedProjectsSpec`
(a project with `grailsPublish { enabled = false }` stays out).
