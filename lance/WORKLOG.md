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
# Lance ManifestStore PoC Implementation Worklog

This document tracks the implementation progress of the Lance ManifestStore PoC for Gravitino.

## Implementation Timeline

### 2026-05-15 - Session 3

#### T13: ManifestStore REST API E2E Tests - COMPLETED
- Added ManifestStore REST API endpoint tests to `LanceSparkManifestStoreCommitIT.java`:
  - `testManifestStoreRestApiEndpoints` - Full REST API validation:
    - Create version via POST /create
    - Get latest version via GET /{tableId}/latest
    - Get specific version via GET /{tableId}/version/{version}
    - Check version existence via GET /{tableId}/version/{version}/exists
    - Idempotent request handling
    - Version conflict detection (409 response)
    - Sequential version creation (v1 -> v2)
  - `testManifestStoreRestApiValidation` - Request validation tests:
    - Missing table_id (400)
    - Invalid version (negative) (400)
    - Missing manifest_path (400)
    - Non-existent table (404)
  - `testManifestStoreDatabaseVerification` - Direct PostgreSQL verification:
    - Table existence check
    - Column structure verification
    - Schema correctness
  - `testSparkDataWriteWithManifestStoreInfrastructure` - Spark write + API accessibility
  - `testMultipleInsertsSequential` - 5 sequential INSERTs verification
  - `testMultipleTablesDataOperations` - 3 tables with independent operations
  - `testCompleteE2EFlow_SparkWrite_ManifestStoreRegistration` - Full E2E simulation:
    - Spark INSERT -> Lance table creation
    - Manifest file creation
    - ManifestStore REST API registration
    - PostgreSQL database verification
    - Version history verification
    - Idempotent handling
    - Conflict detection
  - `testIdempotentVersionRegistrationAcrossWrites` - Idempotent + conflict tests

Key HTTP helper methods added:
- `getManifestStoreRestUrl()` - ManifestStore REST base URL
- `sendPostRequest()` - POST with JSON body
- `sendGetRequest()` - GET with response body
- `sendGetRequestStatus()` - GET with status code only

REST API endpoints verified:
- POST /v1/manifeststore/tableversion/create
- GET /v1/manifeststore/tableversion/{tableId}/latest
- GET /v1/manifeststore/tableversion/{tableId}/version/{version}
- GET /v1/manifeststore/tableversion/{tableId}/version/{version}/exists
- GET /v1/manifeststore/tableversion/{tableId}/list

Complete E2E flow tested:
1. Spark creates Lance table
2. Spark writes data (INSERT)
3. Manifest file created in Lance `_versions` directory
4. Version registered in ManifestStore via REST API
5. Multiple versions tracked (v1, v2)
6. PostgreSQL stores version records with manifest paths
7. All data readable via Spark SELECT

#### PostgreSQL Database Configuration for ManifestStore - COMPLETED
- Added ManifestStore JDBC configuration entries to `LanceConfig.java`:
  - `MANIFEST_STORE_JDBC_URL` - JDBC URL (default: H2 in-memory)
  - `MANIFEST_STORE_JDBC_DRIVER` - Driver class (default: org.h2.Driver)
  - `MANIFEST_STORE_JDBC_USER` / `MANIFEST_STORE_JDBC_PASSWORD` - Credentials
  - `MANIFEST_STORE_JDBC_MAX_CONNECTIONS` / `MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS` - Pool settings
- Created `ManifestStoreSqlSessionFactoryHelper.java` - Singleton factory for MyBatis SqlSessionFactory
- Updated `LanceRESTService.java`:
  - Initialize ManifestStore database in `serviceInit()`
  - Inject `ManifestStoreTableVersionService` via HK2 binder
  - Close database connection in `serviceStop()`
- Updated `ManifestStoreTableVersionOperations.java` - Use injected service instead of direct mapper
- Added `commons-dbcp2` dependency to `lance-common/build.gradle.kts`
- Added `PG_LANCE_MANIFEST_STORE_IT` to `TestDatabaseName.java`
- Updated `LanceSparkManifestStoreCommitIT.java` to use PostgreSQL container:
  - Start PostgreSQL container via ContainerSuite
  - Create schema and initialize tables (PostgreSQL syntax)
  - Configure LanceConfig with PostgreSQL JDBC URL before starting Gravitino

