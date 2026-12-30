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

# non-groovy-java-sources-included

A Groovy and Java project that also has a resource file. The sources jar holds the Java sources and the resource,
not only the Groovy sources.

## What to look at

- `build.gradle`: the same build script as `simple-project`.
- `src/main/resources/Testing.txt`: the file that makes this example. The test checks that the published sources
  jar contains `Testing.txt` and `TestJava.java`.

Published: the jar, the sources jar (Groovy and Java sources and the resource), the javadoc jar built from the
groovydoc, the pom and the module metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`.
