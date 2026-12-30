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

# multi-project-no-subproject-build-gradle-publish-all

A multi-project build whose two subprojects have no build script: the root build script applies and configures the
plugin for both in a `subprojects { }` block, with `apply plugin:`.

## What to look at

- `build.gradle` (root): the plugin comes from the `buildscript` classpath. The `subprojects { }` block sets
  `version` and `group`, applies `java-library`, `groovy` and the publish plugin, and configures `grailsPublish { }`.
- `subproject1/`, `subproject2/`: sources only.

Published: `subproject1` and `subproject2`, uploaded together by `:uploadPublications` of the root project, which
applies nothing itself. `../../gradlew :subproject2:publish` publishes that project on its own, with its own
`:subproject2:uploadPublications`; the root task does not run.

`multi-project-root-configured` is the same layout with the `plugins { }` block.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec` (the build assembles, with a snapshot and with a milestone version) and
`MultiProjectPublishSpec` (a snapshot, and a signed release staged in Nexus, closed and released, each holding
exactly `subproject1` and `subproject2`).
Both specs also use it as their general two-project build: one project published, released, reported on and
dropped on its own, `GRAILS_PUBLISH_RELEASE`, a root project with its own `publish` task, a `sourcesJar` registered
by the build.
