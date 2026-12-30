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

# bom

A bill of materials: a `java-platform` project, published as a pom with a `dependencyManagement` section and no jars.

## What to look at

- `build.gradle`: `java-platform` instead of `java-library`; `javaPlatform { allowDependencies() }` allows the
  import of `groovy-bom`, and `constraints { }` holds the managed versions.
- `build.gradle`: `pomCustomization` adds a `groovy.version` property to the pom. The closure is stored with the
  task generating the pom, so the version is read into the local variable `bomGroovyVersion` beforehand.
- `settings.gradle`: `rootProject.name = 'example-bom'`, which is the published artifact id.

Published: `example-bom-<version>.pom` (packaging `pom`, with its `dependencyManagement` section) and the Gradle
module metadata. No `jar`, `sourcesJar` or `javadocJar` task runs.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
