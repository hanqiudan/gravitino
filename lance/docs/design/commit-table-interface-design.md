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
# Lance Table Version Registry 设计文档

## 1. 设计目标

### 1.1 核心定位

将 Gravitino Lance REST Service 从：

```
Lance REST catalog / metadata gateway
```

增强为：

```
Lance table version registry / commit coordinator
```

### 1.2 职责分工

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                           职责分工清晰                                         │
│                                                                              │
│  Lance Runtime / SDK:                                                        │
│    ✓ 数据写入 (data files, index, deletion files)                            │
│    ✓ manifest 生成                                                           │
│    ✓ 版本号自然生成 (1, 2, 3...)                                              │
│    ✓ transaction 语义 (append, overwrite, delete)                            │
│    ✓ 冲突检测、rebase、重试                                                   │
│                                                                              │
│  Gravitino / ManifestStore:                                                  │
│    ✓ version 原子登记 (CreateTableVersion)                                    │
│    ✓ 版本对外可见性控制                                                        │
│    ✓ 权限控制                                                                 │
│    ✓ 审计和治理                                                               │
│    ✓ lineage 和 commit event                                                  │
└─────────────────────────────────────────────────────────────────────────────┘
```

**关键原则**：
- Gravitino 不负责完整理解和执行 Lance transaction
- Gravitino 不参与版本号分配
- 版本号由 Lance SDK 自然生成，Gravitino 负责登记生效

---

## 2. 架构设计

### 2.1 当前架构（改进前）

```
Writer
  -> Gravitino: DescribeTable，拿 location
  -> Lance runtime: 直接写 data / manifest / _versions
  -> Gravitino: 之后可能再 DescribeTable 看到 latest version

问题：
  - 版本生效不由 Gravitino 控制
  - 普通 writer 可以直接写 _versions
  - 缺少版本治理和审计
```

### 2.2 目标架构（改进后）

```
Writer
  -> Gravitino: DescribeTable，拿 location / storage options
  -> Lance runtime: 写 data files，生成 manifest
  -> Lance runtime: 获取写入后的版本号 N
  -> Gravitino: CreateTableVersion(version=N, manifest_path)
  -> Gravitino: 原子登记 version N -> manifest_path
  -> 成功后该 version 才对外可见

优点：
  - 版本生效必须经过 Gravitino
  - Gravitino 作为版本 registry / gatekeeper
  - 支持权限控制、审计、治理
