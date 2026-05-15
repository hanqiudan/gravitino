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
# Lance ManifestStore 修改分批提交方案

## 背景

之前 Session 的实现存在架构问题：
- 修改位置在 Lance REST Server 层（事后记录）
- 未正确实现方案五的版本预占流程
- 需要重新设计正确的实现路径

本文档整理已有修改，规划分批提交策略。

---

## 已完成修改清单

### Batch 1: ManifestStore 数据层基础设施

**范围**: ManifestStore 服务层、持久化层、基础配置

| 文件 | 类型 | 说明 |
|------|------|------|
| `lance-common/src/main/java/.../po/ManifestStoreTableVersionPO.java` | 新增 | 版本记录持久化对象 |
| `lance-common/src/main/java/.../po/ManifestStoreAuditLogPO.java` | 新增 | 审计日志持久化对象 |
| `lance-common/src/main/java/.../mapper/ManifestStoreTableVersionMapper.java` | 新增 | MyBatis Mapper |
| `lance-common/src/main/java/.../mapper/ManifestStoreAuditLogMapper.java` | 新增 | MyBatis Mapper |
| `lance-common/src/main/java/.../service/ManifestStoreTableVersionService.java` | 新增 | 服务接口 |
| `lance-common/src/main/java/.../service/ManifestStoreTableVersionServiceImpl.java` | 新增 | 服务实现 |
| `lance-common/src/main/java/.../service/ManifestStoreAuditLogService.java` | 新增 | 审计服务接口 |
| `lance-common/src/main/java/.../service/ManifestStoreAuditLogServiceImpl.java` | 新增 | 审计服务实现 |
| `lance-common/src/main/java/.../config/LanceConfig.java` | 修改 | 添加 ManifestStore JDBC 配置 |
| `lance-common/src/main/java/.../session/ManifestStoreSqlSessionFactoryHelper.java` | 新增 | MyBatis Session 工厂 |

**状态**: ✅ 可提交（基础能力，架构正确）

---

### Batch 2: ManifestStore REST API

**范围**: REST 端点、请求/响应模型

| 文件 | 类型 | 说明 |
|------|------|------|
| `lance-rest-server/src/main/java/.../rest/ManifestStoreTableVersionOperations.java` | 新增 | REST 端点 |
| `lance-common/src/main/java/.../model/CreateTableVersionRequest.java` | 新增 | 创建请求模型 |
| `lance-rest-server/src/main/java/.../LanceRESTService.java` | 修改 | 数据库初始化和依赖注入 |

**状态**: ✅ 可提交（REST API，架构正确）

---

### Batch 3: 提交适配层（需重构）

**范围**: 单表提交、批量提交、冲突处理、manifest staging

| 文件 | 类型 | 问题 |
|------|------|------|
| `lance-common/src/main/java/.../commit/SingleTableCommitAdapter.java` | 新增 | 架构位置正确 |
| `lance-common/src/main/java/.../batch/BatchTableVersionAdapter.java` | 新增 | 架构位置正确 |
| `lance-common/src/main/java/.../commit/ConflictHandlingAdapter.java` | 新增 | 架构位置正确 |
| `lance-common/src/main/java/.../staging/ManifestStagingAdapter.java` | 新增 | 接口定义 |
| `lance-common/src/main/java/.../staging/LocalManifestStagingAdapter.java` | 新增 | 本地实现 |

**状态**: ✅ 可提交（适配层能力，可用于正确集成）

---

### Batch 4: Recovery Handler（需重构）

**范围**: 恢复和清理策略

| 文件 | 类型 | 说明 |
|------|------|------|
| `lance-common/src/main/java/.../handler/ManifestRecoveryHandler.java` | 新增 | 恢复处理器 |
| `lance-common/src/main/java/.../handler/LanceManifestStoreCommitHandler.java` | 新增 | 提交协调器 |

**状态**: ⚠️ 需重构（当前是事后记录模式，需改为版本预占模式）

---

