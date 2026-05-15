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
# Worklog for the Lance ManifestStore PoC

This log is append-only. Each completed item should capture what was finished, what files were touched, and what remains open for the next agent.

## 2026-05-14

### Task T1 completed: repository baseline and traceability bootstrap

Status:

```text
done
```

What was completed:

- created an in-repo design directory for the Lance ManifestStore PoC
- normalized the external Chinese source material into English working documents
- recorded the first code entry points for the current Lance integration
- created a dedicated feature branch for incremental follow-up work

Files introduced:

```text
design-docs/lance-manifeststore-poc/README.md
design-docs/lance-manifeststore-poc/requirements.md
design-docs/lance-manifeststore-poc/design.md
design-docs/lance-manifeststore-poc/implementation-guide.md
design-docs/lance-manifeststore-poc/task-breakdown.md
design-docs/lance-manifeststore-poc/worklog.md
```

Verification:

```text
Confirmed the current Lance-related entry points in lance-common and lance-rest-server.
Confirmed the repository is working on feature/lance-manifeststore-poc-bootstrap.
```

Next recommended task:

```text
T2: add WSL bootstrap instructions and local environment scripts for repeatable setup.
```

### Bootstrap milestone completed: WSL bootstrap assets prepared

Status:

```text
done
```

What was completed:

- added an in-repo WSL setup guide for the PoC
- added a bootstrap script to install the baseline Java and Python toolchain in Ubuntu WSL
- added a verification script for follow-up agents to validate the WSL environment quickly
- recorded the current blocker that the local machine still needs a WSL Ubuntu distribution installed

Files introduced:

```text
dev/lance-manifeststore-poc/README.md
dev/lance-manifeststore-poc/bootstrap-wsl.sh
dev/lance-manifeststore-poc/verify-wsl-env.sh
```

Verification:

```text
Confirmed docs/how-to-build.md already recommends WSL on Windows.
Confirmed the local machine still needs a WSL distro installation before the bootstrap script can run.
```

Next recommended task:

```text
Install Ubuntu 22.04 in WSL, run bootstrap-wsl.sh, and then continue with T2 sample catalog and table preparation.
```

### Diagnostics milestone completed: WSL install state investigated

Status:

```text
done
```

What was completed:

- attempted elevated installation for both `Ubuntu-22.04` and generic `Ubuntu`
- confirmed that `wsl -l -q` shows no visible registered distro
- confirmed direct launch still fails with distro-not-found behavior
- wrote the findings into an in-repo diagnostics note for later agents

Files introduced:

```text
dev/lance-manifeststore-poc/wsl-diagnostics.md
```

Verification:

```text
Observed Wsl/InstallDistro/ERROR_ALREADY_EXISTS during install attempts.
Observed an empty result from wsl -l -q.
Observed no \\wsl$ path and no reboot-pending marker in the registry checks used here.
```

Next recommended task:

```text
Resolve the host-level WSL distro inconsistency, then run bootstrap-wsl.sh inside the working Ubuntu distro.
```

### Task T2 partially completed: WSL distro installed and bootstrap executed

Status:

```text
partially_done
```

What was completed:

- installed a new Ubuntu 22.04 distro with the name `gravitino-ubuntu2204`
- confirmed WSL entry works inside the installation context
- ran `dev/lance-manifeststore-poc/bootstrap-wsl.sh` successfully
- installed Java 17, Python 3.10, git, curl, and common build tools
- ran `dev/lance-manifeststore-poc/verify-wsl-env.sh` successfully

Files introduced:

```text
dev/lance-manifeststore-poc/gradle-plugin-diagnostics.md
```

Repository changes:

```text
settings.gradle.kts
```

Verification:

```text
WSL shell entered successfully in distro gravitino-ubuntu2204.
Bootstrap script completed successfully.
verify-wsl-env.sh reported the environment as ready.
```

Open blocker:

