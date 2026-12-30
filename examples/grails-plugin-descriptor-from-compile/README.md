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

# grails-plugin-descriptor-from-compile

A project applying the plugin id `org.apache.grails.gradle.grails-plugin`. With that plugin applied and a
`*GrailsPlugin` class among the sources, the descriptor is published from a clean checkout without any setting.

## What to look at

- `buildSrc/`: a stand-in for the Grails plugin Gradle plugin, registered under its id in `buildSrc/build.gradle`.
  Like the Grails compiler, it writes `META-INF/grails-plugin.xml` from `compileGroovy` when a source file named
  `*GrailsPlugin.groovy` is compiled.
- `build.gradle`: `apply plugin: 'org.apache.grails.gradle.grails-plugin'`, and a `grailsPublish { }` block without
  `pluginDescriptor`.
- `src/main/groovy/org/grails/example/DescriptorGrailsPlugin.groovy`: the class that makes the stand-in write the
  descriptor.

Published: the usual artifacts plus `grails-plugin-descriptor-from-compile-<version>-plugin.xml`, built by `compileGroovy` in
the same build. A test renames the class to `DescriptorLibrary`; the project then publishes without a descriptor.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`PluginDescriptorSpec`, `ReleaseSigningSpec`.
