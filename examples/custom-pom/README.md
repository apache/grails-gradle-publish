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

# custom-pom

Every pom related setting of the plugin, for a project that is not hosted on GitHub and is published under
coordinates that differ from the Gradle project.

## What to look at

All of it is in the `grailsPublish { }` block of `build.gradle`:

- `groupId`, `artifactId`: the published coordinates, `org.grails.example.custom:custom-pom-library`.
- `publicationName = 'library'`: the Maven publication is named `library` instead of `maven`, and so are its tasks
  (`publishLibraryPublicationToGrailsStagingRepository`).
- `websiteUrl`, `vcsUrl`, `scmUrl`, `scmUrlConnection`, `issueTrackerName`, `issueTrackerUrl`: given one by one,
  since there is no `githubSlug` to derive them from.
- `license { name; url }`: a license that is not one of the built-in names needs both.
- `developer { }` twice, with the full Maven developer model, and `organization { }`.
- `pomCustomization`: adds `inceptionYear` and a property to the generated pom.

Published: `custom-pom-library` under `org/grails/example/custom`; nothing is published as `custom-pom`.

## Run it

```shell
MAVEN_PUBLISH_URL=file:///tmp/example-repo ../../gradlew publish
```

The plugin has to be in the local Maven repository first; see [Running an example](../README.md#running-an-example).

## Tested by

`ExampleProjectsSpec`.