### Batch 5: 集成适配器（架构错误，需删除/重构）

**范围**: Lance REST Server 层集成

| 文件 | 类型 | 问题 |
|------|------|------|
| `lance-common/src/main/java/.../integration/ManifestStoreIntegrationAdapter.java` | 新增 | ❌ 架构错误：事后记录 |
| `lance-common/src/main/java/.../ops/gravitino/GravitinoLanceTableOperations.java` | 修改 | ❌ 架构错误：在错误位置注册版本 |

**状态**: ❌ 需删除或重构

---

### Batch 6: 测试文件

| 文件 | 状态 |
|------|------|
| `TestManifestStoreTableVersionService.java` | ✅ 可提交 |
| `TestLocalManifestStagingAdapter.java` | ✅ 可提交 |
| `TestSingleTableCommitAdapter.java` | ✅ 可提交 |
| `TestConflictHandlingAdapter.java` | ✅ 可提交 |
| `TestBatchTableVersionAdapter.java` | ✅ 可提交 |
| `TestManifestRecoveryHandler.java` | ✅ 可提交 |
| `TestLanceManifestStoreCommitHandler.java` | ⚠️ 需重构测试场景 |
| `TestManifestStoreIntegrationAdapter.java` | ❌ 需删除 |
| `TestSingleTableCommitIT.java` | ✅ 可提交 |
| `LanceSparkManifestStoreCommitIT.java` | ⚠️ 需修改验证流程 |

---

### Batch 7: 文档

| 文件 | 状态 |
|------|------|
| `WORKLOG.md` | ✅ 可提交 |
| `E2E_TEST_PROGRESS.md` | ⚠️ 需更新反映正确架构 |
| `MANIFESTSTORE_RUNBOOK.md` | ✅ 可提交 |

---

## 分批提交计划

### Batch 1: 数据层基础设施（可独立提交）

```bash
# 提交命令
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/po/
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/mapper/
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/service/
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/config/LanceConfig.java
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/session/

git commit -m "feat(lance): Add ManifestStore data layer infrastructure

- Add ManifestStoreTableVersionPO and ManifestStoreAuditLogPO
- Add MyBatis mappers for version and audit log
- Add service interfaces and implementations
- Add JDBC configuration in LanceConfig
- Add ManifestStoreSqlSessionFactoryHelper

This provides the foundation for Lance version coordination."
```

### Batch 2: REST API（依赖 Batch 1）

```bash
git add lance/lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/ManifestStoreTableVersionOperations.java
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/model/CreateTableVersionRequest.java
git add lance/lance-rest-server/src/main/java/org/apache/gravitino/lance/LanceRESTService.java

git commit -m "feat(lance): Add ManifestStore REST API endpoints

- Add ManifestStoreTableVersionOperations REST endpoints
- Add CreateTableVersionRequest model
- Initialize database and inject services in LanceRESTService

Endpoints: POST /create, GET /latest, GET /version/{version}, GET /exists, GET /list"
```

### Batch 3: 适配层（可独立提交）

```bash
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/commit/
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/batch/
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/staging/

git commit -m "feat(lance): Add ManifestStore commit adapters

- Add SingleTableCommitAdapter for single table commit
- Add BatchTableVersionAdapter for multi-table commit
- Add ConflictHandlingAdapter for version conflict resolution
- Add ManifestStagingAdapter interface and LocalManifestStagingAdapter

These adapters provide commit coordination capabilities."
```

### Batch 4: Recovery Handler（可独立提交）

```bash
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/handler/ManifestRecoveryHandler.java

git commit -m "feat(lance): Add ManifestRecoveryHandler for version recovery

- cleanupOrphanManifests: Remove unregistered manifests
- cleanupStagingDirectory: Clean staged files from failed commits
- verifyConsistency: Check file-database consistency
- recoverFailedCommit: Full recovery after commit failure

Provides recovery capabilities for Lance table operations."
```

### Batch 5: LanceManifestStoreCommitHandler（需重构）

