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

# explicit-jar-creation-without-gradle-assistance

A build that registers the `sourcesJar` and `javadocJar` tasks itself with `tasks.register`, instead of leaving
them to the plugin or to `java { withSourcesJar() }`.

## What to look at

- `build.gradle`: the two `if (!tasks.findByName(...)) { tasks.register(..., Jar) { ... } }` blocks at the end,
  after the plugin is applied. The plugin sets its jars up once the project is evaluated, and keeps tasks with
  these names that the build registered.
- The build's `javadocJar` is declared as `from javadoc.destinationDir`. The published javadoc jar nevertheless
  holds the groovydoc (`org/grails/example/MyProject.html`, `DefaultPackage/TestJava.html`), as for any Groovy
  project.

Published: the jar, the sources jar with the Java and Groovy sources, the javadoc jar, the pom and the module
metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`.
