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

# multi-project-root-applies-before-component-plugins

A multi-project build in which the root build script applies the publish plugin to a subproject before that
subproject has applied `java-library` and `groovy`, which it does in its own build script.

## What to look at

- `build.gradle` (root): the `subprojects { }` block sets `version` and `group` and, for `subproject1` only, applies
  and configures the publish plugin. It applies no other plugin.
- `subproject1/build.gradle`, `subproject2/build.gradle`: `apply plugin: 'java-library'` and `apply plugin: 'groovy'`.
  These run after the root block, so the publish plugin is applied to a project that has no Java plugin yet.

Published: `subproject1`, with a jar, a sources jar and a javadoc jar (groovydoc) that hold its Java and Groovy
classes and nothing of `subproject2`. `subproject2` is not published.

`multi-project-root-applies-to-one-with-java-sources` is the same build with every plugin applied by the root.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`.
