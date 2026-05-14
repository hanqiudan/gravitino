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
# Task Breakdown for the Lance ManifestStore PoC

## Delivery Principles

1. Finish the smallest working loop before adding product-shaped extensions.
2. Reuse Lance-native transaction and retry semantics wherever possible.
3. Keep Gravitino focused on TableVersion and ManifestStore behavior.
4. Deliver one traceable unit at a time.
5. Attach verification evidence to every completed task.

## Task List

### T1. Environment and baseline survey

Goal:

```text
Identify the repository entry points, Lance integration surface, and the local execution environment required for the PoC.
```

Outputs:

```text
Code entry-point map
Traceability folder in the repository
Bootstrap branch or equivalent isolated workspace
```

Completion signal:

```text
Follow-up agents can identify where to implement Gravitino-side and Lance-side changes.
```

### T2. PoC configuration and sample tables

Goal:

```text
Prepare the repeatable local configuration, sample namespace layout, sample tables, and storage paths.
```

Outputs:

```text
PoC configuration files
Sample table such as image_embeddings
Reusable local environment notes
```

### T3. TableVersion data model

Goal:

```text
Introduce the minimum TableVersion record and persistence model on the Gravitino side.
```

Outputs:

```text
Model type
Persistence schema or repository contract
```

### T4. Single-table version registration API

Goal:

```text
Implement the create path for a single table version entry.
```

Outputs:

```text
Create API
Conflict behavior
Validation behavior
```

### T5. Version lookup API

Goal:

```text
Implement latest-version lookup, version describe, and version history listing.
```

Outputs:

```text
Lookup APIs
Tests for latest and historical reads
```

### T6. Audit and request idempotency

Goal:

```text
Add request correlation, audit persistence, and minimal replay safety.
```

Outputs:

```text
Audit trail
Request identifier behavior
```

### T7. Candidate manifest staging adapter

Goal:

```text
Define or implement the Lance-side staging path for candidate manifests before registration.
```

Outputs:

```text
Staging adapter
Interface to the Gravitino registration path
```

### T8. Single-table commit adapter

Goal:

```text
Wire Lance-side commit flow to Gravitino-backed version registration.
```

Outputs:

```text
Commit adapter
Single-table end-to-end verification
```

### T9. Conflict handling adapter

Goal:

```text
Connect registration conflicts to the existing Lance retry or rebase flow.
```

Outputs:

```text
Conflict translation
Retry or rebase verification
```

### T10. Batch version registration

Goal:

```text
Add atomic multi-table version registration on the Gravitino side.
```

Outputs:

```text
Batch API
Atomicity verification
```

### T11. Multi-table commit adapter

Goal:

```text
Connect multi-table commit orchestration to the Gravitino batch registration path.
```

Outputs:

```text
Batch commit adapter
Multi-table end-to-end verification
```

### T12. Recovery and cleanup strategy

Goal:

```text
Define and validate the minimum recovery behavior for staged-manifest and registration failures.
```

Outputs:

```text
Recovery handling
Observed failure evidence
```

### T13. End-to-end validation scripts

Goal:

```text
Automate or semi-automate the PoC validation paths.
```

Outputs:

```text
Single-table validation script
Conflict validation script
Batch validation script
Recovery validation script
```

### T14. Runbook and final validation report

Goal:

```text
Package the execution notes so another agent or developer can rerun the PoC from scratch.
```

Outputs:

```text
Runbook
Validation report
Final traceability update
```