```bash
# 当前文件需要重构，暂时保留
# 重构后改为版本预占模式
git add lance/lance-common/src/main/java/org/apache/gravitino/lance/common/handler/LanceManifestStoreCommitHandler.java

git commit -m "feat(lance): Add LanceManifestStoreCommitHandler (refactor needed)

Current implementation: post-commit registration
Target implementation: version reservation before write

TODO: Refactor to implement version reservation flow:
1. reserveNextVersion(tableId) -> PENDING status
2. execute Lance SDK write
3. confirmVersion(tableId, version, manifestPath) -> ACTIVE status"
```

### Batch 6: 测试文件

```bash
# 基础测试
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/service/TestManifestStoreTableVersionService.java
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/staging/TestLocalManifestStagingAdapter.java
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/commit/TestSingleTableCommitAdapter.java
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/commit/TestConflictHandlingAdapter.java
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/batch/TestBatchTableVersionAdapter.java
git add lance/lance-common/src/test/java/org/apache/gravitino/lance/common/handler/TestManifestRecoveryHandler.java

git commit -m "test(lance): Add ManifestStore unit tests

- TestManifestStoreTableVersionService: 15 tests
- TestLocalManifestStagingAdapter: 18 tests
- TestSingleTableCommitAdapter: 7 tests
- TestConflictHandlingAdapter: 14 tests
- TestBatchTableVersionAdapter: 10 tests
- TestManifestRecoveryHandler: 24 tests

Total: 88 unit tests"
```

### Batch 7: 需删除的文件

```bash
# 删除架构错误的实现
git rm lance/lance-common/src/main/java/org/apache/gravitino/lance/common/integration/ManifestStoreIntegrationAdapter.java
git rm lance/lance-common/src/test/java/org/apache/gravitino/lance/common/integration/TestManifestStoreIntegrationAdapter.java

# 恢复 GravitinoLanceTableOperations 到原始状态
git checkout lance/lance-common/src/main/java/org/apache/gravitino/lance/common/ops/gravitino/GravitinoLanceTableOperations.java

git commit -m "refactor(lance): Remove incorrect ManifestStore integration

Remove post-commit registration approach which violates design principles.
Will implement correct version reservation flow in next phase.

Correct flow per design doc:
1. Reserve version (PENDING) before write
2. Execute Lance SDK write
3. Confirm version (ACTIVE) after write success"
```

---

## 正确实现路线

### Phase 1: 版本状态扩展

修改 `ManifestStoreTableVersionPO` 添加 `status` 字段：

```sql
ALTER TABLE manifest_store_table_version 
ADD COLUMN status VARCHAR(32) DEFAULT 'ACTIVE';

-- 状态: PENDING (预占), ACTIVE (生效), DELETED (删除)
```

### Phase 2: 版本预占接口

新增 REST API：

```java
POST /v1/manifeststore/tableversion/reserve
{
  "table_id": "...",
  "version": 11,
  "request_id": "..."
}

POST /v1/manifeststore/tableversion/{tableId}/confirm
{
  "version": 11,
  "manifest_path": "...",
  "manifest_size": 1024
}
```

### Phase 3: Lance REST Server 写入拦截

修改 `LanceTableOperations.createTable()`：
- 检查 ManifestStore 是否启用
- 调用预占接口
- 传递预占版本到下游

### Phase 4: Lance SDK 适配

调研 Lance SDK：
- 是否支持指定版本号
- 是否有 ExternalManifestCommitHandler

---

## 总结

| Batch | 状态 | 建议 |
|-------|------|------|
| 1-3 | ✅ 正确 | 可提交 |
| 4 | ⚠️ 需重构 | 提交后重构 |
| 5 | ❌ 架构错误 | 删除 |
| 6 | ✅ 大部分正确 | 提交（排除错误部分） |
| 7 | ✅ 文档 | 提交 |

**下一步**：
1. 执行分批提交
2. 调研 Lance SDK 版本控制接口
3. 实现正确的版本预占流程