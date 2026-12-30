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

# kotlin-dsl

The plugin applied and configured from Kotlin build scripts (`settings.gradle.kts`, `build.gradle.kts`).

## What to look at

- `build.gradle.kts`: `setLicense("Apache-2.0")`. The `license { }` block of the Groovy examples takes a Groovy
  closure, so Kotlin sets the license by name, or sets `license.name` and `license.url`.
- `build.gradle.kts`: `developer { }` instead of the Groovy only `developers = [...]` map shorthand, and
  `organization { }`.
- `build.gradle.kts`: properties are set with `.set(...)` (`githubSlug.set(...)`, `title.set(...)`).
- `settings.gradle.kts`: the plugin version is given inside `pluginManagement { plugins { } }`, read from
  `-PgrailsPublishVersion` or the checkout.

Published: the jar, sources jar, javadoc jar (groovydoc), pom and module metadata. The pom carries the license, the
developer and the organization set through this API.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
