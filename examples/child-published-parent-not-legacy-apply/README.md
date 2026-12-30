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

# child-published-parent-not-legacy-apply

A parent project with sources of its own and one child project. The child applies the plugin, with
`apply plugin:`, and is published; the parent is not.

## What to look at

- `settings.gradle`: `rootProject.name = 'child-published-parent-not-legacy-apply'` and `include 'subproject2'`. The root project has sources of
  its own (`src/main/groovy`), so it is a parent with a child, not an empty root.
- `build.gradle` (root): the plugin is on the `buildscript` classpath but is not applied here. The root applies
  `java-library` and `groovy` to itself, and `subprojects { }` does the same for the child and sets its `version`
  and `group`. The root project itself has no version, which is fine since it is not published.
- `subproject2/build.gradle`: `apply plugin: 'org.apache.grails.gradle.grails-publish'` and `grailsPublish { }`.

Published: `subproject2`. The root project, `child-published-parent-not-legacy-apply`, is not published, and still gets `:uploadPublications`,
which uploads the build.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec` (the build assembles, with a snapshot and with a milestone version) and
`MultiProjectPublishSpec` (a snapshot, and a signed release staged in Nexus, closed and released, each holding
exactly `subproject2`).
