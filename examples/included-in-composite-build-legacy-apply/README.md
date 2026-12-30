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

# included-in-composite-build-legacy-apply

A single project that applies the plugin with `apply plugin:`, and a second, separate build in `otherProject/`
that includes it as a composite build and depends on it without publishing anything itself.

## What to look at

- `settings.gradle`: `rootProject.name = 'included-in-composite-build-legacy-apply'`, which is the published artifact id.
- `build.gradle`: a `buildscript` classpath for the plugin, `apply plugin: 'org.apache.grails.gradle.grails-publish'`
  and `grailsPublish { }`.
- `otherProject/settings.gradle`: `includeBuild('../')`. `otherProject` is a build of its own, not a subproject.
- `otherProject/build.gradle`: `implementation 'org.grails.example:included-in-composite-build-legacy-apply'`, resolved from the included build.
  It does not apply the plugin.

Published: `included-in-composite-build-legacy-apply`, from the example directory. Building `otherProject` publishes nothing.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
# the second build, which includes this one
cd otherProject
../../../gradlew assemble
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec` (the build assembles, with a snapshot and with a milestone version) and
`MultiProjectPublishSpec` (a snapshot, and a signed release staged in Nexus, closed and released, each holding
exactly `included-in-composite-build-legacy-apply`).
`GrailsPublishPluginSpec` assembles both builds, the nested one from `otherProject`.
