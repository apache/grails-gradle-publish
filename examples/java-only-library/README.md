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

# java-only-library

A single project with Java sources only, without the `groovy` plugin, applying the plugin with `apply plugin:`.

## What to look at

- `build.gradle`: `apply plugin: 'java-library'` and no `groovy` plugin, so there is no `groovydoc` task and the
  javadoc jar is built by `javadoc`.
- `build.gradle`: the plugin comes from the `buildscript { dependencies { classpath ... } }` block and is
  applied with `apply plugin: 'org.apache.grails.gradle.grails-publish'`.
- `src/main/java/TestJava.java` is in the default package. Javadoc documents it as `TestJava.html`, where the
  groovydoc of the Groovy examples writes `DefaultPackage/TestJava.html`.

Published: the jar, sources jar, javadoc jar, pom and module metadata.

`java-library` is the same case with the `plugins { }` block.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`.
