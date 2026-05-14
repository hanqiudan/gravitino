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
# Gradle Java TLS Diagnostics in WSL

Date: 2026-05-14

## Summary

The current WSL blocker is broader than the initial plugin marker problem.

- Windows-side `Invoke-WebRequest` can fetch both Gradle plugin portal artifacts and Maven Central artifacts successfully.
- WSL-side `curl` can fetch Maven Central over HTTPS successfully, both with the current proxy environment and after proxy variables are unset.
- WSL-side Gradle running on Java 17 still fails TLS handshakes while downloading JAR artifacts, even after proxy variables are cleared and IPv4 plus TLS 1.2 are forced.

This means the remaining failure is currently specific to the Java or Gradle HTTP client path in WSL, not a simple host-level lack of internet access.

## Verified observations

### 1. Windows-side direct artifact access succeeds

The following URLs returned HTTP 200 from Windows PowerShell:

- `https://plugins.gradle.org/m2/com/dorongold/plugins/task-tree/2.1.1/task-tree-2.1.1.pom`
- `https://plugins.gradle.org/m2/com/github/jk1/gradle-license-report/2.9/gradle-license-report-2.9.pom`
- `https://repo1.maven.org/maven2/com/diffplug/spotless/spotless-plugin-gradle/6.11.0/spotless-plugin-gradle-6.11.0.pom`

### 2. Top-level plugin implementation coordinates were mapped from marker POMs

Resolved plugin implementation modules:

```text
org.gradle.toolchains:foojay-resolver:0.7.0
com.github.vlsi.gradle:gradle-extensions-plugin:1.74
com.github.node-gradle:gradle-node-plugin:7.0.1
com.diffplug.spotless:spotless-plugin-gradle:6.11.0
io.github.gradle-nexus:publish-plugin:1.2.0
org.nosphere.apache:creadur-rat-gradle:0.8.0
com.cyclonedx:cyclonedx-gradle-plugin:1.5.0
com.github.jk1:gradle-license-report:2.9
com.dorongold.plugins:task-tree:2.1.1
net.ltgt.gradle:gradle-errorprone-plugin:3.1.0
```

### 3. Local plugin mirror experiment partly advanced the failure point

A local Maven-layout repository was seeded into:

```text
D:\project\gravitino\.tmp\gradle-plugin-repo
```

This mirror contains the top-level plugin implementation POM and JAR files listed above.

After running Gradle against `-Dmaven.repo.local=/mnt/d/project/gravitino/.tmp/gradle-plugin-repo`, plugin resolution advanced past the earlier first-failure point and exposed additional handshake failures in transitive dependencies.

### 4. WSL curl succeeds where Gradle fails

In the working WSL distro context:

```text
curl -I https://repo.maven.apache.org/maven2/com/diffplug/durian/durian-core/1.2.0/durian-core-1.2.0.pom
```

returned HTTP 200 both:

- with the inherited proxy environment
- after unsetting `HTTP_PROXY`, `HTTPS_PROXY`, `http_proxy`, `https_proxy`, `ALL_PROXY`, and `all_proxy`

### 5. Gradle still fails in a clean Java environment

The following clean-environment experiment still failed:

```bash
unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy ALL_PROXY all_proxy
unset GRADLE_OPTS JAVA_TOOL_OPTIONS
./gradlew \
  -Djava.net.useSystemProxies=false \
  -Djava.net.preferIPv4Stack=true \
  -Djava.net.preferIPv6Addresses=false \
  -Dhttps.protocols=TLSv1.2 \
  -Dmaven.repo.local=/mnt/d/project/gravitino/.tmp/gradle-plugin-repo \
  help --stacktrace
```

Observed failure patterns:

- `Remote host terminated the handshake`
- TLS failures on direct JAR downloads from both `plugins.gradle.org` and `repo.maven.apache.org`
- top-level plugin JAR failures still appear unless the repository order is further controlled
- transitive JAR failures appear even after top-level plugin metadata is mirrored locally

## Current conclusion

The best-supported conclusion so far is:

```text
WSL network access itself is not fully broken.
The remaining blocker is the Java or Gradle HTTPS artifact download path in WSL.
```

## Follow-up options

1. Add a temporary init script that forces a local mirror repository ahead of `gradlePluginPortal()` and `mavenCentral()`.
2. Expand the local mirror from top-level plugin implementations to the full transitive classpath needed by the root build.
3. Test whether a different JDK 17 build in WSL changes the TLS behavior for Gradle.
4. If time is more valuable than purity, build the distribution from Windows and continue runtime validation in WSL with the resulting package.