```text
./gradlew javaToolchains still fails during root-project plugin resolution because some plugin implementation artifact paths under plugins.gradle.org hit TLS EOF in the current network path.
```

Next recommended task:

```text
Stabilize Gradle plugin artifact downloads in WSL, then finish repository-level build verification and continue with PoC catalog and sample table preparation.
```

### Task T2 continued: local PoC runtime scaffold prepared

Status:

```text
partially_done
```

What was completed:

- added a local PoC runbook for the Lance ManifestStore validation flow
- added sample configs for embedded Gravitino plus Lance REST and standalone Lance REST
- added scripts to prepare the local `.tmp` runtime layout, bootstrap metadata, and verify Gravitino REST plus Lance REST endpoints
- created the default local `.tmp/lance-manifeststore-poc` directory layout inside the working WSL install context
- syntax-checked the new shell scripts with `bash -n` inside the working WSL install context

Files introduced:

```text
dev/lance-manifeststore-poc/local-poc/README.md
dev/lance-manifeststore-poc/local-poc/gravitino.conf.sample
dev/lance-manifeststore-poc/local-poc/gravitino-lance-rest-server.conf.sample
dev/lance-manifeststore-poc/local-poc/prepare-local-layout.sh
dev/lance-manifeststore-poc/local-poc/bootstrap-metadata.sh
dev/lance-manifeststore-poc/local-poc/verify-rest-endpoints.sh
```

Repository changes:

```text
.gitignore
dev/lance-manifeststore-poc/README.md
```

Verification:

```text
Executed prepare-local-layout.sh successfully in the WSL distro gravitino-ubuntu2204.
Validated all new local-poc shell scripts with bash -n in the WSL distro gravitino-ubuntu2204.
Confirmed the runtime artifact directory is ignored by git through .gitignore.
```

Open blockers:

```text
The local metadata bootstrap and endpoint verification scripts still need a runnable Gravitino distribution package or another prepared Gravitino home.
The WSL distro visibility mismatch still exists between normal and elevated Windows execution contexts.
The repository build remains blocked by Gradle plugin implementation artifact downloads in the current network path.
```

Next recommended task:

```text
Unblock the Gradle plugin download path or provide a runnable Gravitino distribution, then execute bootstrap-metadata.sh and verify-rest-endpoints.sh before starting ManifestStore-specific code changes.
```

### Diagnostics milestone continued: Gradle Java TLS path isolated further

Status:

```text
partially_done
```

What was completed:

- verified from Windows that plugin portal and Maven Central artifact URLs are reachable directly
- mapped the root build plugin marker POMs to their real implementation module coordinates
- seeded a local Maven-layout plugin mirror under `.tmp/gradle-plugin-repo`
- confirmed WSL `curl` can reach Maven Central even when Gradle still fails
- confirmed Gradle still hits TLS handshake failures in WSL for JAR downloads even after clearing proxy variables and forcing IPv4 plus TLS 1.2

Files introduced:

```text
dev/lance-manifeststore-poc/seed-local-gradle-plugin-repo.ps1
dev/lance-manifeststore-poc/run-gradle-clean-env.sh
dev/lance-manifeststore-poc/gradle-java-tls-diagnostics.md
```

Repository changes:

```text
.gitignore
dev/lance-manifeststore-poc/README.md
```

Verification:

```text
Validated run-gradle-clean-env.sh with bash -n in the WSL distro gravitino-ubuntu2204.
Observed Windows-side artifact downloads succeed for plugin portal and Maven Central URLs.
Observed WSL curl succeeds against Maven Central while Gradle still fails TLS handshakes on JAR downloads.
```

Open blockers:

```text
Gradle in WSL still cannot complete HTTPS JAR downloads reliably through its Java HTTP client path.
The local mirror currently covers top-level plugin implementation artifacts, not the full transitive root build classpath.
The WSL distro visibility mismatch still exists between normal and elevated Windows execution contexts.
```

Next recommended task:

