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
# Local PoC Runbook for Lance ManifestStore Validation

This directory holds the reproducible local runtime assets for the Gravitino to Lance ManifestStore validation work.

## Current status

- WSL bootstrap is complete in distro `gravitino-ubuntu2204`.
- Repository-level Gradle verification is still blocked by plugin implementation artifact downloads on the current network path.
- The files in this directory are prepared so that the next agent can continue as soon as packaging or a prebuilt distribution is available.

## Naming convention

The local PoC uses the following default metadata layout:

```text
metalake: lance_manifeststore_poc
catalog:  lance_manifeststore_catalog
schema:   ai_assets
table:    image_embeddings
table:    registered_image_embeddings
```

## Local runtime root

Unless overridden by environment variables, all temporary runtime artifacts are placed under:

```text
/mnt/d/project/gravitino/.tmp/lance-manifeststore-poc
```

Expected layout:

```text
.tmp/lance-manifeststore-poc/
  conf/
  logs/
  meta/
  warehouse/
```

## Files in this directory

- `gravitino.conf.sample`: minimal embedded Gravitino plus Lance REST sample config
- `gravitino-lance-rest-server.conf.sample`: standalone Lance REST sample config
- `prepare-local-layout.sh`: creates the local runtime layout under `.tmp`
- `bootstrap-metadata.sh`: creates the metalake, catalog, schema, and sample Lance table metadata through Gravitino REST
- `verify-rest-endpoints.sh`: smoke-checks both Gravitino REST and Lance REST endpoints for the sample namespace

## Recommended execution flow

1. Enter the WSL distro.

   ```bash
   wsl -d gravitino-ubuntu2204
   ```

2. Prepare the local runtime layout.

   ```bash
   cd /mnt/d/project/gravitino
   bash dev/lance-manifeststore-poc/local-poc/prepare-local-layout.sh
   ```

3. Copy one of the sample configuration files into the actual Gravitino runtime `conf/` directory after the distribution package is available.

   Embedded mode:

   ```bash
   cp dev/lance-manifeststore-poc/local-poc/gravitino.conf.sample \
     distribution/package/conf/gravitino.conf
   ```

   Standalone Lance REST mode:

   ```bash
   cp dev/lance-manifeststore-poc/local-poc/gravitino-lance-rest-server.conf.sample \
     distribution/package/conf/gravitino-lance-rest-server.conf
   ```

4. Replace the placeholder tokens in the copied config files:

   ```text
   __POC_ROOT__
   __POC_METALAKE__
   __GRAVITINO_URI__
   ```

5. Start Gravitino and the Lance REST service.

   Embedded mode:

   ```bash
   cd distribution/package
   ./bin/gravitino.sh start
   ```

   Standalone Lance REST mode:

   ```bash
   cd distribution/package
   ./bin/gravitino.sh start
   ./bin/gravitino-lance-rest-server.sh start
   ```

6. Bootstrap the sample metadata and directories.

   ```bash
   cd /mnt/d/project/gravitino
   bash dev/lance-manifeststore-poc/local-poc/bootstrap-metadata.sh
   ```

7. Run the smoke checks.

   ```bash
   cd /mnt/d/project/gravitino
   bash dev/lance-manifeststore-poc/local-poc/verify-rest-endpoints.sh
   ```

## What this runbook validates

- Gravitino can manage the target metalake, catalog, schema, and Lance table metadata.
- Lance REST can resolve the same namespace tree using the catalog and schema created in Gravitino.
- The sample layout is stable enough for follow-up work on ManifestStore-specific adaptation and integration tests.

## What is intentionally deferred

- Producing a fully packaged Gravitino distribution in this environment
- Creating real Lance data files through an Arrow stream write path
- Implementing the actual ManifestStore adaptation code

Those steps depend on unblocking the current Gradle plugin download issue first.
