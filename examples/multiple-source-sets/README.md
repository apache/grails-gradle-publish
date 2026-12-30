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

# multiple-source-sets

A project with a second source set, `other`, whose classes the build copies into the main classes. The published
jar and sources jar cover both source sets.

## What to look at

- `build.gradle`: `sourceSets { other { ... } }`, and `main` and `test` compiling against `sourceSets.other.output`.
- `build.gradle`: the `copyOtherClasses` task copies the output of `other` into `build/classes/groovy/main`, and
  `classes` depends on it. That is how the classes of `other` get into the jar.
- The build script does nothing for the sources: the plugin adds every source set to the sources jar.

Published: one module, `multiple-source-sets`. Its jar holds `MyProject`, `TestJava`, `another/TestOtherJava`
(main) and `Library` (other); its sources jar holds the sources of all four.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`MultiProjectPublishSpec`.