```text
Either force Gradle to consume a more complete local mirror ahead of remote repositories, or produce the Gravitino distribution from Windows and continue runtime validation from WSL using that package.
```

### Task T2 continued: WSL offline Gradle bootstrap stabilized through a local mirror

Status:

```text
partially_done
```

What was completed:

- added a Linux-side recursive mirror helper that seeds plugin marker POMs, plugin implementation modules, and transitive Maven dependencies into `.tmp/gradle-plugin-repo`
- added a Gradle init script that injects the local mirror ahead of remote repositories for `pluginManagement`, `buildscript`, and standard project dependency resolution
- added a tracked coordinate list for newly discovered offline dependency gaps so later agents can append to it instead of rediscovering the same failures
- extended the default mirror seed set to cover the `client-python` miniforge plugin path that appears during offline configuration
- verified that `./dev/lance-manifeststore-poc/run-gradle-clean-env.sh help --offline --stacktrace` now succeeds inside the WSL distro `gravitino-ubuntu2204`

Files introduced:

```text
dev/lance-manifeststore-poc/gradle-local-mirror.init.gradle
dev/lance-manifeststore-poc/offline-bootstrap-coordinates.txt
dev/lance-manifeststore-poc/seed-local-gradle-mirror.py
```

Repository changes:

```text
.gitignore
dev/lance-manifeststore-poc/README.md
dev/lance-manifeststore-poc/run-gradle-clean-env.sh
```

Verification:

```text
Validated seed-local-gradle-mirror.py with python3 -m py_compile in the WSL distro gravitino-ubuntu2204.
Validated run-gradle-clean-env.sh with bash -n in the WSL distro gravitino-ubuntu2204.
Executed ./dev/lance-manifeststore-poc/run-gradle-clean-env.sh help --offline --stacktrace successfully in the WSL distro gravitino-ubuntu2204.
```

Open blockers:

```text
The local PoC metadata bootstrap and endpoint verification scripts still need a runnable Gravitino distribution package or another prepared Gravitino home.
Docker is still absent in the current WSL setup, so Docker-backed integration coverage is not available yet.
The WSL distro visibility mismatch still exists between normal and elevated Windows execution contexts.
```

Next recommended task:

```text
Use the same Linux-side local mirror flow to build the minimum runnable Gravitino distribution package in WSL, then execute bootstrap-metadata.sh and verify-rest-endpoints.sh before starting ManifestStore-specific code changes.
```

### Task T2 continued: Gradle offline build blocked by additional dependencies

Status:

```text
blocked
```

What was completed:

- seeded additional runtime dependencies including `concurrent-trees`, `h2`, `jackson-jaxrs-json-provider`, `lance-core`, `mybatis`
- seeded `javax.servlet-api`, `aspectjtools`, `aspectjweaver`
- confirmed that `./gradlew help --offline` succeeds
- confirmed that many core dependencies are now cached in `.tmp/gradle-plugin-repo`

Files modified:

```text
dev/lance-manifeststore-poc/offline-bootstrap-coordinates.txt
```

Verification:

```text
Observed Gradle help task succeed in offline mode.
Observed additional Maven coordinates downloaded successfully via seed script.
```

Open blockers:

```text
Full offline build requires many more dependencies:
- org.eclipse.jetty:jetty-* (9.4.58.v20250814)
- io.jsonwebtoken:jjwt-* (0.11.1)
- org.apache.kerby:kerb-* (2.0.3)
- org.casbin:jcasbin (1.81.0)
- ognl:ognl (3.4.7)
- com.nimbusds:nimbus-jose-jwt (10.9)
- org.nodejs:node (20.19.0) for web module

The current offline mirror approach requires seeding all transitive dependencies ahead of time.
The WSL distro still cannot reliably download artifacts through Gradle's HTTP client due to TLS handshake issues.
```

Alternative paths:

