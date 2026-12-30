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

# legacy-apply-library

A single project with Groovy and Java sources that applies the plugin the older way: a `buildscript` classpath
dependency and `apply plugin:`. It is `simple-library` without the `plugins { }` block.

## What to look at

- `build.gradle`: the `buildscript { }` block resolves `org.apache.grails.gradle:grails-publish` from the local
  Maven repository; `settings.gradle` has no `pluginManagement`.
- `build.gradle`: `apply plugin: 'java-library'` and `apply plugin: 'groovy'` come before
  `apply plugin: 'org.apache.grails.gradle.grails-publish'`.
- `src/main/java/TestJava.java` is a class in the default package.

Published: the jar, the sources jar (Java and Groovy sources), the javadoc jar built from the groovydoc, which
documents the Java classes too (`DefaultPackage/TestJava.html`), the pom and the module metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`, `ReleaseSigningSpec`. Several tests append to its `build.gradle` to cover other cases: a
build declaring its own `maven` publication (which fails), its own `install` task, and a task depending on every jar.
