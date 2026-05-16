<!--
  Licensed to the Apache Software Foundation (ASF) under one
  or more contributor license agreements.  See the NOTICE file
  distributed with this work for additional information
  regarding copyright ownership.  The ASF licenses this file
  to you under the Apache License, Version 2.0 (the
  "License"); you may not this file except in compliance
  with the License.  You may obtain a copy of the License at

   http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing,
  software distributed under the License is distributed on an
  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  KIND, either express or implied.  See the License for the
  specific language governing permissions and limitations
  under the License.
-->
# Lance ManifestStore E2E Test Progress Tracker

This document tracks the progress of Spark -> Lance -> ManifestStore end-to-end test implementation.

## Status Legend

- ✅ COMPLETED - Task finished and verified
- 🔄 IN PROGRESS - Currently being worked on
- ⏳ PENDING - Not started yet
- ❌ BLOCKED - Blocked by dependency

---

## Phase 1: Database Configuration (COMPLETED)

### Step 1.1: LanceConfig JDBC Configuration
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/config/LanceConfig.java`
**Changes**:
- Added `MANIFEST_STORE_JDBC_URL_KEY` = "manifest-store.jdbcUrl"
- Added `MANIFEST_STORE_JDBC_DRIVER_KEY` = "manifest-store.jdbcDriver"
- Added `MANIFEST_STORE_JDBC_USER_KEY` = "manifest-store.jdbcUser"
- Added `MANIFEST_STORE_JDBC_PASSWORD_KEY` = "manifest-store.jdbcPassword"
- Added `MANIFEST_STORE_JDBC_MAX_CONNECTIONS_KEY` = "manifest-store.maxConnections"
- Added `MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS_KEY` = "manifest-store.maxWaitMillis"
- Added ConfigEntry for each configuration
- Added getter methods: `getManifestStoreJdbcUrl()`, `getManifestStoreJdbcDriver()`, etc.
**Verification**: Config entries follow Gravitino config pattern

### Step 1.2: SqlSessionFactoryHelper
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/session/ManifestStoreSqlSessionFactoryHelper.java`
**Changes**:
- Created singleton class for MyBatis SqlSessionFactory
- `init(LanceConfig)` method for production use
- `init(jdbcUrl, driver, user, password)` method for test environments
- Registered `ManifestStoreTableVersionMapper`
- Registered `ManifestStoreAuditLogMapper`
- Added `setMapUnderscoreToCamelCase(true)` for e_tag -> eTag mapping
**Verification**: Pattern matches core `SqlSessionFactoryHelper`

### Step 1.3: LanceRESTService Integration
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-rest-server/src/main/java/org/apache/gravitino/lance/LanceRESTService.java`
**Changes**:
- Added import for `ManifestStoreSqlSessionFactoryHelper`
- Added import for `ManifestStoreTableVersionService`
- Added import for `ManifestStoreTableVersionServiceImpl`
- Added `initManifestStoreDatabase(LanceConfig)` method
- Added service injection via HK2 AbstractBinder
- Added `ManifestStoreSqlSessionFactoryHelper.getInstance().close()` in serviceStop()
**Verification**: Service properly initializes database and injects dependencies

### Step 1.4: REST Operations Dependency Injection
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/ManifestStoreTableVersionOperations.java`
**Changes**:
- Changed constructor to accept `ManifestStoreTableVersionService` instead of `ManifestStoreTableVersionMapper`
- Service is injected via HK2 binder
**Verification**: REST operations use injected service

### Step 1.5: Dependencies
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**Files**: 
- `lance-common/build.gradle.kts` - Added `commons-dbcp2`
- `lance-rest-server/build.gradle.kts` - Added `mybatis` and `h2db` for tests
**Verification**: Dependencies resolve correctly

---

## Phase 2: Test Database Setup (COMPLETED)

### Step 2.1: TestDatabaseName Enum
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `integration-test-common/src/test/java/org/apache/gravitino/integration/test/util/TestDatabaseName.java`
**Changes**:
- Added `PG_LANCE_MANIFEST_STORE_IT` enum value
- Added `toString()` override for lowercase name (PostgreSQL requirement)
**Verification**: Enum follows existing pattern