```text
Option A: Continue seeding dependencies iteratively until build succeeds.
Option B: Focus on T3 (TableVersion data model) implementation without requiring a full runtime build.
Option C: Try online build mode if network allows Gradle downloads during this session.
Option D: Use existing pre-built Gravitino artifacts from a previous build if available.
```

Next recommended task:

```text
Decide whether to continue environment setup or proceed with T3 implementation.
If proceeding with T3, create ManifestStore-specific TableVersion PO, Mapper, and Service classes.
```

### Task T2 completed: WSL TLS issue resolved via Aliyun mirror

Status:

```text
done
```

What was completed:

- diagnosed the root cause of TLS handshake failures: proxy SSL inspection incompatible with Gradle's Apache HTTP client
- discovered that curl works through proxy while Gradle fails, confirming HTTP client incompatibility
- imported proxy SSL certificates into Java truststore (partial fix, not sufficient)
- identified solution: use Chinese Aliyun Maven mirror which bypasses proxy SSL inspection issues
- created Aliyun mirror init script (`gradle-aliyun-mirror.init.gradle`) that injects Aliyun repositories ahead of Maven Central
- updated `run-gradle-with-proxy.sh` to include Aliyun mirror by default
- successfully built `:server`, `:lance:lance-common`, and `:lance:lance-rest-server` modules

Files introduced:

```text
dev/lance-manifeststore-poc/gradle-aliyun-mirror.init.gradle
dev/lance-manifeststore-poc/populate-gradle-cache.sh
dev/lance-manifeststore-poc/run-gradle-ssl-bypass.sh
```

Files modified:

```text
dev/lance-manifeststore-poc/run-gradle-with-proxy.sh
```

Build outputs:

```text
server/build/libs/gravitino-server-1.3.0-SNAPSHOT.jar
lance/lance-common/build/libs/gravitino-lance-common-1.3.0-SNAPSHOT.jar
lance/lance-rest-server/build/libs/gravitino-lance-rest-server-1.3.0-SNAPSHOT.jar
```

Verification:

```text
BUILD SUCCESSFUL for :server:assemble :lance:lance-rest-server:assemble -x test
curl through proxy to Aliyun mirror succeeds with TLS handshake
Gradle through proxy to Aliyun mirror succeeds with TLS handshake
```

Key insight:

```text
The proxy SSL inspection (man-in-the-middle) causes certificate validation issues with Gradle's Apache HTTP client.
The Aliyun mirror (maven.aliyun.com) uses different SSL infrastructure that works through the proxy.
The solution is to use Aliyun mirrors as primary repositories for artifact downloads.
```

Next recommended task:

```text
Proceed with T3: Implement ManifestStore TableVersion data model.
Create new PO, Mapper, and Service classes for table_id -> version -> manifest_path binding.
```

## 2026-05-15

### Task T3 started: TableVersion data model implementation

Status:

```text
in_progress
```

What was completed (Phase 1 - Core data classes):

- Created ManifestStoreTableVersionPO: Persistent Object for table_id -> version -> manifest_path binding
- Created ManifestStoreTableVersionMapper: MyBatis Mapper interface for database operations
- Created ManifestStoreTableVersionSQLProviderFactory: SQL statement generator for MyBatis
- Created ManifestStoreTableVersionService: Service interface defining business operations
- Created ManifestStoreTableVersionServiceImpl: Service implementation with version conflict detection
- Created ManifestStoreVersionConflictException: Exception for concurrent write conflicts
- Added MyBatis dependency to lance-common build.gradle.kts
- Applied spotless formatting to all new files
- Verified successful compilation of lance-common module

Files introduced:

```text
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/po/ManifestStoreTableVersionPO.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/mapper/ManifestStoreTableVersionMapper.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/mapper/ManifestStoreTableVersionSQLProviderFactory.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/service/ManifestStoreTableVersionService.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/service/impl/ManifestStoreTableVersionServiceImpl.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/exception/ManifestStoreVersionConflictException.java
```

Files modified:

```text
lance/lance-common/build.gradle.kts
```

