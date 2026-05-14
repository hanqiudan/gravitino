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
# Implementation Guide for the Lance ManifestStore PoC

## Goal

This guide turns the PoC design into an execution order that later agents can implement directly.

## Recommended Implementation Order

### Step 1: Minimal TableVersion API in Gravitino

Implement the smallest viable server-side capability first:

- `CreateTableVersion`
- `GetLatestVersion`
- `DescribeTableVersion`
- `ListTableVersions`

Required behavior:

- atomic create
- one successful create per `(table_id, version)`
- clear error split for conflict, validation, permission, and internal failure

### Step 2: Request correlation and audit

Add:

- `request_id` propagation
- audit log emission
- minimal idempotency guardrails

### Step 3: Adapt the Lance-side commit path

Introduce the adapter layer that:

- stages candidate manifests
- calls the Gravitino version registration API
- treats successful registration as the point of commit visibility

### Step 4: Conflict handling

Wire the PoC into the Lance-side retry flow:

- detect registration conflicts
- reload the latest version
- rebase or retry on the Lance side

The PoC should reuse existing Lance semantics instead of rebuilding conflict resolution inside Gravitino.

### Step 5: Batch registration

Add:

- `BatchCreateTableVersions`
- atomic multi-entry semantics
- batch audit notes

### Step 6: Recovery scenarios

Cover at least:

- manifest staged but registration failed
- version registered but manifest unavailable
- duplicate replay by request identifier

## Suggested Module Split

### Gravitino-facing areas

```text
api/
service/
repository/
audit/
auth/
```

### Lance-facing areas

```text
staging/
client/
commit/
retry/
```

### Verification areas

```text
integration/
single_table_commit_test
concurrent_commit_test
batch_commit_test
recovery_test
```

## End-to-end Validation Flow

### Single-table success

1. Create a sample table, for example `image_embeddings`.
2. Start from a known base version.
3. Write new data and stage a candidate manifest.
4. Register the next version through Gravitino.
5. Verify lookup APIs and audit output.

### Concurrent conflict

1. Run two writers from the same base version.
2. Force both to claim the same next version.
3. Verify one success and one conflict.
4. Verify the retry path lands on the next available version.

### Batch success and failure

1. Prepare at least two version entries.
2. Verify all-or-nothing success.
3. Pre-occupy one target version and verify whole-request failure.

### Recovery

1. Force a staged-manifest registration failure.
2. Verify no incorrect latest version pointer is exposed.
3. Verify the recovery evidence is queryable or logged.

## Delivery Checklist

- Design docs are kept in-repo.
- Task completion is appended to `worklog.md`.
- Each logical milestone is committed separately.
- Verification notes are attached to the milestone that introduced the behavior.
