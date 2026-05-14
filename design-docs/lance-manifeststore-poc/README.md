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
# Lance ManifestStore PoC in Gravitino

This directory keeps the design-time artifacts for the Gravitino to Lance ManifestStore proof of concept. The goal is to make the work resumable by later agents without requiring access to the external research workspace.

## Source Material

The original research and requirement drafts currently live outside this repository under:

```text
D:\project\catalog-service-research\Industry\ai-asset
```

The main source files used for this bootstrap are:

```text
gravitino-lance-manifeststore-poc-requirements.md
gravitino-lance-manifeststore-poc-design.md
gravitino-lance-manifeststore-poc-coding-guide.md
gravitino-lance-manifeststore-poc-task-breakdown.md
```

This repository stores the normalized, English working copies for implementation.

## Document Map

- `requirements.md`: PoC scope, goals, acceptance criteria, and constraints.
- `design.md`: Target architecture, ownership boundaries, data model, and API proposal.
- `implementation-guide.md`: Recommended implementation order and verification flow.
- `task-breakdown.md`: Traceable execution backlog for follow-up agents.
- `worklog.md`: Append-only delivery log for completed tasks and verification notes.

## Codebase Entry Points

The initial codebase survey identified these Gravitino Lance entry points as the most relevant starting locations:

- `lance/lance-common/src/main/java/org/apache/gravitino/lance/common/ops/gravitino/GravitinoLanceNamespaceWrapper.java`
- `lance/lance-common/src/main/java/org/apache/gravitino/lance/common/ops/gravitino/GravitinoLanceTableOperations.java`
- `lance/lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/LanceTableOperations.java`
- `docs/lance-rest-service.md`

These files show the current split between the Lance REST facade, the Gravitino-backed namespace wrapper, and the table operation adapter.

## Working Agreement

- Keep the PoC work incremental and traceable.
- Record each completed milestone in `worklog.md`.
- Prefer one logical change per commit.
- Keep verification notes next to the task history so a later agent can continue from the latest stable point.