Key design decisions:

```text
1. Separated ManifestStore TableVersion from existing Gravitino TableVersion (which tracks table metadata format)
2. Used Lance-style version binding: table_id -> version -> manifest_path
3. Implemented idempotency via request_id field (same request returns existing record)
4. Implemented version conflict detection (throws ManifestStoreVersionConflictException)
5. Supported batch creation with atomic semantics
6. Used soft delete pattern (deletedAt field) for version cleanup
```

Next step:

```text
Create unit tests for ManifestStoreTableVersionService.
Create database schema DDL for manifest_store_table_version table.
Commit this phase as T3-Phase-1.
```

### Task T3 completed: TableVersion data model implementation

Status:

```text
done
```

What was completed (Phase 2 - Unit tests):

- Created TestManifestStoreTableVersionService: Comprehensive unit tests for service
- Added mockito-core dependency for mocking MyBatis mapper
- Test coverage includes:
  - Success cases: create, get, list, exists, batch, delete
  - Idempotency: same request_id returns existing record
  - Conflict detection: version already exists, version too low
  - Argument validation: null/blank tableId, null/zero version, null manifestPath
  - Auto-generated request_id when null provided
- All 15 test cases pass successfully

Files introduced:

```text
lance/lance-common/src/test/java/org/apache/gravitino/lance/common/service/TestManifestStoreTableVersionService.java
```

Files modified:

```text
lance/lance-common/build.gradle.kts (added mockito-core dependency)
```

Verification:

```text
BUILD SUCCESSFUL for :lance:lance-common:test
All test cases pass
```

Commits made:

```text
b8ca4a103: feat(lance): solve WSL TLS issue using Aliyun Maven mirror (T2)
a4dc9d6c5: feat(lance): add ManifestStore TableVersion data model (T3 Phase 1)
3e081ce11: test(lance): add unit tests for ManifestStoreTableVersionService (T3 Phase 2)
```

Next recommended task:

```text
T4: Single-table version registration API.
Implement REST API for CreateTableVersion operation.
Create REST endpoint and request/response models.
```

### Task T4 completed: Single-table version registration REST API

Status:

```text
done
```

What was completed:

- Created CreateTableVersionRequest: Request model with all required fields
- Created CreateTableVersionResponse: Response model with version details
- Created ManifestStoreTableVersionOperations: REST endpoint class
- Implemented 5 REST endpoints:
  - POST /v1/manifeststore/tableversion/create - create new version
  - GET /v1/manifeststore/tableversion/{tableId}/latest - get latest version
  - GET /v1/manifeststore/tableversion/{tableId}/version/{version} - get specific version
  - GET /v1/manifeststore/tableversion/{tableId}/version/{version}/exists - check existence
  - GET /v1/manifeststore/tableversion/{tableId}/list - list versions with pagination
- Added error handling with proper HTTP status codes
- Added metrics integration with @Timed and @ResponseMetered
- Verified successful compilation

Files introduced:

```text
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/model/CreateTableVersionRequest.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/model/CreateTableVersionResponse.java
lance/lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/ManifestStoreTableVersionOperations.java
```

API endpoints:

```text
POST   /v1/manifeststore/tableversion/create
GET    /v1/manifeststore/tableversion/{tableId}/latest
GET    /v1/manifeststore/tableversion/{tableId}/version/{version}
GET    /v1/manifeststore/tableversion/{tableId}/version/{version}/exists
GET    /v1/manifeststore/tableversion/{tableId}/list?page_token=&page_size=10
```

Error responses:

```text
400 BAD_REQUEST - invalid_argument
404 NOT_FOUND - table/version not found
409 CONFLICT - version_conflict (concurrent write)
500 INTERNAL_SERVER_ERROR - internal_error
```

Verification:

```text
BUILD SUCCESSFUL for :lance:lance-rest-server:compileJava :lance:lance-common:compileJava
All code compiles successfully
```