Key changes:
- ManifestStore now uses PostgreSQL for E2E tests (production-ready database)
- LanceRESTService properly initializes database and injects services
- REST operations use dependency injection for better testability

#### T13: Integration Test for Single-Table Commit - COMPLETED
- Created `TestSingleTableCommitIT.java` - 8 integration tests
- Added H2 dependency to `lance-common/build.gradle.kts`
- Fixed MyBatis SQL Provider Factory parameter binding issues
- Fixed SQL providers to use no-argument methods for proper MyBatis binding
- Added `setMapUnderscoreToCamelCase(true)` for proper column name mapping
- Used H2 MySQL mode for `ON DUPLICATE KEY UPDATE` support
- All tests pass: `BUILD SUCCESSFUL in 1m 8s`

Integration test covers:
- `testCommitTableVersion_Success` - full commit flow with file verification
- `testCommitTableVersion_Idempotent` - request replay handling
- `testCommitTableVersion_VersionConflict` - conflict detection
- `testCommitTableVersion_SequentialVersions` - version ordering
- `testCommitTableVersionFromFile_Success` - commit from existing file
- `testGetLatestVersion_AfterCommit` - version retrieval
- `testVersionExists_AfterCommit` - existence check
- `testConflictHandling_GetNextSafeVersion` - next safe version calculation

Key fixes:
1. MyBatis SQL Provider methods should not accept parameters - MyBatis extracts parameters from mapper method annotations
2. H2 needs `MODE=MySQL` to support `ON DUPLICATE KEY UPDATE` syntax
3. Column name mapping requires `mapUnderscoreToCamelCase` for `e_tag` -> `eTag` conversion

#### Service Implementation Updates
- Updated `ManifestStoreTableVersionServiceImpl.java` to support both:
  - Direct mapper injection (for unit tests with mocks)
  - SqlSessionFactory injection (for integration tests with real DB)
- Updated `ManifestStoreAuditLogServiceImpl.java` similarly for dual constructor support

#### T13 Preparation: Spark E2E Test Framework - COMPLETED
- Created `LanceSparkManifestStoreCommitIT.java` - Spark + Lance + ManifestStore E2E test framework
- Added mybatis and h2db dependencies to lance-rest-server build.gradle.kts
- Test framework includes:
  - `testInsertWithManifestStoreInfrastructure` - basic INSERT flow validation
  - `testConcurrentInsertInfrastructure` - concurrent write test framework
  - `testBatchInsertInfrastructure` - batch write test framework
  - `testSelectFromEmptyTable` - empty table read
  - `testSelectWithFilter` - filter query

Key TODOs for full E2E integration:
- LanceConfig needs ManifestStore database configuration support
- LanceRESTService needs SqlSessionFactory initialization
- ManifestStoreTableVersionOperations needs to use configured database
- T11: Wire commit flow to ManifestStore API

### 2026-05-14 - Session 2 (Continued from previous session)

#### T10: Batch Version Registration - COMPLETED
- Created `BatchTableVersionAdapter.java` - atomic multi-table registration
- Created `BatchException.java` - batch failure exception wrapper
- Created `TestBatchTableVersionAdapter.java` - 10 unit tests
- All tests pass: `BUILD SUCCESSFUL in 1m 41s`

Batch operation flow:
1. Validate all entries
2. Pre-check conflicts for all tables
3. Stage all manifests
4. Register all versions atomically
5. Commit all manifests
6. Log audit trail

Tests cover:
- Success with multiple entries
- Idempotent request handling
- Conflict detection
- Validation error handling
- Empty/invalid entries
- BatchEntry construction
- BatchResult success/idempotent

#### T9: Conflict Handling Adapter - COMPLETED
- Created `ConflictHandlingAdapter.java` - version conflict detection and resolution
- Created `TestConflictHandlingAdapter.java` - 14 unit tests
- All tests pass: `BUILD SUCCESSFUL in 1m 56s`

Conflict resolution strategies:
- FAIL_FAST - Immediately throw exception on conflict (default)
- RETRY - Retry with incremented version number
- OVERWRITE - Force overwrite existing version
- WAIT_AND_RETRY - Wait and retry multiple times