```

### 2.3 版本号来源

**关键设计决策**：版本号由 Lance SDK 自然生成，而非 ManifestStore 分配。

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                        版本号来源对比                                         │
│                                                                              │
│  ❌ 错误设计（预占模式）:                                                      │
│     ManifestStore 预占版本 11                                                 │
│         │                                                                    │
│         │ Lance SDK 不支持外部版本号                                          │
│         ▼                                                                    │
│     Lance SDK 写入版本 5 (_versions/5.manifest)                              │
│         │                                                                    │
│         │ 需要版本映射 11 → 5                                                 │
│         ▼                                                                    │
│     版本号不一致，manifest 文件名混乱                                          │
│                                                                              │
│  ✅ 正确设计（注册模式）:                                                      │
│     Lance SDK 自然写入版本 11 (_versions/11.manifest)                         │
│         │                                                                    │
│         │ 版本号由 Lance SDK 生成                                             │
│         ▼                                                                    │
│     Writer 向 Gravitino 注册版本 11                                           │
│         │                                                                    │
│         │ 版本号一致，无映射                                                   │
│         ▼                                                                    │
│     版本 11 对外生效                                                          │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## 3. API 设计

### 3.1 CreateTableVersion

**核心 API**：版本注册（而非预占）

```
POST /lance/v1/table/{id}/version/create
```

**请求**：

```json
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "manifestSize": 12345,
  "eTag": "abc123",
  "namingScheme": "V2",
  "metadata": {
    "operation": "append",
    "job_id": "spark-job-001",
    "engine": "spark-3.5"
  },
  "idempotencyKey": "job-123-attempt-1"
}
```

**成功响应**：

```json
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "status": "CREATED",
  "commitTime": 1704067200000
}
```

**冲突响应**：

```json
{
  "error": "TableVersionAlreadyExists",
  "message": "table version 11 already exists",
  "retryable": true,
  "currentLatestVersion": 11
}
```

### 3.2 GetLatestVersion

```
GET /lance/v1/table/{id}/version/latest
```

**响应**：

```json
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "namingScheme": "V2",
  "commitTime": 1704067200000
}
```

### 3.3 DescribeTableVersion

```
GET /lance/v1/table/{id}/version/{version}
```

**响应**：

```json
{
  "version": 10,
  "manifestPath": "s3://bucket/table/_versions/10.manifest",
  "manifestSize": 12000,
  "eTag": "etag-10",
  "namingScheme": "V2",
  "metadata": {
    "operation": "append",
    "job_id": "spark-job-001"
  },
  "commitTime": 1704060000000,
  "committer": "spark-app-123"
}
```

### 3.4 ListTableVersions

```
GET /lance/v1/table/{id}/versions?page_token=10&page_size=20
```

**响应**：

```json
{
  "versions": [
    { "version": 9, "manifestPath": "s3://bucket/table/_versions/9.manifest", "commitTime": ... },
    { "version": 10, "manifestPath": "s3://bucket/table/_versions/10.manifest", "commitTime": ... },
    { "version": 11, "manifestPath": "s3://bucket/table/_versions/11.manifest", "commitTime": ... }
  ],
  "nextPageToken": 8,
  "pageSize": 20
}
```

### 3.5 BatchCommitTables

**多表原子提交**：

```
POST /lance/v1/tables/batchCommit
```

**请求**：

```json
{
  "operations": [
    {
      "createTableVersion": {
        "id": ["ai_lake", "table1"],
        "version": 11,
        "manifestPath": "s3://bucket/table1/_versions/11.manifest",
        "manifestSize": 12345,
        "eTag": "etag-1",
        "namingScheme": "V2"
      }
    },
    {
      "createTableVersion": {
        "id": ["ai_lake", "table2"],
        "version": 8,
        "manifestPath": "s3://bucket/table2/_versions/8.manifest",
        "manifestSize": 67890,
        "eTag": "etag-2",
        "namingScheme": "V2"
      }
    }
  ],
  "idempotencyKey": "batch-job-456"
}
```

**适用场景**：
- 分区表多个 partition 同时提交
- 数据表 + 索引表一起提交
- 样本表 + label 表一起提交

---

## 4. 并发控制

### 4.1 CAS (Compare-And-Swap) 机制

核心：数据库唯一约束保证原子性

```sql
CREATE TABLE lance_table_version (
  table_id VARCHAR(255),
  version BIGINT,
  manifest_path VARCHAR(512),
  ...
  UNIQUE(table_id, version)  -- 关键：唯一约束
);
```

### 4.2 并发场景示例

```
场景：当前最新版本 v10，两个 Writer 同时提交 v11

T1: Writer A Lance SDK 写入 → 生成版本 11
T2: Writer B Lance SDK 写入 → 生成版本 11（相同版本！）

T3: Writer A 调用 CreateTableVersion(version=11)
    → INSERT 成功 ✓ (唯一约束，第一次插入)

T4: Writer B 调用 CreateTableVersion(version=11)
    → INSERT 失败 ✗ (唯一约束冲突)
    → 返回 TableVersionAlreadyExists

T5: Writer B 收到冲突响应
    → Lance Runtime 判断是否可 rebase
    → 如果可 rebase：生成新 manifest (version=12)
    → 重新调用 CreateTableVersion(version=12)
    → 成功 ✓
```

### 4.3 Lance SDK 并发行为说明

Lance SDK 在写入时会自然处理版本冲突：

```java
// Lance SDK 内部行为
Dataset.write()
    .uri(location)
    .mode(APPEND)
    .execute();

// Lance SDK 会：
// 1. 读取当前最新版本
// 2. 基于当前版本生成新版本
// 3. 写入 manifest 文件
// 4. 返回新版本号
long version = dataset.version();
```

**关键**：多个 Writer 同时写入同一表时，Lance SDK 可能生成相同版本号，需要通过 ManifestStore 注册阶段检测冲突。

---

## 5. 幂等设计

### 5.1 idempotencyKey 设计

```java
// 请求携带 idempotencyKey
{
  "version": 11,
  "manifestPath": "...",
  "idempotencyKey": "job-123-attempt-1"
}

