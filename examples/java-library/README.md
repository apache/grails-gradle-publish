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

# java-library

A Java only library: the `groovy` plugin is not applied, so the javadoc jar is built by the `javadoc` task.

## What to look at

- `build.gradle`: the `plugins { }` block has `java-library` and the publish plugin, and no `groovy`.
- `build.gradle`: there is no `dependencies` block, so the published pom has no `<dependencies>` section.

Published: the jar, the sources jar, the javadoc jar (the output of `javadoc`; the `groovydoc` task does not exist
in this build), the pom and the Gradle module metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`. `PublishTargetsSpec` also stages it next to `simple-library` into one shared staging directory.
