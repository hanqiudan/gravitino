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

Total tests implemented and passing: 49 tests
- T3: 15 tests (ManifestStoreTableVersionService)
- T7: 18 tests (LocalManifestStagingAdapter)
- T8: 7 tests (SingleTableCommitAdapter)
- T9: 14 tests (ConflictHandlingAdapter)
- T10: 10 tests (BatchTableVersionAdapter)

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

## Pending Tasks

### T8: Single-table commit adapter - Wire Lance commit flow to Gravitino registration
### T9: Conflict handling adapter
### T10: Batch version registration
### T11: Multi-table commit adapter
### T12: Recovery and cleanup strategy
### T13: End-to-end validation scripts
### T14: Runbook and final validation report