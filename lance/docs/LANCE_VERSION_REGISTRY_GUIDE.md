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
# Lance Table Version Registry Usage Guide

## Overview

The Lance Table Version Registry provides atomic version registration for Lance tables, ensuring consistent visibility of table versions across readers and writers.

## Architecture

### Register Pattern

The registry follows the **Register Pattern** where:

1. **Version ownership**: Lance SDK generates version numbers internally
2. **Atomic registration**: Gravitino registers versions via CAS (Compare-And-Swap)
3. **Idempotency**: Safe retries via `idempotencyKey`

```
Writer → Lance SDK write → version N generated
       → Lance SDK writes _versions/N.manifest
       → Writer calls Gravitino registerVersion(N)
       → Gravitino atomically stores (table_id, version, manifest_path)
       → Version N visible to readers
```

## REST API Endpoints

### 1. Register Version

```
POST /lance/v1/table/{tableId}/version/create
```

**Request Body:**
```json
{
  "version": 11,
  "manifest_path": "s3://bucket/table/_versions/11.manifest",
  "manifest_size": 12345,
  "e_tag": "abc123",
  "naming_scheme": "{version}.manifest",
  "metadata": {
    "operation": "append",
    "job_id": "spark-job-001"
  },
  "idempotency_key": "job-123-attempt-1",
  "created_by": "lance-spark-bundle"
}
```

**Success Response (200):**
```json
{
  "table_id": "catalog.schema.table",
  "version": 11,
  "manifest_path": "s3://bucket/table/_versions/11.manifest",
  "status": "created",
  "commit_time": 1704067200000,
  "idempotent": false
}
```

**Conflict Response (409):**
```json
{
  "error": "TableVersionAlreadyExists",
  "message": "table version 11 already exists",
  "retryable": true,
  "currentLatestVersion": 11
}
```

### 2. Get Latest Version

```
GET /lance/v1/table/{tableId}/version/latest
```

**Response:**
```json
{
  "table_id": "catalog.schema.table",
  "version": 11,
  "manifest_path": "s3://bucket/table/_versions/11.manifest",
  "commit_time": 1704067200000
}
```

### 3. Get Specific Version

```
GET /lance/v1/table/{tableId}/version/{version}
```

### 4. Check Version Exists

```
GET /lance/v1/table/{tableId}/version/{version}/exists
```

**Response:**
```json
{
  "exists": true
}
```

### 5. List Versions

```
GET /lance/v1/table/{tableId}/version/list?page_size=20&page_token=10
```

**Response:**
```json
{
  "versions": [
    {"version": 11, ...},
    {"version": 10, ...},
    {"version": 9, ...}
  ],
  "next_page_token": 9,
  "page_size": 20
}
```

## Client Integration

### Using LanceTableVersionClient

```java
// Create client
LanceTableVersionClient client = new LanceTableVersionClient("http://localhost:9101");

// Register version after Lance SDK write
try {
    CreateTableVersionRequest request = CreateTableVersionRequest.builder()
        .version(datasetVersion)        // From Lance SDK
        .manifestPath(manifestPath)      // _versions/{version}.manifest
        .idempotencyKey(jobId + "-attempt-" + attemptId)
        .createdBy("spark-app")
        .build();

    CreateTableVersionResponse response = client.createTableVersion(tableId, request);

    if (response.isIdempotent()) {
        LOG.info("Version {} was already registered (idempotent)", response.getVersion());
    } else {
        LOG.info("Version {} registered successfully", response.getVersion());
    }

} catch (VersionConflictException e) {
    // CAS conflict - another writer registered same version
    LOG.warn("Version conflict: {}", e.getMessage());

    if (e.isRetryable()) {
        // Rebase and retry
        Long currentLatest = e.getCurrentLatestVersion();
        // Lance SDK will generate new version on next write
    }
}
```

### Using LanceVersionRegistrationAdapter

```java
// Create adapter (non-blocking)
LanceVersionRegistrationAdapter adapter =
    new LanceVersionRegistrationAdapter(gravitinoUri, true, "spark-app");

// Register version after Lance SDK write
CreateTableVersionResponse response = adapter.registerVersion(
    tableId,
    tableLocation,
    lanceVersion,
    "append",           // operation type
    jobId,              // null = auto-generate
    tableProperties);   // can be null

// Note: adapter is non-blocking - returns null on failure
// Lance write succeeds regardless of registration outcome
```

## Configuration

### Lance REST Server Configuration

```properties
# Version Registry settings
gravitino.lance-rest.version-registry.enabled = true
gravitino.lance-rest.version-registry.autoRegister = false

# ManifestStore database (PostgreSQL recommended for production)
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:postgresql://host:5432/lance_registry
gravitino.lance-rest.manifest-store.jdbcDriver = org.postgresql.Driver
gravitino.lance-rest.manifest-store.jdbcUser = lance
gravitino.lance-rest.manifest-store.jdbcPassword = secret
gravitino.lance-rest.manifest-store.maxConnections = 20
```

### H2 (Development/Testing)

```properties
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:h2:mem:manifeststore;MODE=MySQL;DB_CLOSE_DELAY=-1
gravitino.lance-rest.manifest-store.jdbcDriver = org.h2.Driver
```

