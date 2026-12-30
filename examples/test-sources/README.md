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

# test-sources

`publishTestSources = true`: the compiled test classes are published as an extra jar with the `tests` classifier,
so other projects can reuse test support classes.

## What to look at

- `build.gradle`: `publishTestSources = true` in `grailsPublish { }`.
- `src/test/groovy`: `CounterTestSupport` and `CounterSpec` are the classes that end up in the tests jar.

Published: the usual artifacts plus `test-sources-<version>-tests.jar`, built by the `testSourcesJar` task. The
tests jar holds the test classes only, the main jar holds none of them, and the test dependencies (Spock) are not
in the pom.

`test-sources-legacy-apply` is the same setting in a build applying the plugin with `apply plugin:`.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
