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

# multi-project-root-configured

A multi-project build whose subprojects (`core`, `web`) have no build script of their own: the root build script
applies and configures the plugin for all of them in a `subprojects { }` block.

## What to look at

- `build.gradle`: `id 'org.apache.grails.gradle.grails-publish' apply false` puts the plugin on the classpath
  without applying it to the root project.
- `build.gradle`: `subprojects { ... apply plugin: 'org.apache.grails.gradle.grails-publish'; grailsPublish { } }`
  configures every subproject, using `project.name` in `title` and `desc`.
- `build.gradle`: `project(':web') { dependencies { api project(':core') } }`. The pom of `web` depends on `core`
  with the version of that project.
- `build.gradle`: `testRepositoryPath` adds a second repository, `TestCaseMavenRepo`, in `build/local-maven`, and the
  root task `publishAllPublicationsToTestCaseMavenRepoRepository` depends on the task of the same name in every
  subproject.

Published: `core` and `web`. The root project applies nothing and is not published.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

`../../gradlew publishAllPublicationsToTestCaseMavenRepoRepository` publishes to `build/local-maven` only, and
needs no `MAVEN_PUBLISH_URL`.

## Tested by

`ExampleProjectsSpec`, `CentralPublishSpec`.