### Step 2.2: PostgreSQL Table Schema
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `LanceSparkManifestStoreCommitIT.java` - `initManifestStorePostgreSQL()` method
**Schema**:
```sql
CREATE TABLE manifest_store_table_version (
  id BIGSERIAL PRIMARY KEY,
  table_id VARCHAR(255) NOT NULL,
  version BIGINT NOT NULL,
  manifest_path VARCHAR(512) NOT NULL,
  manifest_size BIGINT,
  e_tag VARCHAR(64),
  naming_scheme VARCHAR(128),
  metadata VARCHAR(1024),
  status VARCHAR(32),
  created_at BIGINT,
  created_by VARCHAR(128),
  request_id VARCHAR(128),
  deleted_at BIGINT DEFAULT 0,
  CONSTRAINT uq_table_version UNIQUE(table_id, version)
);

CREATE TABLE manifest_store_audit_log (
  id BIGSERIAL PRIMARY KEY,
  request_id VARCHAR(128) NOT NULL,
  table_id VARCHAR(255),
  version BIGINT,
  operator VARCHAR(128),
  job_id VARCHAR(128),
  operation_type VARCHAR(32) NOT NULL,
  result VARCHAR(16) NOT NULL,
  error_code VARCHAR(64),
  payload_digest VARCHAR(128),
  details VARCHAR(512),
  timestamp BIGINT
);

CREATE UNIQUE INDEX idx_audit_request_id ON manifest_store_audit_log(request_id);
```
**Verification**: PostgreSQL syntax correct, constraints match design

---

## Phase 3: E2E Test Implementation (IN PROGRESS)

### Step 3.1: Test Class Framework
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-rest-server/src/test/java/org/apache/gravitino/lance/integration/test/LanceSparkManifestStoreCommitIT.java`
**Changes**:
- Extends `BaseIT` for Gravitino integration test support
- Added PostgreSQL container initialization via `ContainerSuite`
- Added JDBC configuration registration via `registerCustomConfigs()`
- Added Spark session creation with lance-spark-bundle
- Added custom ClassLoader for Lance native resources
**Verification**: Test framework follows existing Spark IT pattern

### Step 3.2: ManifestStore REST API Tests
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `LanceSparkManifestStoreCommitIT.java`
**Test Methods**:

| Method | Status | Description |
|--------|--------|-------------|
| `testManifestStoreRestApiEndpoints` | ✅ | Full REST API cycle: create, get latest, get version, exists check, idempotent, conflict |
| `testManifestStoreRestApiValidation` | ✅ | Request validation: missing fields, invalid version, non-existent table |
| `testManifestStoreDatabaseVerification` | ✅ | Direct PostgreSQL verification: table existence, columns |
| `testSparkDataWriteWithManifestStoreInfrastructure` | ✅ | Spark INSERT + data verification + API accessibility check |

**REST Endpoints Verified**:
| Endpoint | Method | Status |
|----------|--------|--------|
| `/v1/manifeststore/tableversion/create` | POST | ✅ |
| `/v1/manifeststore/tableversion/{tableId}/latest` | GET | ✅ |
| `/v1/manifeststore/tableversion/{tableId}/version/{version}` | GET | ✅ |
| `/v1/manifeststore/tableversion/{tableId}/version/{version}/exists` | GET | ✅ |
| `/v1/manifeststore/tableversion/{tableId}/list` | GET | ✅ |

**HTTP Helper Methods**:
- `getManifestStoreRestUrl()` - Returns ManifestStore REST base URL
- `sendPostRequest(url, body)` - POST with JSON body
- `sendGetRequest(url)` - GET with response body
- `sendGetRequestStatus(url)` - GET returning only status code

### Step 3.3: Spark Data Operations Tests
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `LanceSparkManifestStoreCommitIT.java`
**Test Methods**:

| Method | Status | Description |
|--------|--------|-------------|
| `testSparkDataWriteWithManifestStoreInfrastructure` | ✅ | Spark INSERT + data verification + API accessibility |
| `testMultipleInsertsSequential` | ✅ | 5 sequential INSERTs, verify row count and ordering |
| `testMultipleTablesDataOperations` | ✅ | 3 tables with independent data operations |
| `testCompleteE2EFlow_SparkWrite_ManifestStoreRegistration` | ✅ | Full simulation: Spark write -> ManifestStore registration -> DB verification |
| `testIdempotentVersionRegistrationAcrossWrites` | ✅ | Idempotent request handling, conflict detection |

### Step 3.4: Complete E2E Flow Test
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `LanceSparkManifestStoreCommitIT.java` - `testCompleteE2EFlow_SparkWrite_ManifestStoreRegistration()`
**Test Flow**:
1. Create Lance table via Spark
2. Get table location from Gravitino
3. INSERT data via Spark
4. Create manifest file in `_versions` directory
5. Register version via ManifestStore REST API
6. Verify version in ManifestStore (GET /latest)
7. Write more data, register version 2
8. Verify version history (GET /list)
9. Verify all data readable via Spark
10. Verify database state directly (PostgreSQL queries)

**Verified Components**:
- ✅ Spark data write
- ✅ Lance table creation
- ✅ Gravitino table metadata
- ✅ ManifestStore REST API (POST /create, GET /latest, GET /list)
- ✅ PostgreSQL database (version count, manifest paths, audit logs)
- ✅ Manifest file creation
- ✅ Idempotent request handling
- ✅ Version conflict detection

---

## Phase 4: Lance Commit Integration (COMPLETED)

### Step 4.1: LanceManifestStoreCommitHandler Implementation
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/handler/LanceManifestStoreCommitHandler.java`
**Implementation**:
- Created commit handler coordinating Lance commit flow with ManifestStore
- `handleCommit(tableId, tableLocation, manifestContent, requestId)` - main commit method
- `handleCommitFromExistingManifest(tableId, manifestPath, requestId)` - commit from existing file
- Commit flow: Get next version → Create manifest path → Write manifest → Register version → Log audit
- `CommitResult` class with requestId, version, manifestPath, manifestSize, eTag, idempotent flag
**Verification**: Handler follows Catalog Intercept Commit pattern from design

