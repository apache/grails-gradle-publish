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

# properties-from-parent-project

A subproject applying the plugin and taking settings from outside its own build script: `githubSlug` from the
root `gradle.properties`, and optionally `snapshotPublishType` from the `ext` of the root project.

## What to look at

- `gradle.properties`: `githubSlug=apache/grails-from-gradle-properties`. `subproject/build.gradle` sets no
  `githubSlug`, and the published pom has `https://github.com/apache/grails-from-gradle-properties` as its url.
- `build.gradle` (root): with the environment variable `SET_PUBLISH_TYPE_ON_PARENT` set,
  `ext.snapshotPublishType = 'NEXUS_PUBLISH'`. The plugin applied in the subproject uses the value and logs that
  the property was read from the root project, which cannot be done with Isolated Projects.
- `build.gradle` (root): the plugin is on the `buildscript` classpath; `subproject/build.gradle` applies it in its
  `plugins { }` block without a version.

Published: `subproject`. The root project is not published.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew :subproject:publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

With `SET_PUBLISH_TYPE_ON_PARENT=true` the snapshot goes to Nexus, so the same command fails with
`NEXUS_PUBLISH needs NEXUS_PUBLISH_SNAPSHOT_URL` until that variable is set.

## Tested by

`GrailsPublishPluginSpec`.
