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

# gradle-plugin

A Gradle plugin project (`java-gradle-plugin`). The plugin completes the `pluginMaven` publication that
`java-gradle-plugin` creates, instead of adding a second publication with the same artifacts.

## What to look at

- `build.gradle`: `java-gradle-plugin` and the publish plugin in the same `plugins { }` block. The order does not
  matter.
- `build.gradle`: `gradlePlugin { plugins { hello { ... } } }` declares the plugin `org.grails.example.hello`.
- `build.gradle`: `grailsPublish { }` has no `publicationName`; it defaults to `pluginMaven` here.

Published: `gradle-plugin` (jar, sources jar, javadoc jar, pom with the metadata of `grailsPublish`, module
metadata) through the `pluginMaven` publication, and the plugin marker
`org.grails.example.hello:org.grails.example.hello.gradle.plugin`, whose pom depends on it. There is no `maven`
publication.

`gradle-plugin-apply-order` covers the same with `apply plugin:`, in both application orders.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`, `CentralPublishSpec`, `SigningScenariosSpec`.
