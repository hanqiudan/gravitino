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
# Lance ManifestStore Runbook

This runbook provides operational guidance for the Lance ManifestStore integration.

## Overview

ManifestStore provides version coordination for Lance tables by tracking:
- `table_id` → `version` → `manifest_path` bindings
- Audit trail for all operations
- Consistency verification between files and database records

## Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│                     ManifestStore Architecture                           │
│                                                                          │
│  ┌──────────────┐     ┌──────────────────┐     ┌─────────────────────┐ │
│  │ Spark Engine │────▶│ Lance REST Server│────▶│ Lance Table Storage │ │
│  │              │     │                  │     │                     │ │
│  │ INSERT/UPDATE│     │ Table Operations │     │ .lance files        │ │
│  │ DELETE       │     │ ManifestStore API│     │ _versions/*.manifest│ │
│  └──────────────┘     └──────────────────┘     └─────────────────────┘ │
│                                 │                                        │
│                                 ▼                                        │
│  ┌─────────────────────────────────────────────────────────────────────┐│
│  │                    ManifestStore Database                           ││
│  │  ┌─────────────────────────┐  ┌──────────────────────────────────┐ ││
│  │  │ manifest_store_table_   │  │ manifest_store_audit_log         │ ││
│  │  │ version                 │  │                                  │ ││
│  │  │ - table_id              │  │ - request_id                     │ ││
│  │  │ - version               │  │ - table_id                       │ ││
│  │  │ - manifest_path         │  │ - version                        │ ││
│  │  │ - manifest_size         │  │ - operation_type                 │ ││
│  │  │ - e_tag                 │  │ - result                         │ ││
│  │  │ - request_id            │  │ - timestamp                      │ ││
│  │  │ - created_at            │  │                                  │ ││
│  │  └─────────────────────────┘  └──────────────────────────────────┘ ││
│  └─────────────────────────────────────────────────────────────────────┘│
└─────────────────────────────────────────────────────────────────────────┘
```

## REST API Endpoints

### Base URL
```
http://localhost:9101/v1/manifeststore/tableversion
```

### Endpoints

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/create` | POST | Create new table version |
| `/{tableId}/latest` | GET | Get latest version for table |
| `/{tableId}/version/{version}` | GET | Get specific version |
| `/{tableId}/version/{version}/exists` | GET | Check if version exists |
| `/{tableId}/list` | GET | List all versions for table |

### Create Version Request

```json
POST /v1/manifeststore/tableversion/create
{
  "table_id": "catalog.schema.table",
  "version": 1,
  "manifest_path": "/path/to/_versions/1.manifest",
  "manifest_size": 1024,
  "e_tag": "abc123def456",
  "naming_scheme": "{version}.manifest",
  "request_id": "unique-request-id",
  "created_by": "lance-commit-handler"
}
```

### Response Codes

| Code | Description |
|------|-------------|
| 200 | Success - Version created or idempotent response |
| 400 | Bad Request - Invalid parameters |
| 404 | Not Found - Table does not exist |
| 409 | Conflict - Version already exists with different data |

## Configuration

### Lance REST Server Configuration

```properties
# PostgreSQL configuration (recommended for production)
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:postgresql://host:5432/db?currentSchema=schema
gravitino.lance-rest.manifest-store.jdbcDriver = org.postgresql.Driver
gravitino.lance-rest.manifest-store.jdbcUser = user
gravitino.lance-rest.manifest-store.jdbcPassword = password
gravitino.lance-rest.manifest-store.maxConnections = 10
gravitino.lance-rest.manifest-store.maxWaitMillis = 1000

# H2 in-memory configuration (for testing)
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:h2:mem:manifeststore;MODE=MySQL;DB_CLOSE_DELAY=-1
gravitino.lance-rest.manifest-store.jdbcDriver = org.h2.Driver
gravitino.lance-rest.manifest-store.jdbcUser = sa
gravitino.lance-rest.manifest-store.jdbcPassword = 
```

---

## Operational Procedures

### 1. Starting ManifestStore

ManifestStore is initialized as part of Lance REST Server startup.

**Steps:**
1. Ensure PostgreSQL database is running
2. Configure JDBC URL in `gravitino.conf`
3. Start Lance REST Server

**Verification:**
```bash
curl http://localhost:9101/v1/manifeststore/tableversion/{test-table}/latest
# Expected: 404 if no versions exist, 200 if versions exist
```

### 2. Version Registration Flow

When Lance commits data, the following flow occurs:

```
1. Lance writes data files
2. Create manifest content
3. LanceManifestStoreCommitHandler.handleCommit()
   ├── Check idempotency (request_id)
   ├── Get next version number
   ├── Write manifest file to _versions/
   ├── Register version in ManifestStore
   └── Log audit trail
4. Return CommitResult
```

### 3. Handling Idempotent Requests

If a request with the same `request_id` is received:

1. Check `audit_log` table for existing request
2. If found, return existing version data
3. No new version is created

**SQL Query:**
```sql
SELECT * FROM manifest_store_audit_log 
WHERE request_id = 'unique-request-id';
```

### 4. Handling Version Conflicts

If version already exists with different manifest:

1. Throw `ManifestStoreVersionConflictException`
2. Client can retry with next version number
3. Use `getNextSafeVersion()` to get safe version

**Resolution:**
```java
ConflictHandlingAdapter adapter = new ConflictHandlingAdapter(versionService);
Long safeVersion = adapter.getNextSafeVersion(tableId);
// Retry commit with safeVersion
```

---

## Recovery Procedures

### 1. Orphan Manifest Cleanup

Orphan manifests exist in `_versions/` but not in ManifestStore.

**Detection:**
```bash
# List manifest files
ls -la /path/to/lance/table/_versions/

# Check registered versions
curl http://localhost:9101/v1/manifeststore/tableversion/{tableId}/list
```

**Cleanup:**
```java
ManifestRecoveryHandler handler = new ManifestRecoveryHandler(versionService, auditLogService);
CleanupResult result = handler.cleanupOrphanManifests(tableId, tableLocation);
```

**Manual Cleanup:**
```sql
-- Find unregistered versions
SELECT version FROM manifest_store_table_version WHERE table_id = 'catalog.schema.table';

-- Compare with files in _versions/
-- Delete files not in database (after verification)
```

### 2. Failed Commit Recovery

When a commit fails after staging manifest but before registration:

**Recovery Steps:**
1. Identify failed request_id from audit log
2. Cleanup staging directory
3. Cleanup orphan manifests
4. Retry commit

**Recovery Code:**
```java
ManifestRecoveryHandler handler = new ManifestRecoveryHandler(versionService, auditLogService);
RecoveryResult result = handler.recoverFailedCommit(tableId, tableLocation, requestId);
```

### 3. Consistency Verification

Verify manifest files match ManifestStore records:

```java
ManifestRecoveryHandler handler = new ManifestRecoveryHandler(versionService, auditLogService);
VerificationResult result = handler.verifyConsistency(tableId, tableLocation);

for (ConsistencyIssue issue : result.getIssues()) {
    // Handle each issue based on type:
    // - MISSING_MANIFEST_FILE: Version registered but file missing
    // - UNREGISTERED_MANIFEST: File exists but not registered
    // - SIZE_MISMATCH: Size differs from registered
    // - VERIFY_ERROR: Error during verification
}
```

---

## Troubleshooting

### Issue: Version Conflict (409)

**Symptoms:** Client receives 409 Conflict when creating version

**Cause:** Version already exists with different manifest

**Resolution:**
1. Use `getNextSafeVersion()` to get safe version number
2. Retry commit with safe version
3. Or delete conflicting version if appropriate

### Issue: Missing Manifest File

**Symptoms:** Version registered but manifest file missing on disk

**Cause:** File deleted manually, or disk corruption

**Resolution:**
1. Check audit log for version history
2. If version was committed successfully, file should exist
3. If file truly missing:
   - Mark version as invalid in database
   - Or restore from backup

### Issue: Orphan Manifests

**Symptoms:** Manifest files exist but not in ManifestStore

**Cause:** Commit failed after file creation but before registration

**Resolution:**
1. Run `cleanupOrphanManifests()` to remove
2. Verify file contents before deletion
3. If valid, manually register version

### Issue: Database Connection Failure

**Symptoms:** REST API returns 500, logs show connection errors

**Cause:** PostgreSQL not running, wrong credentials, network issue

**Resolution:**
1. Check PostgreSQL status: `pg_isready`
2. Verify JDBC URL in configuration
3. Check credentials and permissions
4. Check network connectivity

---

## Monitoring

### Key Metrics to Monitor

| Metric | Description | Alert Threshold |
|--------|-------------|-----------------|
| Version count per table | Number of versions | > 1000 (cleanup old versions) |
| Orphan manifest count | Unregistered manifests | > 0 |
| Audit log size | Number of audit entries | > 10000 |
| Failed operations | Audit entries with FAILURE result | > 5 per hour |

### SQL Queries for Monitoring

```sql
-- Version count per table
SELECT table_id, COUNT(*) as version_count 
FROM manifest_store_table_version 
GROUP BY table_id 
ORDER BY version_count DESC;

-- Recent failed operations
SELECT * FROM manifest_store_audit_log 
WHERE result = 'FAILURE' 
ORDER BY timestamp DESC 
LIMIT 20;

-- Orphan detection (requires file listing)
-- Compare database versions with files in _versions/

-- Audit log growth
SELECT COUNT(*) as total_entries FROM manifest_store_audit_log;
```

---

## Backup and Recovery

### Database Backup

```bash
# PostgreSQL backup
pg_dump -U user -d database -t manifest_store_table_version -t manifest_store_audit_log > manifeststore_backup.sql

# Restore
psql -U user -d database < manifeststore_backup.sql
```

### Manifest Files Backup

```bash
# Backup _versions directory
cp -r /path/to/lance/table/_versions/ /backup/location/

# Restore
cp -r /backup/location/_versions/ /path/to/lance/table/
```

---

## Security Considerations

### Access Control

1. REST API should be protected by authentication
2. Database credentials should be stored securely
3. Audit log tracks all operations for accountability

### Data Integrity

1. ETag (MD5 hash) verifies manifest content integrity
2. Size verification detects file corruption
3. Consistency checks validate file-database alignment

---

## References

- Architecture Design: `lance/docs/design/manifeststore-design.md`
- E2E Tests: `lance-rest-server/src/test/java/.../LanceSparkManifestStoreCommitIT.java`
- Commit Handler: `lance-common/src/main/java/.../LanceManifestStoreCommitHandler.java`
- Recovery Handler: `lance-common/src/main/java/.../ManifestRecoveryHandler.java`
- REST Operations: `lance-rest-server/src/main/java/.../ManifestStoreTableVersionOperations.java`