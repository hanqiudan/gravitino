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
# Worklog for the Lance ManifestStore PoC

This log is append-only. Each completed item should capture what was finished, what files were touched, and what remains open for the next agent.

## 2026-05-14

### Task T1 completed: repository baseline and traceability bootstrap

Status:

```text
done
```

What was completed:

- created an in-repo design directory for the Lance ManifestStore PoC
- normalized the external Chinese source material into English working documents
- recorded the first code entry points for the current Lance integration
- created a dedicated feature branch for incremental follow-up work

Files introduced:

```text
design-docs/lance-manifeststore-poc/README.md
design-docs/lance-manifeststore-poc/requirements.md
design-docs/lance-manifeststore-poc/design.md
design-docs/lance-manifeststore-poc/implementation-guide.md
design-docs/lance-manifeststore-poc/task-breakdown.md
design-docs/lance-manifeststore-poc/worklog.md
```

Verification:

```text
Confirmed the current Lance-related entry points in lance-common and lance-rest-server.
Confirmed the repository is working on feature/lance-manifeststore-poc-bootstrap.
```

Next recommended task:

```text
T2: add WSL bootstrap instructions and local environment scripts for repeatable setup.
```

### Bootstrap milestone completed: WSL bootstrap assets prepared

Status:

```text
done
```

What was completed:

- added an in-repo WSL setup guide for the PoC
- added a bootstrap script to install the baseline Java and Python toolchain in Ubuntu WSL
- added a verification script for follow-up agents to validate the WSL environment quickly
- recorded the current blocker that the local machine still needs a WSL Ubuntu distribution installed

Files introduced:

```text
dev/lance-manifeststore-poc/README.md
dev/lance-manifeststore-poc/bootstrap-wsl.sh
dev/lance-manifeststore-poc/verify-wsl-env.sh
```

Verification:

```text
Confirmed docs/how-to-build.md already recommends WSL on Windows.
Confirmed the local machine still needs a WSL distro installation before the bootstrap script can run.
```

Next recommended task:

```text
Install Ubuntu 22.04 in WSL, run bootstrap-wsl.sh, and then continue with T2 sample catalog and table preparation.
```

### Diagnostics milestone completed: WSL install state investigated

Status:

```text
done
```

What was completed:

- attempted elevated installation for both `Ubuntu-22.04` and generic `Ubuntu`
- confirmed that `wsl -l -q` shows no visible registered distro
- confirmed direct launch still fails with distro-not-found behavior
- wrote the findings into an in-repo diagnostics note for later agents

Files introduced:

```text
dev/lance-manifeststore-poc/wsl-diagnostics.md
```

Verification:

```text
Observed Wsl/InstallDistro/ERROR_ALREADY_EXISTS during install attempts.
Observed an empty result from wsl -l -q.
Observed no \\wsl$ path and no reboot-pending marker in the registry checks used here.
```

Next recommended task:

```text
Resolve the host-level WSL distro inconsistency, then run bootstrap-wsl.sh inside the working Ubuntu distro.
```

### Task T2 partially completed: WSL distro installed and bootstrap executed

Status:

```text
partially_done
```

What was completed:

- installed a new Ubuntu 22.04 distro with the name `gravitino-ubuntu2204`
- confirmed WSL entry works inside the installation context
- ran `dev/lance-manifeststore-poc/bootstrap-wsl.sh` successfully
- installed Java 17, Python 3.10, git, curl, and common build tools
- ran `dev/lance-manifeststore-poc/verify-wsl-env.sh` successfully

Files introduced:

```text
dev/lance-manifeststore-poc/gradle-plugin-diagnostics.md
```

Repository changes:

```text
settings.gradle.kts
```

Verification:

```text
WSL shell entered successfully in distro gravitino-ubuntu2204.
Bootstrap script completed successfully.
verify-wsl-env.sh reported the environment as ready.
```

Open blocker:

```text
./gradlew javaToolchains still fails during root-project plugin resolution because some plugin implementation artifact paths under plugins.gradle.org hit TLS EOF in the current network path.
```

Next recommended task:

```text
Stabilize Gradle plugin artifact downloads in WSL, then finish repository-level build verification and continue with PoC catalog and sample table preparation.
```

### Task T2 continued: local PoC runtime scaffold prepared

Status:

```text
partially_done
```

What was completed:

- added a local PoC runbook for the Lance ManifestStore validation flow
- added sample configs for embedded Gravitino plus Lance REST and standalone Lance REST
- added scripts to prepare the local `.tmp` runtime layout, bootstrap metadata, and verify Gravitino REST plus Lance REST endpoints
- created the default local `.tmp/lance-manifeststore-poc` directory layout inside the working WSL install context
- syntax-checked the new shell scripts with `bash -n` inside the working WSL install context

Files introduced:

```text
dev/lance-manifeststore-poc/local-poc/README.md
dev/lance-manifeststore-poc/local-poc/gravitino.conf.sample
dev/lance-manifeststore-poc/local-poc/gravitino-lance-rest-server.conf.sample
dev/lance-manifeststore-poc/local-poc/prepare-local-layout.sh
dev/lance-manifeststore-poc/local-poc/bootstrap-metadata.sh
dev/lance-manifeststore-poc/local-poc/verify-rest-endpoints.sh
```

Repository changes:

```text
.gitignore
dev/lance-manifeststore-poc/README.md
```

Verification:

```text
Executed prepare-local-layout.sh successfully in the WSL distro gravitino-ubuntu2204.
Validated all new local-poc shell scripts with bash -n in the WSL distro gravitino-ubuntu2204.
Confirmed the runtime artifact directory is ignored by git through .gitignore.
```

Open blockers:

```text
The local metadata bootstrap and endpoint verification scripts still need a runnable Gravitino distribution package or another prepared Gravitino home.
The WSL distro visibility mismatch still exists between normal and elevated Windows execution contexts.
The repository build remains blocked by Gradle plugin implementation artifact downloads in the current network path.
```

Next recommended task:

```text
Unblock the Gradle plugin download path or provide a runnable Gravitino distribution, then execute bootstrap-metadata.sh and verify-rest-endpoints.sh before starting ManifestStore-specific code changes.
```
