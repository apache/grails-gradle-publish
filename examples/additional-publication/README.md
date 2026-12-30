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

# additional-publication

One project publishing two coordinates: the library (`additional-publication`) and a companion artifact built from
a `cli` source set (`additional-publication-cli`), with its own pom, dependencies, sources and javadoc.

## What to look at

- `build.gradle`: `sourceSets { cli }` and `java { registerFeature('cli') { ... } }` make the source set a feature
  variant with its own capability.
- `build.gradle`: the two `components.java.withVariantsFromConfiguration(...) { skip() }` lines keep the cli
  variants out of the `java` component, and `CliComponentPlugin` exposes them as a component named `cli`.
  `publishJarsOnly` skips the class and resource directory variants, which cannot be published.
- `build.gradle`: `tasks.named('cliJar', Jar)` removes the `cli` classifier, so the companion coordinate has a
  primary jar.
- `build.gradle`: `additionalPublication('cli') { }` in `grailsPublish { }` declares the second publication. Its
  artifact id, component and source set are derived from the name.

Published: `additional-publication` without any cli class and without `commons-lang3` in its pom; its module
metadata lists the cli variants as `available-at` the other coordinate. `additional-publication-cli` with a jar,
a sources jar, a javadoc jar (from `cliGroovydoc`), and a pom depending on the library and on `commons-lang3`.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`, `SigningScenariosSpec`.
