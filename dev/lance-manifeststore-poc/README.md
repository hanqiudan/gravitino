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
# WSL Bootstrap for the Lance ManifestStore PoC

This directory contains the local environment bootstrap assets for developing the Lance ManifestStore PoC from Windows through WSL.

## Current Local Observation

As of 2026-05-14, the WSL bootstrap has progressed beyond the initial preflight stage:

- a new Ubuntu 22.04 distro named `gravitino-ubuntu2204` has been installed
- the in-repo bootstrap script has completed successfully inside that distro
- the remaining blocker is Gradle plugin implementation artifact downloads in the current network path

This still aligns with the project guidance in `docs/how-to-build.md`, which recommends WSL for Windows-based Gravitino development.

## Recommended Setup Path

### 1. Install Ubuntu 22.04 in WSL from Windows

Run the following in an elevated Windows terminal:

Recommended command:

```powershell
wsl --install Ubuntu-22.04 --name gravitino-ubuntu2204 --web-download --no-launch
```

If the default `Ubuntu-22.04` distro name is already occupied by a stale entry on the machine, use the custom distro name shown above to avoid the collision.

### 2. Run the repository bootstrap inside WSL

After Ubuntu is ready, run:

```powershell
wsl -d gravitino-ubuntu2204 bash -lc "cd /mnt/d/project/gravitino && bash dev/lance-manifeststore-poc/bootstrap-wsl.sh"
```

### 3. Verify the toolchain

From the WSL shell:

```bash
cd /mnt/d/project/gravitino
bash dev/lance-manifeststore-poc/verify-wsl-env.sh
./gradlew javaToolchains
```

## Current Verification Status

- The WSL distro `gravitino-ubuntu2204` has been installed successfully.
- The repository bootstrap script has completed successfully inside that distro.
- `verify-wsl-env.sh` passes.
- The local PoC runtime scaffold under `dev/lance-manifeststore-poc/local-poc/` is prepared, and its shell scripts have passed `bash -n` validation in the working WSL install context.
- A Windows-side local Gradle plugin mirror experiment has been prepared, and the latest Java TLS findings are recorded in `dev/lance-manifeststore-poc/gradle-java-tls-diagnostics.md`.
- Full Gradle verification is still blocked by plugin implementation artifact downloads in the current network path. See `dev/lance-manifeststore-poc/gradle-plugin-diagnostics.md`.

## What the Bootstrap Script Configures

- system packages required for a local Java and Python build flow
- Java 17 through the Ubuntu package manager
- common CLI tools used during Gravitino development
- a `safe.directory` entry for the shared Windows checkout
- reusable environment variables in `~/.bashrc`

## Notes for Follow-up Work

- The initial path uses `/mnt/d/project/gravitino` so Windows and WSL share the same git checkout and traceability stays in one place.
- If filesystem performance becomes a bottleneck, a later task can move to a Linux filesystem mirror while keeping the same branch and commit discipline.
- Docker is not installed by the bootstrap script. For integration tests, prefer Docker Desktop with WSL integration enabled, or add a dedicated Docker setup task later.

## Local PoC Runtime Assets

The directory `dev/lance-manifeststore-poc/local-poc/` now contains the next-step assets for the Lance ManifestStore validation:

- a runbook for embedded and standalone Lance REST startup
- sample configuration files for `gravitino.conf` and `gravitino-lance-rest-server.conf`
- scripts to prepare the local `.tmp` layout, bootstrap Gravitino metadata, and smoke-check Gravitino REST plus Lance REST

These assets are ready for use once the local distribution package can be built or another runnable Gravitino home is provided.

## Gradle Network Helpers

The following helper assets now exist for continuing the WSL build diagnostics:

- `dev/lance-manifeststore-poc/seed-local-gradle-plugin-repo.ps1` downloads top-level Gradle plugin implementation artifacts into a local Maven-layout mirror under `.tmp/gradle-plugin-repo`
- `dev/lance-manifeststore-poc/run-gradle-clean-env.sh` runs Gradle in WSL after clearing proxy-related environment variables and pointing `maven.repo.local` to the local mirror
- `dev/lance-manifeststore-poc/gradle-java-tls-diagnostics.md` records what these experiments proved and what remains blocked
