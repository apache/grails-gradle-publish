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

# multi-project-no-subproject-build-gradle-publish-per-project

A multi-project build configured from the root build script, in which only one of the two subprojects is published.

## What to look at

- `build.gradle` (root): the `subprojects { }` block applies `java-library` and `groovy` to both subprojects, and
  `if (project.name == "subproject1") { apply plugin: 'org.apache.grails.gradle.grails-publish' ... }` applies and
  configures the publish plugin for one of them. For the other it logs
  `Not applying grails-publish plugin to project`.
- `subproject1/`, `subproject2/`: sources only, no build script.

Published: `subproject1`. `subproject2` is built by `assemble` but is not staged or published.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec` (the build assembles, with a snapshot and with a milestone version) and
`MultiProjectPublishSpec` (a snapshot, and a signed release staged in Nexus, closed and released, each holding
exactly `subproject1`).