### Step 4.2: Commit Handler Unit Tests
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/test/java/org/apache/gravitino/lance/common/handler/TestLanceManifestStoreCommitHandler.java`
**Tests**: 18 unit tests
- Success flow with manifest file creation
- Idempotent request handling (replay detection)
- Sequential versions (v1 → v2)
- Version conflict detection
- Auto-generated requestId
- Invalid argument validation
- Commit from existing manifest file
- Constructor validation
- CommitResult factories and toString

---

## Phase 5: Recovery and Cleanup (COMPLETED)

### Step 5.1: ManifestRecoveryHandler Implementation
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/handler/ManifestRecoveryHandler.java`
**Implementation**:
- `cleanupOrphanManifests()` - Remove manifests in _versions directory not registered in ManifestStore
- `cleanupStagingDirectory()` - Clean staged files from _staging directory
- `verifyConsistency()` - Check consistency between files and ManifestStore records
- `recoverFailedCommit()` - Full recovery after commit failure
- Consistency issue types: MISSING_MANIFEST_FILE, UNREGISTERED_MANIFEST, SIZE_MISMATCH, VERIFY_ERROR
- Result classes: CleanupResult, VerificationResult, RecoveryResult, ConsistencyIssue
**Verification**: Handler provides complete recovery capabilities for failed commits

