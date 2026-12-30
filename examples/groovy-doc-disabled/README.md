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

# groovy-doc-disabled

A Groovy project that disables its `groovydoc` task. The plugin builds the javadoc jar of a Groovy project from
the groovydoc, so publishing this project fails.

## What to look at

- `build.gradle`: `groovydoc.enabled = false`, before the plugin is applied.

Nothing is published. The build fails with: `Groovydoc task is disabled. Please enable it to ensure javadoc can
be published correctly with the Grails Publish Plugin.`

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

The command is expected to fail with the message above.

## Tested by

`GrailsPublishPluginSpec`.