Tests cover:
- Conflict detection (no conflict, version exists, version less than latest)
- Resolution strategies (FAIL_FAST, RETRY, OVERWRITE)
- getNextSafeVersion (no existing, with existing)
- isVersionSafe (true, false)
- Constructor validation
- Argument validation

#### T8: Single-table Commit Adapter - COMPLETED
- Created `SingleTableCommitAdapter.java` - Catalog Intercept Commit pattern implementation
- Created `CommitException.java` - commit failure exception wrapper
- Created `TestSingleTableCommitAdapter.java` - 7 unit tests
- Added `mockito-junit-jupiter` to libs.versions.toml
- All tests pass: `BUILD SUCCESSFUL in 1m 36s`

Commit flow:
1. Stage candidate manifest (ManifestStagingAdapter)
2. Validate manifest size and integrity
3. Check for version conflicts
4. Register version with Gravitino (ManifestStoreTableVersionService)
5. Commit manifest to final location
6. Log audit trail

Tests cover:
- `testCommitTableVersion_Success` - full successful commit flow
- `testCommitTableVersion_Idempotent` - request already processed
- `testCommitTableVersion_VersionConflict` - conflict detection and abort
- `testCommitTableVersion_ValidationError` - validation failure handling
- `testCommitTableVersionFromFile_Success` - commit from file
- `testCommitTableVersion_InvalidArguments` - argument validation
- `testCommitTableVersionFromFile_InvalidArguments` - source path validation

#### T7: Manifest Staging Adapter Tests - COMPLETED
- Created `TestLocalManifestStagingAdapter.java` with 18 unit tests
- Fixed Spotless formatting violations
- Fixed Error Prone `DefaultCharset` warnings by using `StandardCharsets.UTF_8`
- All tests pass: `BUILD SUCCESSFUL in 1m 22s`

## Test Summary

Total tests implemented: 143 tests
- T3: 15 tests (ManifestStoreTableVersionService)
- T7: 18 tests (LocalManifestStagingAdapter)
- T8: 7 tests (SingleTableCommitAdapter)
- T9: 14 tests (ConflictHandlingAdapter)
- T10: 10 tests (BatchTableVersionAdapter)
- T12 Recovery Handler: 24 tests (ManifestRecoveryHandler)
- T12 Commit Handler Tests: 18 tests (LanceManifestStoreCommitHandler)
- T14 Integration Adapter: 18 tests (ManifestStoreIntegrationAdapter)
- T13: 8 tests (Integration Test - TestSingleTableCommitIT)
- T13 E2E: 19 tests (Spark + ManifestStore E2E - LanceSparkManifestStoreCommitIT)
  - ManifestStore REST API tests: 3 tests
  - Spark data operations tests: 6 tests
  - Complete E2E flow tests: 2 tests
  - Infrastructure tests: 8 tests (from earlier session)

Tests cover:
- `testStageManifest` - staging manifest from byte array
- `testStageManifestFromFile` - staging from existing file
- `testGetStagingPath` - path generation
- `testGetFinalPath` - final path generation
- `testValidateManifest` - validation (exists, not exists, empty)
- `testCalculateETag` - MD5 ETag calculation
- `testCommitManifest` - move staging to final
- `testAbortManifest` - cleanup staging
- `testStagedManifestExists_True` - existence check
- `testStagedManifestExists_False` - non-existence check
- `testConfigure` - adapter configuration
- `testConfigure_NullStorageType` - default storage type
- `testTableIdSanitization` - `$` to `/` conversion
- `testInvalidArguments` - validation of null/empty inputs

### 2026-05-14 - Session 1 (Before context compaction)

#### T1-T4: Core Infrastructure - COMPLETED
- `ManifestStoreTableVersionPO.java` - persistent object
- `ManifestStoreTableVersionMapper.java` - MyBatis mapper
- `ManifestStoreTableVersionService.java` - service interface
- `ManifestStoreTableVersionServiceImpl.java` - implementation with idempotency and conflict detection

#### T5: REST Request Model - COMPLETED
- `CreateTableVersionRequest.java` - REST request model