// 服务端存储
CREATE TABLE lance_version_idempotency (
  idempotency_key VARCHAR(128) PRIMARY KEY,
  table_id VARCHAR(255),
  version BIGINT,
  request_hash VARCHAR(64),    -- 请求内容哈希
  result JSON,                 -- 第一次执行结果
  created_at BIGINT
);
```

### 5.2 重试行为

```
相同 idempotencyKey + 相同 requestHash:
  → 返回第一次执行结果（幂等成功）

相同 idempotencyKey + 不同 requestHash:
  → 返回 IdempotencyConflict（请求参数变更）
```

---

## 6. 错误语义

### 6.1 错误码定义

| 错误码 | HTTP Status | 说明 | Retryable |
|--------|-------------|------|-----------|
| TableNotFound | 404 | 表不存在 | false |
| TableVersionAlreadyExists | 409 | 版本已存在（CAS冲突） | true |
| InvalidManifestPath | 400 | manifest 路径非法 | false |
| ManifestNotFound | 404 | manifest 文件不存在（可选校验） | false |
| AccessDenied | 403 | 无权限 | false |
| CommitUnknown | 500 | 服务端不确定是否成功（超时） | true |
| IdempotencyConflict | 400 | 相同 key 不同请求内容 | false |

### 6.2 CommitUnknown 场景

**重要**：网络超时时，客户端不知道 CreateTableVersion 是否已经成功。

```json
{
  "error": "CommitUnknown",
  "message": "commit result unknown due to timeout",
  "retryable": true,
  "suggestion": "query version status or retry with same idempotencyKey"
}
```

客户端应：
1. 用相同 idempotencyKey 重试
2. 或查询版本状态确认

---

## 7. 数据模型

### 7.1 主表结构

```sql
CREATE TABLE lance_table_version (
  id BIGSERIAL PRIMARY KEY,
  
  -- 表标识
  catalog_name VARCHAR(64),
  schema_name VARCHAR(64),
  table_name VARCHAR(64),
  table_id VARCHAR(255),          -- 完整标识 catalog.schema.table
  
  -- 版本信息（直接使用 Lance 版本号）
  version BIGINT NOT NULL,        -- Lance SDK 生成的版本号
  
  -- Manifest 信息
  manifest_path VARCHAR(512) NOT NULL,
  manifest_size BIGINT,
  etag VARCHAR(64),
  naming_scheme VARCHAR(32),      -- V1 / V2
  
  -- 元数据
  metadata JSON,                  -- operation, job_id, engine 等
  commit_time BIGINT NOT NULL,
  committer VARCHAR(128),
  
  -- 幂等
  idempotency_key VARCHAR(128),
  
  -- 状态
  status VARCHAR(32) DEFAULT 'CREATED',  -- CREATED / DELETED
  
  -- 唯一约束（核心并发控制）
  CONSTRAINT uq_table_version UNIQUE(table_id, version)
);

-- 索引
CREATE INDEX idx_table_status ON lance_table_version(table_id, status);
CREATE INDEX idx_table_commit_time ON lance_table_version(table_id, commit_time);
CREATE INDEX idx_idempotency_key ON lance_table_version(idempotency_key);
```

### 7.2 幂等表结构

```sql
CREATE TABLE lance_version_idempotency (
  idempotency_key VARCHAR(128) PRIMARY KEY,
  table_id VARCHAR(255),
  version BIGINT,
  request_hash VARCHAR(64),
  result JSON,
  created_at BIGINT
);
```

---

## 8. 权限设计

### 8.1 权限隔离

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                           权限分层                                           │
│                                                                              │
│  Tier 1: 普通 Writer                                                          │
│    ✓ 可以写 data / index / deletion files                                    │
│    ✗ 不可以直接写 _versions 目录                                               │
│    ✗ 不可以直接写 version registry                                            │
│                                                                              │
│  Tier 2: Gravitino Commit Service                                            │
│    ✓ 可以登记 table version (CreateTableVersion)                             │
│    ✓ 可以 finalize manifest 到 _versions                                     │
│    ✓ 可以访问 version registry                                               │
│                                                                              │
│  Tier 3: Reader                                                               │
│    ✓ 可以读已登记版本对应的 manifest                                           │
│    ✓ 可以读 data files                                                        │
│    ✗ 不可以读未登记版本                                                        │
└─────────────────────────────────────────────────────────────────────────────┘
```