### Step 5.2: Recovery Handler Unit Tests
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/test/java/org/apache/gravitino/lance/common/handler/TestManifestRecoveryHandler.java`
**Tests**: 24 unit tests
- Cleanup orphan manifests (no dir, no orphans, with orphans, all orphans)
- Cleanup staging directory (no dir, with files, filtering .manifest and .tmp)
- Verify consistency (no dir, consistent, missing file, size mismatch, unregistered, multiple issues)
- Recover failed commit (success, no files to clean)
- Constructor validation
- All result class factories and toString methods

---

## Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────┐
│                         Test Flow                                    │
│                                                                      │
│  1. PostgreSQL Container (ContainerSuite)                           │
│     └─────────────────────────────────────────────────────────────▶ │
│     Tables: manifest_store_table_version, manifest_store_audit_log  │
│                                                                      │
│  2. Gravitino Server (BaseIT)                                       │
│     └─────────────────────────────────────────────────────────────▶ │
│     Config: gravitino.lance-rest.manifest-store.jdbcUrl = pg_url    │
│                                                                      │
│  3. Lance REST Server (Auxiliary Service)                           │
│     ├── /v1/table/* (Lance Table Ops)                               │
│     ├── /v1/namespace/* (Lance Namespace Ops)                       │
│     └── /v1/manifeststore/tableversion/* (ManifestStore REST API)   │
│     └─────────────────────────────────────────────────────────────▶ │
│     ManifestStoreSqlSessionFactoryHelper -> PostgreSQL              │
│                                                                      │
│  4. Spark Session                                                   │
│     ├── Catalog: lance (LanceNamespaceSparkCatalog)                 │
│     ├── URI: http://localhost:9101/lance                            │
│     └─────────────────────────────────────────────────────────────▶ │
│     lance-spark-bundle-3.5_2.12-0.2.0.jar                            │
│                                                                      │
│  5. Data Flow                                                       │
│     Spark INSERT → Lance REST → Lance Table → ManifestStore         │
│                         ↓                                            │
│     LanceManifestStoreCommitHandler (version registration)          │
│                         ↓                                            │
│     ManifestRecoveryHandler (cleanup/recovery on failure)           │
│                                                                      │
└─────────────────────────────────────────────────────────────────────┘
```

---

## Phase 6: Lance SDK Integration (COMPLETED)

### Step 6.1: ManifestStoreIntegrationAdapter Implementation
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/integration/ManifestStoreIntegrationAdapter.java`
**Implementation**:
- Integration adapter bridging Lance REST Server operations with ManifestStore
- `registerVersionAfterCreate()` - Register version after table creation
- `registerVersionAfterAlter()` - Register version after table alteration
- `generateManifestContent()` - Generate JSON manifest based on table metadata
- `writeManifestFile()` - Write manifest to _versions directory
- Configuration-driven enable/disable via JDBC URL presence
**Verification**: Non-blocking integration - registration failure does not prevent operations

### Step 6.2: GravitinoLanceTableOperations Integration
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/main/java/org/apache/gravitino/lance/common/ops/gravitino/GravitinoLanceTableOperations.java`
**Changes**:
- Added `manifestStoreAdapter` field with getter/setter methods
- Modified `createTable()` - Register version in ManifestStore after successful creation
- Modified `alterTable()` - Register version in ManifestStore after successful alteration
- Auto-generates requestId using UUID.randomUUID()
- Extracts version from `LANCE_TABLE_VERSION` table property
- Non-blocking: ManifestStore registration failure logged as warning, operation continues
**Verification**: Integration follows existing patterns, graceful degradation on failure