#### T6: REST Endpoints - COMPLETED
- `ManifestStoreTableVersionOperations.java` - JAX-RS endpoints
- POST /create, GET /latest, GET /version/{version}, GET /exists, GET /list

#### T3: Unit Tests - COMPLETED
- `TestManifestStoreTableVersionService.java` - 15 tests passing
- Tests cover create, idempotency, conflict, validation scenarios

#### Infrastructure Setup - COMPLETED
- Added mockito dependency to `lance-common/build.gradle.kts`
- Fixed StreamResourceLeak warnings in `LocalManifestStagingAdapter.java`
- Fixed Preconditions syntax error

### 2026-05-15 - Session 4

#### T12: Recovery and Cleanup Strategy - COMPLETED
- Created `ManifestRecoveryHandler.java` - recovery and cleanup handler
- Created `TestManifestRecoveryHandler.java` - 24 unit tests
- Recovery capabilities:
  - `cleanupOrphanManifests()` - Remove manifests not registered in ManifestStore
  - `cleanupStagingDirectory()` - Clean staged files from failed commits
  - `verifyConsistency()` - Check consistency between files and ManifestStore records
  - `recoverFailedCommit()` - Full recovery after commit failure
- Consistency issue types:
  - MISSING_MANIFEST_FILE - Version registered but file missing
  - UNREGISTERED_MANIFEST - File exists but version not registered
  - SIZE_MISMATCH - File size differs from registered size
  - VERIFY_ERROR - Error during verification
- Result classes:
  - CleanupResult - cleanup operation result with count and paths
  - VerificationResult - consistency verification result with issues
  - RecoveryResult - recovery operation result
  - ConsistencyIssue - individual consistency issue

Tests cover:
- Cleanup orphan manifests (no dir, no orphans, with orphans, all orphans)
- Cleanup staging directory (no dir, with files, filtering)
- Verify consistency (no dir, consistent, missing file, size mismatch, unregistered, multiple issues)
- Recover failed commit (success, no files, cleanup combined)
- Constructor validation
- Result class factories and toString methods

#### LanceManifestStoreCommitHandler Tests - COMPLETED
- Created `TestLanceManifestStoreCommitHandler.java` - 18 unit tests
- Tests cover:
  - `testHandleCommit_Success` - full successful commit flow
  - `testHandleCommit_Idempotent` - request replay handling
  - `testHandleCommit_SequentialVersions` - version ordering
  - `testHandleCommit_VersionConflict` - conflict detection
  - `testHandleCommit_WithGeneratedRequestId` - auto-generated requestId
  - `testHandleCommit_InvalidArguments` - argument validation
  - `testHandleCommitFromExistingManifest_Success` - commit from file
  - `testHandleCommitFromExistingManifest_NonExistingFile` - missing file
  - `testHandleCommitFromExistingManifest_InvalidArguments` - validation
  - Constructor validation tests
  - CommitResult factory and toString tests

## Pending Tasks

### T14: Runbook Documentation - COMPLETED
- Created `MANIFESTSTORE_RUNBOOK.md` - operational guidance document

### T15: Lance Connector Integration - NEEDS REFACTORING

**架构问题发现**：
之前实现的 `ManifestStoreIntegrationAdapter` 存在架构错误：
- 位置：Lance REST Server 层（事后记录）
- 流程：Lance SDK 先写入 → ManifestStore 事后记录
- 问题：违背方案五设计（ManifestStore 应作为版本生效 gatekeeper）

**正确设计**：
参见 `docs/design/manifeststore-lance-connector-integration-design.md`

正确流程：
```
1. 查询 ManifestStore 获取最新版本
2. 计算下一版本号
3. 预占版本 (PENDING) ← ManifestStore 控制版本分配
4. Lance SDK 写入
5. 确认版本生效 (ACTIVE)
```

**已删除文件**：
- `ManifestStoreIntegrationAdapter.java` (架构错误)
- `TestManifestStoreIntegrationAdapter.java` (架构错误)
- 已恢复 `GravitinoLanceTableOperations.java` 到原始状态

**下一步**：
- 调研 Lance SDK 是否支持外部版本号
- 实现版本预占 REST API
- 在 Lance connector 层正确集成