### 8.2 版本生效路径

```
版本生效必须经过 Gravitino CreateTableVersion:

Writer 写入 data files
    ↓
Writer 写入 manifest 到 staging 或最终路径
    ↓
Writer 调用 CreateTableVersion
    ↓
Gravitino 登记 version → manifestPath
    ↓
版本对外可见

如果没有调用 CreateTableVersion:
  - 版本仅存在于 Lance 内部
  - Gravitino 不感知该版本
  - Reader 通过 Gravitino 无法访问该版本
```

---

## 9. Manifest 文件一致性

### 9.1 方案 A: Client 写入 manifest，Gravitino 登记（推荐）

```
1. Client 写 data files
2. Client 写 manifest 到最终路径 _versions/{version}.manifest
3. Client 调用 CreateTableVersion
4. Gravitino 登记 version → manifestPath

优点：
  - 实现简单
  - Gravitino 不参与对象存储写入
  - 符合 Lance 原生语义

缺点：
  - 可能产生 orphan manifest（写入成功但登记失败）
  - 需要后台清理任务

清理策略：
  - 定期扫描 _versions 目录
  - 查找未在 registry 登记的 manifest
  - 清理超过 TTL 的 orphan manifest
```

### 9.2 方案 B: Gravitino 参与 manifest finalize（可选）

```
1. Client 写 data files
2. Client 写 manifest 到 staging 路径
3. Client 调用 CreateTableVersion(staging_manifest)
4. Gravitino 校验后把 manifest finalize 到 _versions/{version}.manifest
5. 登记 version → final_manifestPath

优点：
  - 一致性更强
  - 普通 writer 不需要 _versions 写权限

缺点：
  - Gravitino 需要对象存储写权限
  - 实现复杂度更高
  - 延迟增加
```

---

## 10. 实现模块

### 10.1 模块划分

```
lance-common/
├── model/
│   ├── CreateTableVersionRequest.java
│   ├── CreateTableVersionResponse.java
│   ├── TableVersionEntry.java
│   └── BatchCommitTablesRequest.java
├── service/
│   ├── LanceTableVersionService.java        -- 接口
│   └── LanceTableVersionServiceImpl.java    -- 实现
├── po/
│   └── LanceTableVersionPO.java             -- 持久化对象
├── mapper/
│   ├── LanceTableVersionMapper.java         -- MyBatis Mapper
│   └── LanceTableVersionSQLProvider.java    -- SQL Provider
├── exception/
│   ├── TableVersionAlreadyExistsException.java
│   └── CommitUnknownException.java

lance-rest-server/
├── rest/
│   └── LanceTableVersionOperations.java     -- REST 端点
│   └── LanceBatchCommitOperations.java      -- 批量提交端点
```

### 10.2 Service 接口

```java
public interface LanceTableVersionService {

    /**
     * 注册版本（核心方法）
     *
     * @param request 版本注册请求
     * @return 注册结果
     * @throws TableVersionAlreadyExistsException 版本已存在（CAS冲突）
     */
    CreateTableVersionResponse createTableVersion(CreateTableVersionRequest request);

    /**
     * 获取最新已注册版本
     */
    CreateTableVersionResponse getLatestVersion(String tableId);

    /**
     * 获取指定版本
     */
    CreateTableVersionResponse getVersion(String tableId, Long version);

    /**
     * 列出版本历史
     */
    List<CreateTableVersionResponse> listVersions(String tableId, Long pageToken, int pageSize);

    /**
     * 批量提交（多表原子操作）
     */
    List<CreateTableVersionResponse> batchCommitTables(BatchCommitTablesRequest request);

    /**
     * 检查版本是否存在
     */
    boolean versionExists(String tableId, Long version);
}
```

---

## 11. 与 Lance SDK 集成

### 11.1 Writer 流程