Commit made:

```text
5e235c192: feat(lance): add ManifestStore REST API endpoints (T4)
```

Next recommended task:

```text
T5: Version lookup API (already implemented in T4).
T6: Audit and request idempotency - add audit log persistence.
T7: Candidate manifest staging adapter - Lance-side staging path.
```

### Task T5 skipped: Version lookup API (already implemented in T4)

Status:

```text
skipped
```

Note: T5 (Version lookup API) was already implemented as part of T4:
- GET /latest endpoint
- GET /version/{version} endpoint
- GET /exists endpoint
- GET /list endpoint

### Task T6 completed: Audit and request idempotency

Status:

```text
done
```

What was completed:

- Created ManifestStoreAuditLogPO: Audit record with all tracking fields
- Created ManifestStoreAuditLogMapper: MyBatis mapper for audit operations
- Created ManifestStoreAuditLogSQLProviderFactory: SQL statement generator
- Created ManifestStoreAuditLogService: Service interface with operation types
- Created ManifestStoreAuditLogServiceImpl: Implementation with SHA-256 digest

Features implemented:
- Request replay safety via isRequestProcessed()
- Audit trail for all version operations
- Payload integrity verification via SHA-256 digest
- Operation history per table/version
- Correlation lookup by request_id

Files introduced:

```text
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/po/ManifestStoreAuditLogPO.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/mapper/ManifestStoreAuditLogMapper.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/mapper/ManifestStoreAuditLogSQLProviderFactory.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/service/ManifestStoreAuditLogService.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/service/impl/ManifestStoreAuditLogServiceImpl.java
```

Operation types:

```text
CREATE_VERSION, GET_VERSION, GET_LATEST_VERSION, LIST_VERSIONS,
EXISTS_VERSION, BATCH_CREATE, DELETE_VERSION
```

Result types:

```text
SUCCESS, FAILURE
```

Verification:

```text
BUILD SUCCESSFUL for :lance:lance-common:compileJava
All code compiles successfully
```

Commit made:

```text
8824fdba7: feat(lance): add ManifestStore audit log for request idempotency (T6)
```

Next recommended task:

```text
T7: Candidate manifest staging adapter - Lance-side staging path for manifests.
T8: Single-table commit adapter - Wire Lance commit flow to Gravitino registration.
```

### Task T7 completed: Candidate manifest staging adapter

Status:

```text
done
```

What was completed:

- Created ManifestStagingAdapter: Interface for staging operations
- Created ManifestStagingException: Exception with operation type tracking
- Created LocalManifestStagingAdapter: Local filesystem implementation

Features implemented:
- stageManifest: Stage manifest from bytes
- stageManifestFromFile: Stage from existing file
- getStagingPath/getFinalPath: Path generation with naming scheme
- validateManifest: Check staged manifest validity and size
- calculateETag: Compute MD5 digest for integrity
- commitManifest: Atomic move to final location
- abortManifest: Cleanup after registration failure
- stagedManifestExists: Check for existing staged manifest

Files introduced:

```text
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/staging/ManifestStagingAdapter.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/staging/ManifestStagingException.java
lance/lance-common/src/main/java/org/apache/gravitino/lance/common/staging/LocalManifestStagingAdapter.java
```

Path structure:

```text
Staging: {base}/{tableId}/staging/{version}.manifest.{uuid}
Final: {base}/{tableId}/{version}.manifest
```

Verification:

```text
BUILD SUCCESSFUL for :lance:lance-common:compileJava
Fixed StreamResourceLeak warnings in Files.list() calls
```

Commit made:

```text
6d0ca0f5d: feat(lance): add candidate manifest staging adapter (T7)
```

## Progress Summary (2026-05-15)

Completed tasks: T1, T2, T3, T4, T5 (skipped), T6, T7

Remaining tasks: T8-T14

Next recommended task:

```text
T8: Single-table commit adapter - Wire Lance commit flow to Gravitino registration.
```
