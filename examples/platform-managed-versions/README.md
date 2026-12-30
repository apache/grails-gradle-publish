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

# platform-managed-versions

Dependencies without a version, managed by a Gradle platform, on the main and on the test fixtures classpaths. The
plugin writes the resolved versions into the pom and the module metadata, also when the configuration cache entry
is reused.

## What to look at

- `build.gradle`: `implementation platform(...groovy-bom...)` with `implementation 'org.apache.groovy:groovy'`.
- `build.gradle`: `java-test-fixtures`, with `testFixturesApi platform(...)` and a versionless
  `testFixturesApi('org.apache.groovy:groovy-json')` that rejects `1.0.0`. The published metadata has the resolved
  version and still has the reject.
- `build.gradle`: the `if (findProperty('lateRepositoryUrl'))` block adds a repository and the dependency
  `org.example:late:1.0`. A test uses it for a dependency that cannot be resolved: the build fails and stores no
  configuration cache entry.
- `build.gradle`: `pomCustomization` adds `inceptionYear`.

Published: the usual artifacts, with the test fixtures variants in the module metadata. `groovy-json` has a version
in the pom and in the module metadata, and `groovy` in the module metadata.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

Do not set `lateRepositoryUrl` unless that repository has `org.example:late:1.0`.

## Tested by

`GrailsPublishPluginSpec`.
