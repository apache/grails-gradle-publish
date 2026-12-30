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

# gradle-plugin-apply-order

A Gradle plugin project applying `java-gradle-plugin` and the publish plugin with `apply plugin:`, in either
order. The plugin completes the `pluginMaven` publication of `java-gradle-plugin` both ways.

## What to look at

- `build.gradle`: `java-gradle-plugin` is applied before the publish plugin when the environment variable
  `APPLY_JAVA_GRADLE_PLUGIN_FIRST` is set, and after it otherwise.
- `build.gradle`: `gradlePlugin { plugins { example { ... } } }` declares `org.grails.example.gradle-plugin-apply-order`.
- `build.gradle`: with the environment variable `PUBLISH_SHARED_ARTIFACTS` set, `publicationName = 'maven'` and
  `addComponents = true` add a second publication with the same coordinates and artifacts, and every publish task
  prints `PUBLISH-START` and `PUBLISH-END`. The test uses the output to check that publications with the same
  coordinates are published one after the other.

Published by default: the `pluginMaven` publication (`gradle-plugin-apply-order`) and the plugin marker; there is no
`maven` publication. The tests also cover `publishTestSources`, `gradlePlugin { automatedPublishing = false }`
(the `maven` publication is used) and an `additionalPublication`, which is refused for a Gradle plugin project.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
# java-gradle-plugin applied first
APPLY_JAVA_GRADLE_PLUGIN_FIRST=true MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`, `ReleaseSigningSpec`.
