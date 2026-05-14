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
# WSL Diagnostics Notes

## Snapshot Date

2026-05-14

## What Was Attempted

The following elevated install commands were attempted from Windows:

```powershell
wsl --install -d Ubuntu-22.04
wsl --install -d Ubuntu
```

## Observed Results

- `wsl -l -q` returned an empty result, so no registered distro is currently visible.
- `wsl --install -d Ubuntu-22.04` returned `Wsl/InstallDistro/ERROR_ALREADY_EXISTS`.
- `wsl --install -d Ubuntu` returned the same `ERROR_ALREADY_EXISTS`.
- Direct launch attempts such as `wsl -d Ubuntu-22.04 -- uname -a` returned `WSL_E_DISTRO_NOT_FOUND`.
- `\\wsl$` does not exist, which also indicates there is no running or registered distro available.
- No Ubuntu-related Appx package or package-cache entry was found through the read-only checks available in this session.
- No reboot-pending marker was detected in the standard Windows servicing locations that were checked.

## Current Interpretation

The machine looks like it is in an inconsistent WSL distro state:

- Windows does not expose a registered distro.
- The WSL installer believes an Ubuntu distro name already exists.
- The Ubuntu app package is not visible through the local read-only package queries used in this session.

This likely requires a host-level cleanup or a manual distro installation path outside the current repository work.

## Recommended Next Actions

1. Re-run the WSL distro install from an elevated Windows terminal outside the sandbox and confirm the final console output.
2. If the same `ERROR_ALREADY_EXISTS` persists, inspect WSL and Appx state with full admin privileges and remove the stale Ubuntu entry before reinstalling.
3. After the distro is available, run:

```powershell
wsl -d Ubuntu-22.04 bash -lc "cd /mnt/d/project/gravitino && bash dev/lance-manifeststore-poc/bootstrap-wsl.sh"
```

4. Record the successful distro name and bootstrap verification output back into `design-docs/lance-manifeststore-poc/worklog.md`.
