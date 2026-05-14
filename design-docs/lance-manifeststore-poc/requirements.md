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
# Requirements for the Lance ManifestStore PoC

## Purpose

This proof of concept validates whether Gravitino can act as the Catalog and Namespace entry point for Lance while coordinating version registration through a ManifestStore or TableVersion abstraction.

## Background

Lance already supports storage-managed commits where the writer directly creates data files, manifests, and `_versions` entries. That preserves Lance-native semantics, but it leaves governance gaps around:

- commit visibility from the catalog layer
- authorization boundaries
- auditability
- downstream orchestration
- multi-table coordination

The selected direction for this PoC is `ManifestStore / Catalog Intercept Commit`.

## PoC Goals

The PoC must validate the following:

1. Gravitino can serve as the registration entry point for Lance table versions.
2. External version coordination can be introduced without breaking Lance version numbering, `_versions`, or manifest naming semantics.
3. Concurrent writers can compete for the same next version and only one registration succeeds.
4. A minimal atomic multi-table registration path is feasible.
5. The end-to-end validation workflow is repeatable.

## In Scope

- Minimal ManifestStore and TableVersion capability on the Gravitino side.
- Adapting Lance writer or runtime commit flow to register versions through Gravitino.
- Single-table happy path.
- Single-table conflict path.
- Multi-table batch registration path.
- Minimal authorization and audit behavior.
- Failure recovery and retry verification.

## Out of Scope

- Full productized catalog service behavior.
- Broad SQL engine integration beyond the PoC path.
- UI or admin portal work.
- Complex branch models.
- Cross-region or cross-cloud availability design.
- Production-grade cleanup and operations framework.

## Functional Requirements

### Single-table version registration

The system must support a request containing:

```text
table_id
version
manifest_path
manifest_size
e_tag
metadata
naming_scheme
```

The result must distinguish between:

```text
success
version conflict
invalid argument
permission denied
```

The same `(table_id, version)` may succeed only once, and the create behavior must be atomic.

### Version lookup

The PoC must support:

```text
GetLatestVersion
GetVersion
ListTableVersions
DescribeTableVersion
```

The lookup path must be sufficient for debugging, auditing, and recovery validation.

### Concurrent conflict coordination

When two writers read the same base version and try to claim the same next version:

- exactly one writer must win the registration
- the losing writer must receive a conflict
- retry or rebase stays on the Lance runtime side

### Batch version registration

The system must support `BatchCreateTableVersions` with all-or-nothing behavior. Partial visibility is not acceptable for the PoC batch path.

### Authorization and audit

The PoC must prove a minimal privilege split:

- writers can stage data files and candidate manifests
- only the Gravitino-managed registration path can make a version effective

The audit trail should at least capture:

```text
table_id
version
manifest_path
operator
job_id or request_id
timestamp
result
error_code
```

### Failure recovery

The PoC must cover at least these scenarios:

- manifest written but version registration failed
- version registered but manifest cannot be read
- partial failure inside batch registration
- duplicate retry with the same request identifier

## Non-functional Requirements

- Correctness is the primary concern.
- A request identifier should support minimal idempotency semantics.
- Key logs should be available for request flow, errors, audit, and timing.
- The validation flow must be automatable or at least semi-automatable.

## Acceptance Criteria

The PoC is considered ready when:

1. A single-table registration succeeds through Gravitino.
2. Two concurrent writers racing on the same version result in one success and one conflict.
3. The losing writer can retry or rebase onto the next version path.
4. Registered version history can be queried together with manifest bindings.
5. Batch registration is atomic.
6. At least one recovery scenario is exercised in practice.
7. Runbooks and verification notes are captured in the repository.
