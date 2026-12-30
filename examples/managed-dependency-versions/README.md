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

# managed-dependency-versions

Dependencies declared without a version, managed by a Gradle platform and by the Spring dependency management
plugin. The published pom and module metadata carry the resolved versions.

## What to look at

- `build.gradle`: `implementation platform("org.apache.groovy:groovy-bom:...")` with `implementation
  'org.apache.groovy:groovy'` is the Gradle platform case.
- `build.gradle`: `io.spring.dependency-management` with `dependencyManagement { imports { mavenBom ... } }` manages
  `slf4j-api` and `commons-lang3`; `springBootVersion` is in `gradle.properties`.

Published: a pom in which every dependency has a version and which has no `dependencyManagement` section, and
Gradle module metadata with the same versions.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew --no-configuration-cache publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

`--no-configuration-cache` is only needed where the configuration cache is enabled: the Spring plugin adds a pom
customization that references the project, which cannot be stored.

## Tested by

`ExampleProjectsSpec`.
