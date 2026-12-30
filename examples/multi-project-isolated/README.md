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

# multi-project-isolated

The `multi-project-per-subproject` build with Gradle's Isolated Projects enabled. It is the only example whose root
project applies `org.apache.grails.gradle.grails-publish-root` itself.

## What to look at

- `gradle.properties`: `org.gradle.unsafe.isolated-projects=true`.
- `build.gradle` (root): `plugins { id 'org.apache.grails.gradle.grails-publish-root' }`.

  **Do not copy this line into another build.** In every build without Isolated Projects, the first project applying
  `org.apache.grails.gradle.grails-publish` applies the root plugin to the root project automatically, and the root
  build script needs nothing. Only with Isolated Projects, where a project may not apply a plugin to another
  project, does the root build script apply it.
- `settings.gradle`: `pluginManagement` gives both plugin ids a version.
- `core/build.gradle`, `extras/build.gradle`: apply and configure the plugin themselves; `extras` depends on `core`.
- `internal/build.gradle`: does not apply the plugin.

Published: `core` and `extras`, uploaded together by the root project. `internal` is built, since it depends on
`core`, but is not staged or published.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

Without the root plugin the build still publishes, but each project is uploaded on its own and the build says so.

## Tested by

`IsolatedProjectsSpec`.
