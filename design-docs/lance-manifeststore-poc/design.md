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
# Design for the Lance ManifestStore PoC

## Design Principles

1. Preserve Lance-native version numbering, `_versions`, and manifest semantics.
2. Keep responsibilities separated between Lance runtime and Gravitino.
3. Validate the smallest end-to-end loop before expanding the design.
4. Prioritize TableVersion and ManifestStore semantics instead of a broad transaction protocol.

## Proposed Architecture

```text
Writer or Engine
  ->
Lance Runtime or Connector
  ->
Object Storage (data files + candidate manifest)
  ->
Gravitino ManifestStore or TableVersion Service
  ->
Version Metadata Store
```

## Responsibility Split

### Lance runtime or connector

Lance-side responsibilities:

- read the current visible version
- produce the transaction intent
- write data files
- stage the candidate manifest
- handle retry or rebase after a conflict

Lance-side non-goals for the PoC:

- cross-table coordination
- centralized authorization
- centralized audit persistence

### Gravitino ManifestStore or TableVersion service

Gravitino-side responsibilities:

- atomically register `version -> manifest_path`
- expose version lookup APIs
- support atomic batch registration
- enforce minimal authorization
- persist audit information
- return stable conflict and validation errors

Gravitino-side non-goals for the PoC:

- generating manifest contents
- writing data files
- implementing Lance-specific rebase logic

## Data Model

### TableVersion

The minimum TableVersion payload should contain:

```text
table_id
version
manifest_path
manifest_size
e_tag
naming_scheme
metadata
status
created_at
created_by
request_id
```

Suggested notes:

- `status` can start with a minimal `committed` state for the PoC.
- `request_id` is needed for idempotency and audit correlation.

### AuditLog

The minimum audit payload should contain:

```text
request_id
table_id
version
operator
job_id
operation_type
result
error_code
timestamp
payload_digest
```

## API Sketch

### Single-table registration

```text
CreateTableVersion(
  table_id,
  version,
  manifest_path,
  manifest_size,
  e_tag,
  naming_scheme,
  metadata,
  request_id
)
```

Expected result classes:

```text
success
conflict
forbidden
invalid_argument
internal_error
```

### Version lookup

```text
GetLatestVersion(table_id)
DescribeTableVersion(table_id, version)
ListTableVersions(table_id, page_token, page_size)
```

### Batch registration

```text
BatchCreateTableVersions(entries[], request_id)
```

Batch registration must be atomic.

## Core Sequences

### Single-table success

```text
1. Writer reads version v10.
2. Writer produces transaction intent.
3. Writer writes data files.
4. Writer stages candidate manifest 11.manifest.
5. Writer calls CreateTableVersion for v11.
6. Gravitino atomically checks and creates the v11 record.
7. Registration succeeds and v11 becomes effective.
```

### Concurrent conflict

```text
1. Writer A and Writer B both read v10.
2. Both writers stage 11.manifest candidates.
3. Both attempt CreateTableVersion(v11).
4. Exactly one succeeds.
5. The loser gets a conflict.
6. The loser reloads the latest version and retries on the Lance side.
```

### Batch registration

```text
1. Prepare multiple table-version entries.
2. Call BatchCreateTableVersions.
3. Either all entries become visible or the entire request fails.
```

## Recovery Direction

The PoC should explicitly observe and record:

- orphan candidate manifests when registration fails after staging
- unreadable manifests after successful registration
- duplicate requests replayed with the same request identifier

The PoC does not need a complete production cleanup subsystem, but it must define the recovery boundaries and validation method.