## Concurrency Handling

### CAS (Compare-And-Swap)

Version registration uses database unique constraint `(table_id, version)` for atomic conflict detection:

```sql
-- Database schema
CREATE TABLE lance_table_version (
    id BIGSERIAL PRIMARY KEY,
    table_id VARCHAR(255) NOT NULL,
    version BIGINT NOT NULL,
    manifest_path VARCHAR(512) NOT NULL,
    ...
    CONSTRAINT uq_table_version UNIQUE(table_id, version)
);
```

**When conflict occurs:**
- First registration succeeds
- Subsequent registrations for same `(table_id, version)` fail with 409 Conflict
- Writer can rebase and retry with new version

### Idempotency

Use `idempotencyKey` for safe retries:

```java
String idempotencyKey = jobId + "-attempt-" + attemptId;

// First attempt
response = client.createTableVersion(tableId, request);
// Success, idempotent=false

// Retry with same idempotencyKey
response = client.createTableVersion(tableId, request);
// Success, idempotent=true (same result returned)
```

## Best Practices

### 1. Always Use Idempotency Keys

```java
// Generate unique key per job attempt
String idempotencyKey = sparkContext.getApplicationId()
    + "-" + sparkContext.getAttemptId();
```

### 2. Handle Conflicts Gracefully

```java
try {
    client.createTableVersion(tableId, request);
} catch (VersionConflictException e) {
    if (e.isRetryable()) {
        // Let Lance SDK handle rebase
        // Next write will generate new version
    } else {
        // Fatal conflict - report error
        throw new RuntimeException("Cannot rebase", e);
    }
}
```

### 3. Non-Blocking Registration

For best write performance, use non-blocking adapter:

```java
// Lance SDK write first
Dataset dataset = Dataset.write()
    .uri(location)
    .mode(APPEND)
    .execute();

long version = dataset.version();

// Register version (non-blocking)
adapter.registerVersion(tableId, location, version, "append", null, null);

// Write succeeds regardless of registration outcome
```

### 4. Verify Registration for Critical Operations

```java
// For critical operations, verify registration
CreateTableVersionResponse response = adapter.registerVersion(...);
if (response == null || !response.getStatus().equals("created")) {
    LOG.warn("Version registration may have failed");
    // Optionally retry or abort
}
```

## Integration Examples

### Spark INSERT (Future Integration)

```scala
// In Lance Spark commit handler
val datasetVersion = dataset.version()
val manifestPath = tableLocation + "/_versions/" + datasetVersion + ".manifest"

val request = CreateTableVersionRequest.builder()
    .version(datasetVersion)
    .manifestPath(manifestPath)
    .idempotencyKey(sparkContext.getApplicationId())
    .createdBy("lance-spark-bundle")
    .build()

val client = new LanceTableVersionClient(gravitinoUri)
client.createTableVersion(tableId, request)
```

### Flink Sink

```java
// In Flink Lance sink commit
public void commit(long checkpointId) {
    long lanceVersion = dataset.version();

    adapter.registerVersion(
        tableId,
        tableLocation,
        lanceVersion,
        "append",
        "flink-job-" + checkpointId,
        properties);
}
```

## Troubleshooting

### Version Conflict (409)

**Cause:** Two writers attempting same version simultaneously

**Solution:**
1. Check `currentLatestVersion` in conflict response
2. Lance SDK will auto-rebase on next write
3. Ensure each writer uses unique `idempotencyKey`

### Missing Manifest File

**Cause:** Manifest not written by Lance SDK

**Solution:**
1. Verify Lance SDK write completed successfully
2. Check `_versions/` directory exists
3. Verify storage permissions

### Registration Timeout

**Cause:** Network or database issues

**Solution:**
1. Check database connection health
2. Increase `maxWaitMillis` configuration
3. Retry with same `idempotencyKey`

## Monitoring

### Metrics

| Metric | Description |
|--------|-------------|
| `lance.version.register.success` | Successful registrations |
| `lance.version.register.conflict` | CAS conflicts |
| `lance.version.register.idempotent` | Idempotent re-registrations |
| `lance.version.register.error` | Registration errors |
| `lance.version.latency` | Registration latency |

### SQL Queries

```sql
-- Check latest version for table
SELECT version, manifest_path, commit_time
FROM lance_table_version
WHERE table_id = 'catalog.schema.table'
AND status = 'created' AND deleted_at = 0
ORDER BY version DESC LIMIT 1;

-- Find unregistered manifests (recovery)
SELECT file_path
FROM manifest_files
WHERE file_path LIKE '%_versions/%.manifest'
AND NOT EXISTS (
    SELECT 1 FROM lance_table_version
    WHERE manifest_path = file_path
);

-- Version history
SELECT version, commit_time, created_by, metadata
FROM lance_table_version
WHERE table_id = 'catalog.schema.table'
ORDER BY version DESC;
```

## References

- Design Document: `lance/docs/design/manifeststore-lance-connector-integration-design.md`
- REST Operations: `LanceTableVersionOperations.java`
- Client: `LanceTableVersionClient.java`
- Adapter: `LanceVersionRegistrationAdapter.java`
- Integration Tests: `LanceTableVersionIT.java`