```java
// Lance SDK 写入（原生流程）
Dataset dataset = Dataset.write()
    .uri(tableLocation)
    .mode(APPEND)
    .execute();

// 获取 Lance SDK 生成的版本号
long lanceVersion = dataset.version();

// 构建 manifest 路径（使用 Lance 版本号）
String manifestPath = tableLocation + "/_versions/" + lanceVersion + ".manifest";

// 向 Gravitino 注册版本
CreateTableVersionRequest request = CreateTableVersionRequest.builder()
    .tableId(tableId)
    .version(lanceVersion)          // Lance 版本号
    .manifestPath(manifestPath)     // Lance manifest 路径
    .manifestSize(getManifestSize(manifestPath))
    .eTag(calculateETag(manifestPath))
    .namingScheme("V2")
    .idempotencyKey(jobId + "-attempt-" + attemptId)
    .metadata(Map.of(
        "operation", "append",
        "job_id", jobId,
        "engine", "spark-3.5"
    ))
    .build();

CreateTableVersionResponse response = gravitinoClient.createTableVersion(request);

// 处理冲突
if (response.getError() == "TableVersionAlreadyExists") {
    // Lance SDK 判断是否可 rebase
    // 如果可 rebase，重新写入并注册
}
```

### 11.2 Reader 流程

```java
// 通过 Gravitino 获取最新版本
CreateTableVersionResponse latest = gravitinoClient.getLatestVersion(tableId);

// 使用 Lance SDK 读取对应版本
Dataset dataset = Dataset.open(latest.getManifestPath());
// 或
Dataset dataset = Dataset.open(tableLocation, latest.getVersion());
```

---

## 12. 与现有代码的关系

### 12.1 需要删除的组件

```
lance-common/service/
├── CommitTableService.java              -- 删除（改用 LanceTableVersionService）
├── CommitTableServiceImpl.java          -- 删除

lance-common/model/
├── CommitTableRequest.java              -- 删除（改用 CreateTableVersionRequest）
├── CommitTableResult.java               -- 删除（改用 CreateTableVersionResponse）
├── ReserveVersionRequest.java           -- 删除（不再需要预占）
├── ConfirmVersionRequest.java           -- 删除（不再需要确认）

lance-rest-server/rest/
├── CommitTableOperations.java           -- 删除（改用 LanceTableVersionOperations）

lance-common/service/
├── ManifestStoreTableVersionService.java  -- 重命名为 LanceTableVersionService
```

### 12.2 需要修改的组件

```sql
-- 数据模型调整
manifest_store_table_version
  → 重命名为 lance_table_version
  → 删除 lance_internal_version 字段（无需映射）
  → 删除 status PENDING 状态（直接 CREATED）
```

---

## 13. 落地路线

### Phase 1: 核心接口实现

1. 创建 `LanceTableVersionService` 接口
2. 实现 `createTableVersion()` 注册方法
3. 实现 `getLatestVersion()`, `getVersion()`, `listVersions()`
4. 数据库表创建和 MyBatis Mapper

### Phase 2: REST API

1. `POST /lance/v1/table/{id}/version/create`
2. `GET /lance/v1/table/{id}/version/latest`
3. `GET /lance/v1/table/{id}/version/{version}`
4. `GET /lance/v1/table/{id}/versions`

### Phase 3: 幂等和错误处理

1. idempotencyKey 存储和重试逻辑
2. CommitUnknown 错误处理
3. 错误码定义和响应格式

### Phase 4: BatchCommitTables

1. 多表原子提交
2. 事务控制
3. 失败回滚

### Phase 5: 清理和治理

1. orphan manifest 清理任务
2. 权限控制
3. 审计日志
4. lineage event

---

## 14. 总结

### 关键改变

| 维度 | 旧设计（预占模式） | 新设计（注册模式） |
|------|------------------|------------------|
| 版本号来源 | ManifestStore 分配 | Lance SDK 生成 |
| 流程 | reserve → write → confirm | write → register |
| 状态 | PENDING → ACTIVE | 直接 CREATED |
| 版本映射 | 需要（双版本体系） | 无需（单一版本） |
| manifest 文件名 | 可能不匹配 ManifestStore 版本 | 使用 Lance 原生版本号 |
| API 调用次数 | 2-3 次 | 1 次 |

### 设计原则

1. **尊重 Lance 原生语义** - 版本号由 Lance SDK 自然生成
2. **职责分工清晰** - Lance Runtime 负责 transaction，Gravitino 负责 registry
3. **最小化侵入** - 不修改 Lance SDK，不改变 Lance 存储格式
4. **原子性保证** - 通过数据库唯一约束实现 CAS
5. **幂等性保证** - idempotencyKey + requestHash