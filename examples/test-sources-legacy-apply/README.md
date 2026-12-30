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

# test-sources-legacy-apply

`publishTestSources = true` in a build that applies the plugin with `apply plugin:`. See `test-sources` for the
same setting with the `plugins { }` block.

## What to look at

- `build.gradle`: `publishTestSources = true` in `grailsPublish { }`.
- `build.gradle`: the plugin comes from the `buildscript { dependencies { classpath ... } }` block and is
  applied with `apply plugin: 'org.apache.grails.gradle.grails-publish'`.
- `settings.gradle`: `rootProject.name = 'test-sources'`. The artifact id is `test-sources`, not the directory name.

Published: the usual artifacts plus `test-sources-<version>-tests.jar` with the compiled test classes
(`MyProjectTest`). The `testSourcesJar` task compiles the tests; in a project without `publishTestSources` it is
skipped and the tests are not compiled for it.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

`../../gradlew testSourcesJar` builds only the tests jar, into `build/libs`.

## Tested by

`GrailsPublishPluginSpec`, which runs `testSourcesJar`, also from a reused configuration cache entry.
