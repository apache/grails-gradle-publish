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

# multi-project-subproject-applies-classpath-plugins-block

A multi-project build whose subprojects have their own build scripts, and one of them applies the plugin in its
`plugins { }` block. The root makes the plugin available and sets the version.

## What to look at

- `build.gradle` (root): the plugin is on the `buildscript` classpath, so the subprojects name it in `plugins { }`
  without a version. The `subprojects { }` block sets `version` and `group` only.
- `subproject2/build.gradle`: `java-library`, `groovy` and the publish plugin in `plugins { }`, and the
  `grailsPublish { }` block.
- `subproject1/build.gradle`: `java-library` and `groovy` only, and a log line saying the plugin is not applied.

Published: `subproject2`. `subproject1` and the root project are not published.

`multi-project-subproject-applies-legacy-apply` is the same layout with `apply plugin:`.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec` (the build assembles, with a snapshot and with a milestone version) and
`MultiProjectPublishSpec` (a snapshot, and a signed release staged in Nexus, closed and released, each holding
exactly `subproject2`).
`MultiProjectPublishSpec` also publishes two versions in a row from it, to check that the staging directory only
holds what the current build staged.
