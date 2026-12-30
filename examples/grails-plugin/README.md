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

# grails-plugin

A project with a Grails plugin descriptor, `META-INF/grails-plugin.xml`, published as the extra artifact
`grails-plugin-<version>-plugin.xml` (classifier `plugin`).

## What to look at

- `build.gradle`: the `compileGroovy.configure { doLast { ... } }` block writes the descriptor into the compiled
  classes. The Grails compiler does this in a real Grails plugin; this example does not depend on Grails.
- `build.gradle`: `pluginDescriptor = compileGroovy.flatMap { ... }` in `grailsPublish { }` points the plugin at
  the file. The provider carries the task that produces it, so publishing compiles first, also from a clean
  checkout.

Published: the jar (which contains `META-INF/grails-plugin.xml`), sources jar, javadoc jar, pom, module metadata and
the `-plugin.xml` artifact.

`grails-plugin-descriptor-from-compile` and `grails-plugin-descriptor-existing-file` show the two other ways a descriptor is found.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
