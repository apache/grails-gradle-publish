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

# javadoc-jar-stale-output

A Groovy and Java project whose jars fail on duplicate entries. It is the fixture for what goes into the javadoc
jar: the groovydoc, and nothing an earlier build left in the output directory of the `javadoc` task.

## What to look at

- `build.gradle`: `tasks.withType(Jar).configureEach { duplicatesStrategy = DuplicatesStrategy.FAIL }`, after the
  plugin is applied. `configureEach` also reaches the `javadocJar` task the plugin registers later.
- The stale output is not part of the example: the tests write `help-doc.html` and `removed/DeletedClass.html`
  into `build/docs/javadoc` before publishing.

Published: the usual artifacts. The javadoc jar holds the groovydoc, with groovydoc's own `help-doc.html`, and
nothing from `build/docs/javadoc`. `../../gradlew assemble` builds the javadoc jar into `build/libs` as well.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`GrailsPublishPluginSpec`. One test also points `javadoc.destinationDir` at `build/docs`, above the groovydoc
output, and checks that the groovydoc is packaged once.
