<!--
  Licensed to the Apache Software Foundation (ASF) under one
  or more contributor license agreements.  See the NOTICE file
  distributed with this work for additional information
  regarding copyright ownership.  The ASF licenses this file
  to you under the Apache License, Version 2.0 (the
  "License"); you may not use this file except in compliance
  with the License.  You may obtain a copy of the License at

   http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing,
  software distributed under the License is distributed on an
  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  KIND, either express or implied.  See the License for the
  specific language governing permissions and limitations
  under the License.
-->
# Gradle Plugin Connectivity Diagnostics

## Snapshot Date

2026-05-14

## Confirmed Working State

- A new Ubuntu 22.04 WSL distro was successfully installed with the name `gravitino-ubuntu2204`.
- The repository bootstrap script completed successfully inside that distro.
- Java 17, Python 3.10, git, curl, zip, unzip, and build-essential are installed.
- `bash dev/lance-manifeststore-poc/verify-wsl-env.sh` reports the WSL environment as ready.

## Remaining Build Blocker

Running:

```bash
./gradlew javaToolchains
```

inside the new WSL distro still fails during root-project plugin resolution.

## Observations

1. The Gradle wrapper itself downloads successfully.
2. Marker POMs on `plugins.gradle.org` are reachable. Examples that returned HTTP 200:
   - `com.github.node-gradle.node.gradle.plugin:7.0.1`
   - `com.diffplug.spotless.gradle.plugin:6.11.0`
   - `com.github.jk1.dependency-license-report.gradle.plugin:2.9`
3. Gradle proceeds farther once explicit JVM proxy properties are provided through `GRADLE_OPTS`, which suggests the local proxy affects plugin resolution behavior.
4. The implementation artifact path for at least one plugin fails outside Gradle as well. Example:

```text
https://plugins.gradle.org/m2/com/dorongold/plugins/task-tree/2.1.1/task-tree-2.1.1.pom
```

This path consistently fails with:

```text
curl: (35) error:0A000126:SSL routines::unexpected eof while reading
```

5. Forcing HTTP/1.1, forcing TLS 1.2, and unsetting the WSL proxy variables did not resolve that TLS EOF on the tested path.

## Repository-side Improvement Applied

The repository now explicitly declares plugin management repositories in `settings.gradle.kts`:

```text
gradlePluginPortal()
mavenCentral()
mavenLocal()
```

This is a safe build-configuration improvement and makes plugin resolution behavior less dependent on Gradle defaults.

## Current Interpretation

The WSL environment bootstrap is complete, but full Gradle verification is still blocked by plugin implementation artifact downloads over the current network path. The problem is narrower than general outbound networking because:

- Ubuntu package downloads work
- Gradle wrapper downloads work
- plugin marker POMs work

The failing segment is specifically some plugin implementation artifact fetches from the Gradle plugin ecosystem.

## Recommended Next Actions

1. Inspect whether the local `127.0.0.1:7897` proxy is required for all WSL outbound traffic, or only for selected domains.
2. If the user controls that proxy, test the same plugin implementation artifact from a normal interactive WSL terminal under the user's account.
3. If needed, configure a Gradle-specific mirror or local artifact cache for the failing plugin artifacts.
4. After the plugin download path is stable, rerun:

```bash
./gradlew javaToolchains
./gradlew test -PskipITs
```