### T16: 正确架构设计文档 - COMPLETED
- Created `docs/design/manifeststore-lance-connector-integration-design.md`
- 分析了 Lance connector 提交流程
- 设计了正确的版本预占架构
- 定义了版本状态模型 (PENDING → ACTIVE)
- 规划了并发冲突处理流程

### T17: 分批提交方案 - COMPLETED
- Created `docs/BATCH_COMMIT_PLAN.md`
- 整理了已完成修改清单
- 定义了可提交/需重构/需删除的文件
- 规划了正确的实现路线

## Pending Tasks

### T18: Lance SDK 版本控制调研 - COMPLETED

**调研时间**: 2026-05-15
**调研结论**:

| 问题 | 结论 |
|------|------|
| Lance SDK 是否支持外部指定版本号？ | ❌ 不支持 |
| manifest 文件命名是否可自定义？ | ❌ 不可自定义 |
| ExternalManifestCommitHandler？ | ❌ 未发现 |

**Lance SDK API 分析**:
```java
Dataset.write()
    .allocator(...)
    .schema(...)
    .uri(location)
    .mode(CREATE)
    .storageOptions(...)
    .execute();  // 没有 .version() 参数

long version = dataset.version();  // 版本在写入后获取
```

**推荐适配方案**: 混合版本映射
- ManifestStore 版本和 Lance 内部版本分开管理
- 增加映射关系字段 `lance_internal_version`
- 读取时通过映射找到 Lance manifest

**已更新设计文档**: `docs/design/manifeststore-lance-connector-integration-design.md`

### T19: 版本预占流程实现 - IN PROGRESS

**已完成部分**:

#### 1. 数据模型扩展
- `ManifestStoreTableVersionPO.java`:
  - 新增 `lanceInternalVersion` 字段（Lance SDK 内部版本映射）
  - 新增 `Status` 枚举（PENDING/ACTIVE/DELETED）
  - 新增 setter 方法用于版本确认更新
  - 更新 Builder 支持 `lanceInternalVersion`

#### 2. 请求模型
- 新增 `ReserveVersionRequest.java`:
  - table_id, version, request_id, created_by
  - 用于版本预占（PENDING 状态）

- 新增 `ConfirmVersionRequest.java`:
  - version, manifest_path, manifest_size, e_tag
  - lance_internal_version, naming_scheme, metadata
  - 用于版本确认（PENDING → ACTIVE）

#### 3. Service 接口扩展
- `ManifestStoreTableVersionService.java`:
  - 新增 `reserveVersion()` - 预占版本
  - 新增 `confirmVersion()` - 确认生效
  - 新增 `getLatestActiveVersion()` - 获取最新 ACTIVE 版本
  - 新增 `getNextVersionToReserve()` - 获取下一可用版本号

#### 4. Service 实现
- `ManifestStoreTableVersionServiceImpl.java`:
  - 实现 `reserveVersion()` - 创建 PENDING 状态记录
  - 实现 `confirmVersion()` - 更新为 ACTIVE 状态并填充映射字段
  - 实现 `getLatestActiveVersion()` - 只查询 ACTIVE 版本
  - 实现 `getNextVersionToReserve()` - 计算下一版本号

#### 5. Mapper 扩展
- `ManifestStoreTableVersionMapper.java`:
  - 新增 `selectLatestActiveVersionByTableId()` - 查询最新 ACTIVE 版本
  - 新增 `updateVersionStatusAndPath()` - 更新状态和映射字段

- `ManifestStoreTableVersionSQLProviderFactory.java`:
  - 更新所有 INSERT SQL 包含 `lance_internal_version` 字段
  - 新增 `selectLatestActiveVersionByTableId()` SQL
  - 新增 `updateVersionStatusAndPath()` SQL

#### 待完成:
- REST API 端点: POST /reserve, POST /confirm
- Lance connector 集成
- 数据库表结构更新（添加 lance_internal_version 列）
- 端到端测试

### T20: Lance connector 正确集成 - PENDING

待实现：
- 在 Lance connector/适配层正确集成 ManifestStore
- 实现版本预占 → Lance SDK 写入 → 确认生效流程