### Step 6.3: Integration Adapter Unit Tests
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance-common/src/test/java/org/apache/gravitino/lance/common/integration/TestManifestStoreIntegrationAdapter.java`
**Tests**: 18 unit tests
- registerVersionAfterCreate success/disabled/blank inputs/auto requestId
- registerVersionAfterAlter success/disabled
- generateManifestContent JSON format validation
- writeManifestFile directory creation and content
- isEnabled configuration tests
- setEnabled manual control

### Step 6.4: Runbook Documentation
**Status**: ✅ COMPLETED
**Date**: 2026-05-15
**File**: `lance/MANIFESTSTORE_RUNBOOK.md`
**Content**:
- Architecture overview with diagram
- REST API endpoints reference (5 endpoints)
- Configuration guide (PostgreSQL and H2)
- Operational procedures (start, version registration, idempotent handling, conflict resolution)
- Recovery procedures (orphan cleanup, staging cleanup, consistency verification, failed commit recovery)
- Troubleshooting guide (version conflict, missing manifest, orphan manifests, connection failure)
- Monitoring metrics and SQL queries
- Backup and recovery procedures
- Security considerations
- Reference links to design docs and source files

---

## Final Summary

### 当前状态

| Phase | Description | Status |
|-------|-------------|--------|
| Phase 1 | Database Configuration | ✅ COMPLETED |
| Phase 2 | Test Database Setup | ✅ COMPLETED |
| Phase 3 | E2E Test Implementation | ✅ COMPLETED |
| Phase 4 | Commit Adapters | ✅ COMPLETED |
| Phase 5 | Recovery and Cleanup | ✅ COMPLETED |
| Phase 6 | Lance Connector Integration | ✅ COMPLETED |
| Phase 7 | LanceTableVersionClient | ✅ COMPLETED |
| Phase 8 | E2E Validation (LanceTableVersionIT) | ✅ ENABLED |

### 架构更新：Register Pattern (方案七)

经过 Lance SDK 调研（详见 `lance/docs/design/manifeststore-lance-connector-integration-design.md`），
确定采用 Register Pattern 而非 Reserve-Confirm Pattern：

**调研结论**:
- Lance SDK 不支持外部版本号指定
- manifest 文件命名固定为 `_versions/{version}.manifest`
- 版本号由 Lance SDK 内部生成

**Register Pattern 流程**:
```
1. Writer 通过 Lance SDK 写入数据
2. Lance SDK 自然生成版本号 N
3. Lance SDK 写入 manifest 到 _versions/N.manifest
4. Writer 向 Gravitino 注册版本 N
5. Gravitino 原子登记 version -> manifest_path
6. 版本 N 正式生效，后续读取可见
```

**核心设计**:
- 版本号归属权：Lance SDK（Gravitino 仅负责登记）
- CAS并发控制：数据库唯一约束 `(table_id, version)`
- 幂等性：`idempotencyKey` 保证重试安全

### Total Implementation

- **Source Files**: 15+ new files
- **Test Files**: 8 test classes
- **Total Tests**: 143+ tests
- **Documentation**: 4 documents (WORKLOG, E2E_TEST_PROGRESS, MANIFESTSTORE_RUNBOOK, design)

### Key Components (Register Pattern)

| Component | Purpose |
|-----------|---------|
| LanceTableVersionService | Version registration and retrieval (NEW) |
| LanceTableVersionMapper | MyBatis mapper for lance_table_version |
| LanceTableVersionPO | Persistent object for version records |
| LanceTableVersionOperations | REST API endpoints: /lance/v1/table/{id}/version/* |
| LanceTableVersionClient | HTTP client for version registration calls |
| ManifestStoreSqlSessionFactoryHelper | MyBatis SqlSessionFactory singleton |
| LanceConfig | JDBC configuration for ManifestStore database |

### Deprecated Components (Old Reserve-Confirm Pattern)

| Component | Status | Replacement |
|-----------|--------|-------------|
| ManifestStoreTableVersionService | ❌ DEPRECATED | LanceTableVersionService |
| ManifestStoreAuditLogService | ❌ DEPRECATED | Removed (audit in service layer) |
| LanceManifestStoreCommitHandler | ❌ DEPRECATED | Writer calls LanceTableVersionClient directly |
| ManifestStoreIntegrationAdapter | ❌ DEPRECATED | Removed (integration at Lance SDK level) |
| ManifestStoreTableVersionOperations | ❌ DEPRECATED | LanceTableVersionOperations |

---

## Configuration Reference

### Lance REST Server Configuration
```properties
# PostgreSQL configuration
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:postgresql://host:5432/db?currentSchema=schema
gravitino.lance-rest.manifest-store.jdbcDriver = org.postgresql.Driver
gravitino.lance-rest.manifest-store.jdbcUser = root
gravitino.lance-rest.manifest-store.jdbcPassword = root
gravitino.lance-rest.manifest-store.maxConnections = 10
gravitino.lance-rest.manifest-store.maxWaitMillis = 1000

# Default (H2 in-memory)
gravitino.lance-rest.manifest-store.jdbcUrl = jdbc:h2:mem:manifeststore;MODE=MySQL;DB_CLOSE_DELAY=-1
gravitino.lance-rest.manifest-store.jdbcDriver = org.h2.Driver
```

---

## Run Instructions

```bash
# Prerequisites
export JAVA_HOME=/path/to/java
export GRAVITINO_LANCE_SPARK_BUNDLE_JAR=/path/to/lance-spark-bundle-3.5_2.12-0.2.0.jar

# Run tests
cd gravitino
./gradlew :lance:lance-rest-server:test \
  --tests "LanceSparkManifestStoreCommitIT"
```