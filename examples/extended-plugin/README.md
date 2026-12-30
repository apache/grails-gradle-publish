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

# extended-plugin

A subclass of the plugin that publishes an extra artifact, `extended-plugin-<version>-profile.yml`, the way the
Grails profile publishing plugin does.

## What to look at

- `build.gradle`: `id 'org.apache.grails.gradle.grails-publish' apply false` puts the plugin classes on the
  classpath without applying the plugin.
- `build.gradle`: `class ProfilePublishPlugin extends GrailsPublishGradlePlugin` overrides `getDefaultExtraArtifact`
  (the file, classifier and extension of the extra artifact) and `getDefaultClassifier` (`profile`), and is applied
  with `apply plugin: ProfilePublishPlugin`.
- `build.gradle`: the `generateProfile` task writes `build/profile/profile.yml`, and `classes` depends on it.

Published: the jar, sources jar, javadoc jar, pom and module metadata, plus the `-profile.yml` artifact.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
