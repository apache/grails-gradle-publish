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

# grails-plugin-descriptor-existing-file

A project whose `compileGroovy` writes `META-INF/grails-plugin.xml`, without the Grails plugin Gradle plugin and
without `grailsPublish.pluginDescriptor`. The descriptor is published only if it already exists when the build is
configured.

## What to look at

- `build.gradle`: `tasks.named('compileGroovy') { doLast { ... } }` writes the descriptor into the classes directory.
- `build.gradle`: `grailsPublish { }` does not set `pluginDescriptor`, and `org.apache.grails.gradle.grails-plugin`
  is not applied. The plugin then looks for the file in the compiled classes at configuration time.

Published, once `classes` has run in an earlier build: the usual artifacts plus
`grails-plugin-descriptor-existing-file-<version>-plugin.xml`. From a clean checkout a single `publish` publishes no descriptor.
In a signed release the descriptor is signed, and no `.asc` file is written into the classes directory.

## Run it

```shell
../../gradlew classes
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

`grails-plugin` (a `pluginDescriptor` provider) and `grails-plugin-descriptor-from-compile` (the Grails plugin Gradle plugin)
publish the descriptor from a clean checkout.

## Tested by

`GrailsPublishPluginSpec`, `ReleaseSigningSpec`.
