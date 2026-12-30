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

# additional-publication-legacy-apply

The `additional-publication` scenario, a library and a `cli` companion artifact under its own coordinate, in a
build that applies the plugin with `apply plugin:`.

## What to look at

- `build.gradle`: the plugin comes from the `buildscript { dependencies { classpath ... } }` block and is
  applied with `apply plugin: 'org.apache.grails.gradle.grails-publish'`.
- `build.gradle`: `registerFeature('cli')`, the two `skip()` lines for the `java` component, `CliComponentPlugin`
  and `additionalPublication('cli') { }` are as in `additional-publication`. This build does not change the
  `cliJar` task.
- `build.gradle`: `isDirectoryVariant` keeps the class and resource directory variants out of the `cli` component.
  A test replaces that check and expects `stagePublications` to fail, because the `cli` publication then
  contains a classes directory.
- `settings.gradle`: `rootProject.name = 'additional-publication'`. The coordinates are `additional-publication`
  and `additional-publication-cli`, not the directory name.

Published: the library without any cli class or `commons-lang3`; the companion with its own jar, sources jar,
javadoc jar, and a pom depending on the library and `commons-lang3`.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`AdditionalPublicationSpec`, `ReleaseSigningSpec`.
