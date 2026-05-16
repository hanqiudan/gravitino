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
# Lance Connector Table Version Registry 集成设计文档

## 1. 背景

### 1.1 问题分析

当前 Lance 表提交流程：

```
Spark INSERT
    → lance-spark-bundle
    → Lance REST Server (/v1/table/{id}/create)
    → GravitinoLanceTableOperations.createTable()
    → Gravitino Catalog API
    → catalog-lakehouse-generic/LanceTableOperations.createTableInternal()
    → Lance SDK Dataset.write().execute()  ← 版本号在此生成
    → datasetVersion = dataset.version()   ← 版本号 = 1, 2, 3...
```

**核心问题**：
- 版本号由 Lance SDK 内部生成（`Dataset.version()`）
- `_versions/` 目录由 Lance SDK 管理
- Gravitino 仅作为 metadata gateway，不参与版本生效控制

### 1.2 设计目标

让 Gravitino 从：

```
Lance REST catalog / metadata gateway
```

增强为：

```
Lance table version registry / commit coordinator
```

正确流程：

```
1. Writer 通过 Lance SDK 写入数据
2. Lance SDK 自然生成版本号 N
3. Lance SDK 写入 manifest 到 _versions/N.manifest
4. Writer 向 Gravitino 注册版本 N
5. Gravitino 原子登记 version -> manifest_path
6. 版本 N 正式生效，后续读取可见
```

---

## 2. 核心设计决策

### 2.1 版本号归属权

**决策：版本号由 Lance SDK 自然生成，Gravitino 仅负责登记**

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                    版本号归属权设计                                           │
│                                                                              │
│  Lance SDK 负责:                                                             │
│    ✓ 版本号生成 (1, 2, 3...)                                                  │
│    ✓ manifest 文件命名 (_versions/{version}.manifest)                        │
│    ✓ transaction 语义 (append, overwrite, delete)                            │
│    ✓ 冲突检测和 rebase                                                        │
│                                                                              │
│  Gravitino 负责:                                                             │
│    ✓ 版本原子登记                                                             │
│    ✓ 版本对外可见性控制                                                        │
│    ✓ 权限控制                                                                 │
│    ✓ 审计和 lineage                                                           │
└─────────────────────────────────────────────────────────────────────────────┘
```

### 2.2 为什么不采用预占模式

**预占模式的问题**：

```
❌ 预占模式流程:

ManifestStore 预占版本 11 (PENDING)
    │
    │ Lance SDK 不支持外部版本号
    ▼
Lance SDK 写入版本 5 (_versions/5.manifest)
    │
    │ 版本号不一致
    ▼
建立映射 11 → 5
    │
    │ manifest 文件名不匹配
    ▼
确认版本 11 生效 (映射到 Lance 版本 5)

问题:
  - 版本号不一致（ManifestStore v11 vs Lance v5）
  - manifest 文件名不使用 ManifestStore 版本
  - 需要维护版本映射关系
  - 流程复杂，违背 Lance 原生语义
```

**注册模式的优势**：

```
✅ 注册模式流程:

Lance SDK 写入版本 11 (_versions/11.manifest)
    │
    │ 版本号由 Lance SDK 自然生成
    ▼
Writer 向 Gravitino 注册版本 11
    │
    │ Gravitino 原子登记
    ▼
版本 11 正式生效

优点:
  - 版本号一致（无映射）
  - manifest 文件名清晰
  - 流程简单
  - 符合 Lance 原生语义
```

---

## 3. 整体架构

### 3.1 架构图

```
┌─────────────────────────────────────────────────────────────────────────────────────┐
│                           Lance Connector Version Registry 集成架构                   │
│                                                                                      │
│  ┌──────────────────┐                                                               │
│  │ Spark/Flink/Ray  │                                                               │
│  │      Writer      │                                                               │
│  └──────────────────┘                                                               │
│          │                                                                           │
│          │ INSERT/CREATE TABLE                                                       │
│          ▼                                                                           │
│  ┌─────────────────────────────────────────────────────────────────────────────────┐│
│  │                      Lance REST Server (port 9101)                               ││
│  │                                                                                  ││
│  │  ┌─────────────────────────────────────────────────────────────────────────────┐││
│  │  │  LanceTableVersionOperations (REST Controller)                               │││
│  │  │                                                                              │││
│  │  │  POST /lance/v1/table/{id}/version/create                                    │││
│  │  │      │                                                                        │││
│  │  │      │ Writer 提交 Lance SDK 生成的版本号                                    │││
│  │  │      │                                                                        │││
│  │  │      │ 请求: { version=N, manifestPath, idempotencyKey, ... }               │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  LanceTableVersionService                                                    │││
│  │  │      │                                                                        │││
│  │  │      │ 1. 校验 table 是否存在                                                │││
│  │  │      │ 2. 校验 version 是否已注册（CAS）                                     │││
│  │  │      │ 3. 原子写入 (table_id, version) → manifestPath                       │││
│  │  │      │ 4. 记录审计日志                                                       │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  PostgreSQL Database                                                         │││
│  │  │  lance_table_version                                                         │││
│  │  │      │                                                                        │││
│  │  │      │ UNIQUE(table_id, version)                                             │││
│  │  │      │ ← 关键：原子并发控制                                                   │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  返回响应: { status: "CREATED" } 或 { error: "TableVersionAlreadyExists" }   │││
│  │  │                                                                              │││
│  │  └─────────────────────────────────────────────────────────────────────────────┘││
│  │                                                                                  ││
│  │  ┌─────────────────────────────────────────────────────────────────────────────┐││
│  │  │  LanceTableOperations (原始接口)                                             │││
│  │  │  POST /v1/table/{id}/create                                                  │││
│  │  │      │                                                                        │││
│  │  │      │ 直接写入 Lance（不经过版本注册）                                       │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  GravitinoLanceTableOperations                                               │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  Gravitino Catalog API                                                       │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  catalog-lakehouse-generic                                                   │││
│  │  │      │                                                                        │││
│  │  │      ▼                                                                        │││
│  │  │  Lance SDK Dataset.write()                                                   │││
│  │  │                                                                              │││
│  │  └─────────────────────────────────────────────────────────────────────────────┘││
│  └─────────────────────────────────────────────────────────────────────────────────┘│
│                                                                                      │
│  ┌─────────────────────────────────────────────────────────────────────────────────┐│
│  │                          Lance Table Storage                                    ││
│  │  /path/to/table/.lance                                                          ││
│  │  ├── _versions/                                                                 ││
│  │  │   ├── 1.manifest  ← Lance SDK 自然生成                                      ││
│  │  │   ├── 2.manifest                                                             ││
│  │  │   ├── 11.manifest ← 注册版本号与 Lance 一致                                  ││
│  │  │   └───────────────                                                           ││
│  │  ├── data/                                                                      ││
│  │  │   └───────────────                                                           ││
│  │  └─────────────────────────────────────────────────────────────────────────────┘│
└─────────────────────────────────────────────────────────────────────────────────────┘
```

### 3.2 Writer 流程详解

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                        Writer 流程                                           │
│                                                                              │
│  Step 1: 获取表信息                                                          │
│  ─────────────────────                                                       │
│  Writer -> Gravitino: DescribeTable(tableId)                                │
│  Gravitino -> Writer: { location, storageOptions, latestVersion=10 }        │
│                                                                              │
│  Step 2: Lance SDK 写入                                                      │
│  ─────────────────────                                                       │
│  Writer -> Lance SDK:                                                        │
│    Dataset.write()                                                            │
│      .uri(location)                                                           │
│      .mode(APPEND)                                                            │
│      .storageOptions(storageOptions)                                          │
│      .execute()                                                               │
│                                                                              │
│  Lance SDK 内部行为:                                                          │
│    - 读取当前最新版本 (10)                                                    │
│    - 计算新版本号 (11)                                                        │
│    - 写入 data files                                                          │
│    - 生成 manifest 内容                                                       │
│    - 写入 _versions/11.manifest                                               │
│    - 返回 version=11                                                          │
│                                                                              │
│  Step 3: 版本注册                                                            │
│  ─────────────────────                                                       │
│  Writer -> Gravitino: CreateTableVersion                                     │
│    POST /lance/v1/table/{id}/version/create                                  │
│    {                                                                          │
│      "version": 11,                    ← Lance SDK 生成的版本号               │
│      "manifestPath": ".../11.manifest", ← Lance SDK 写入的路径               │
│      "manifestSize": 12345,                                                   │
│      "eTag": "abc123",                                                        │
│      "idempotencyKey": "job-123-attempt-1"                                    │
│    }                                                                          │
│                                                                              │
│  Gravitino 内部行为:                                                          │
│    - 校验 tableId 存在                                                        │
│    - INSERT lance_table_version (table_id, version=11, ...)                  │
│    - 唯一约束保证原子性                                                        │
│    - 如果成功: 返回 CREATED                                                   │
│    - 如果冲突: 返回 TableVersionAlreadyExists                                 │
│                                                                              │
│  Step 4: 处理冲突（如果发生）                                                  │
│  ─────────────────────                                                       │
│  Writer 收到 TableVersionAlreadyExists:                                      │
│    - Lance Runtime 判断是否可 rebase                                          │
│    - 如果可 rebase:                                                           │
│        - 重新写入 → 新版本号 12                                                │
│        - 重新注册 CreateTableVersion(version=12)                             │
│    - 如果不可 rebase:                                                          │
│        - 报错，transaction 失败                                               │
│                                                                              │
│  Step 5: 版本生效                                                            │
│  ─────────────────────                                                       │
│  版本注册成功后:                                                              │
│    - Reader 可以通过 Gravitino 访问版本 11                                    │
│    - Time travel 可以查询版本历史                                             │
│    - 审计日志记录提交信息                                                      │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## 4. 并发冲突处理

### 4.1 并发场景分析

```
场景：当前最新版本 v10，两个 Writer 同时提交

时间线：
T1: Writer A Lance SDK 写入 → 生成版本 11
T2: Writer B Lance SDK 写入 → 生成版本 11（相同版本号！）

    原因：两个 Writer 都基于 v10，都计算下一版本 = 11

T3: Writer A 调用 CreateTableVersion(version=11)
    → INSERT 成功 ✓
    → PostgreSQL 唯一约束 (table_id, version)
    → 第一次插入成功

T4: Writer B 调用 CreateTableVersion(version=11)
    → INSERT 失败 ✗
    → PostgreSQL 唯一约束冲突
    → 返回 TableVersionAlreadyExists

T5: Writer B 处理冲突
    → Lance Runtime 判断可 rebase
    → 重新读取最新版本 = 11
    → 重新写入 → 版本 12
    → 重新注册 CreateTableVersion(version=12)
    → 成功 ✓

结果：
  - 版本 11 由 Writer A 注册成功
  - 版本 12 由 Writer B 注册成功
  - 无数据丢失，版本历史完整
```

### 4.2 Lance SDK 并发行为

Lance SDK 在写入时可能生成相同版本号：

```java
// Lance SDK 内部版本生成逻辑（简化）
public long write(...) {
    // 读取当前最新版本
    long currentVersion = readLatestVersion();  // = 10
    
    // 计算下一版本
    long nextVersion = currentVersion + 1;      // = 11
    
    // 写入 manifest
    writeManifest(nextVersion);
    
    // 返回版本号
    return nextVersion;                         // = 11
}
```

**问题**：多个 Writer 同时执行上述流程时，可能生成相同的版本号。

**解决**：通过 Gravitino 版本注册阶段的 CAS 检测冲突。

---

## 5. 关键 API 设计

### 5.1 CreateTableVersion

**核心接口**：版本注册

```java
/**
 * 注册版本（版本由 Lance SDK 生成）
 *
 * @param tableId 表标识
 * @param version Lance SDK 生成的版本号
 * @param manifestPath Lance SDK 写入的 manifest 路径
 * @param manifestSize manifest 文件大小
 * @param eTag manifest 文件 ETag
 * @param namingScheme manifest 命名方案 (V1/V2)
 * @param metadata 操作元数据 (operation, job_id, engine)
 * @param idempotencyKey 幂等键
 * @return 注册结果
 * @throws TableVersionAlreadyExistsException 版本已存在（CAS冲突）
 */
POST /lance/v1/table/{id}/version/create

请求:
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "manifestSize": 12345,
  "eTag": "abc123",
  "namingScheme": "V2",
  "metadata": {
    "operation": "append",
    "job_id": "spark-job-001"
  },
  "idempotencyKey": "job-123-attempt-1"
}

成功响应 (200):
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "status": "CREATED",
  "commitTime": 1704067200000
}

冲突响应 (409):
{
  "error": "TableVersionAlreadyExists",
  "message": "table version 11 already exists",
  "retryable": true,
  "currentLatestVersion": 11
}
```

### 5.2 GetLatestVersion

```java
/**
 * 获取最新已注册版本（用于 Reader 和 Writer rebase）
 */
GET /lance/v1/table/{id}/version/latest

响应:
{
  "version": 11,
  "manifestPath": "s3://bucket/table/_versions/11.manifest",
  "namingScheme": "V2",
  "commitTime": 1704067200000
}
```

### 5.3 BatchCommitTables

```java
/**
 * 批量提交多表版本（原子操作）
 *
 * 适用场景:
 * - 分区表多个 partition 同时提交
 * - 数据表 + 索引表一起提交
 * - 样本表 + label 表一起提交
 */
POST /lance/v1/tables/batchCommit

请求:
{
  "operations": [
    {
      "createTableVersion": {
        "id": ["catalog", "schema", "table1"],
        "version": 11,
        "manifestPath": "s3://bucket/table1/_versions/11.manifest",
        "manifestSize": 12345,
        "eTag": "etag-1",
        "namingScheme": "V2"
      }
    },
    {
      "createTableVersion": {
        "id": ["catalog", "schema", "table2"],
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

响应:
{
  "results": [
    { "tableId": "catalog.schema.table1", "version": 11, "status": "CREATED" },
    { "tableId": "catalog.schema.table2", "version": 8, "status": "CREATED" }
  ],
  "commitTime": 1704067200000
}
```

---

## 6. Lance SDK 版本控制调研

### 6.1 调研结论

**调研时间**: 2026-05-15
**调研范围**: Lance SDK Java API、manifest 文件命名、版本生成机制

#### Q1: Lance SDK 是否支持外部指定版本号？

**结论: ❌ 不支持**

```java
// Dataset.write() API 完整参数列表
Dataset.write()
    .allocator(new RootAllocator())       // Arrow memory allocator
    .schema(convertColumnsToArrowSchema(columns))  // Arrow schema
    .uri(location)                        // Table location URI
    .mode(WriteParams.WriteMode.CREATE)   // Write mode (CREATE or OVERWRITE)
    .storageOptions(storageProps)         // Storage options (S3/GCS/etc)
    .execute();                           // 执行写入

// 没有 .withVersion() 或 .version() 参数
// 版本号在 execute() 后通过 dataset.version() 获取
long version = dataset.version();  // 版本由 Lance SDK 内部生成
```

#### Q2: manifest 文件命名规则？

**结论: 固定格式 `_versions/{version}.manifest`**

```
Lance 表存储结构:
/path/to/table/.lance/
├── _versions/
│   ├── 1.manifest    ← 版本 1
│   ├── 2.manifest    ← 版本 2
│   ├── 3.manifest    ← 版本 3
│   └───────────────
├── data/
│   └───────────────
```

#### Q3: Lance SDK 版本号生成机制？

**结论: 自然递增，基于当前最新版本**

```
Lance SDK 版本生成流程:

Dataset.write().execute()
    │
    ▼
┌─────────────────────────────────────────────────────────────┐
│  Lance SDK 内部:                                              │
│  1. 读取 _versions/ 目录                                      │
│  2. 找到当前最大版本号                                         │
│  3. 新版本号 = 最大版本号 + 1                                  │
│  4. 写入 _versions/{新版本号}.manifest                        │
│  5. 返回新版本号                                              │
└─────────────────────────────────────────────────────────────┘
    │
    ▼
long version = dataset.version();  // 获取生成的版本号
```

### 6.2 适配方案选择

基于调研结论，**必须采用注册模式**而非预占模式：

```
✅ 注册模式:
  - Lance SDK 自然生成版本号
  - Writer 向 Gravitino 注册
  - 版本号一致，无映射

❌ 预占模式:
  - ManifestStore 分配版本号
  - Lance SDK 不支持外部版本号
  - 需要版本映射，复杂且违背 Lance 语义
```

---

## 7. 数据模型设计

### 7.1 主表结构

```sql
CREATE TABLE lance_table_version (
  id BIGSERIAL PRIMARY KEY,
  
  -- 表标识
  catalog_name VARCHAR(64),
  schema_name VARCHAR(64),
  table_name VARCHAR(64),
  table_id VARCHAR(255) NOT NULL,      -- 完整标识: catalog.schema.table
  
  -- 版本信息（直接使用 Lance 版本号）
  version BIGINT NOT NULL,              -- Lance SDK 生成的版本号
  
  -- Manifest 信息
  manifest_path VARCHAR(512) NOT NULL,
  manifest_size BIGINT,
  etag VARCHAR(64),
  naming_scheme VARCHAR(32),            -- V1 / V2
  
  -- 元数据
  metadata JSON,                        -- operation, job_id, engine 等
  commit_time BIGINT NOT NULL,
  committer VARCHAR(128),
  
  -- 幂等
  idempotency_key VARCHAR(128),
  
  -- 状态
  status VARCHAR(32) DEFAULT 'CREATED',  -- CREATED / DELETED
  
  -- 审计
  created_at BIGINT,
  deleted_at BIGINT DEFAULT 0,
  
  -- 唯一约束（核心并发控制）
  CONSTRAINT uq_table_version UNIQUE(table_id, version)
);

-- 索引优化
CREATE INDEX idx_table_status ON lance_table_version(table_id, status);
CREATE INDEX idx_table_commit_time ON lance_table_version(table_id, commit_time DESC);
CREATE INDEX idx_idempotency_key ON lance_table_version(idempotency_key);
CREATE UNIQUE INDEX idx_audit_idempotency ON lance_version_audit(idempotency_key);
```

### 7.2 审计表结构

```sql
CREATE TABLE lance_version_audit (
  id BIGSERIAL PRIMARY KEY,
  table_id VARCHAR(255),
  version BIGINT,
  operation VARCHAR(32),              -- CREATE_VERSION / DELETE_VERSION
  result VARCHAR(16),                 -- SUCCESS / FAILURE / CONFLICT
  idempotency_key VARCHAR(128),
  committer VARCHAR(128),
  details JSON,
  timestamp BIGINT
);
```

---

## 8. 实现计划

### 8.1 阶段划分

| 阶段 | 内容 | 文件位置 |
|------|------|----------|
| Phase 1 | LanceTableVersionService 核心接口 | lance-common/service |
| Phase 2 | REST API 端点 | lance-rest-server/rest |
| Phase 3 | 幂等和错误处理 | lance-common/service |
| Phase 4 | BatchCommitTables | lance-rest-server/rest |
| Phase 5 | Lance connector 集成 | catalog-lakehouse-generic |

### 8.2 需要新增的文件

#### Phase 1: Service 层

```
lance-common/src/main/java/org/apache/gravitino/lance/common/
├── service/
│   ├── LanceTableVersionService.java              -- 接口
│   └── impl/LanceTableVersionServiceImpl.java     -- 实现
├── model/
│   ├── CreateTableVersionRequest.java             -- 请求模型
│   ├── CreateTableVersionResponse.java            -- 响应模型
│   ├── BatchCommitTablesRequest.java              -- 批量请求
│   └── BatchCommitTablesResponse.java             -- 批量响应
├── po/
│   └── LanceTableVersionPO.java                   -- 持久化对象
├── mapper/
│   ├── LanceTableVersionMapper.java               -- MyBatis Mapper
│   └── LanceTableVersionSQLProvider.java          -- SQL Provider
├── exception/
│   ├── TableVersionAlreadyExistsException.java    -- 版本冲突
│   ├── CommitUnknownException.java                -- 未知结果
│   └── IdempotencyConflictException.java          -- 幂等冲突
```

#### Phase 2: REST 层

```
lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/
├── LanceTableVersionOperations.java               -- 版本注册端点
├── LanceBatchCommitOperations.java                -- 批量提交端点
```

### 8.3 需要删除的文件

```
lance-common/src/main/java/org/apache/gravitino/lance/common/
├── service/
│   ├── CommitTableService.java                    -- 删除（改用 LanceTableVersionService）
│   └── impl/CommitTableServiceImpl.java           -- 删除
├── model/
│   ├── CommitTableRequest.java                    -- 删除
│   ├── CommitTableResult.java                     -- 删除
│   ├── ReserveVersionRequest.java                 -- 删除（不再预占）
│   ├── ConfirmVersionRequest.java                 -- 删除（不再确认）

lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/
├── CommitTableOperations.java                     -- 删除
```

### 8.4 需要修改的文件

```sql
-- 数据库表重构
ALTER TABLE manifest_store_table_version 
  RENAME TO lance_table_version;

-- 删除不需要的字段
ALTER TABLE lance_table_version 
  DROP COLUMN lance_internal_version;  -- 删除版本映射字段

-- 修改状态约束
ALTER TABLE lance_table_version 
  MODIFY COLUMN status VARCHAR(32) DEFAULT 'CREATED';  -- 移除 PENDING
```

---

## 9. Lance REST Server 集成

### 9.1 LanceRESTService 依赖注入

```java
// LanceRESTService.java
public void serviceInit(Map<String, String> properties, boolean auxMode) {
    LanceConfig lanceConfig = new LanceConfig(properties);
    
    // 初始化 LanceTableVersionService
    SqlSessionFactory sqlSessionFactory = initLanceTableVersionDatabase(lanceConfig);
    LanceTableVersionService versionService = 
        new LanceTableVersionServiceImpl(sqlSessionFactory);
    
    // 依赖注入
    resourceConfig.register(new AbstractBinder() {
        @Override
        protected void configure() {
            bind(lanceNamespace).to(NamespaceWrapper.class).ranked(1);
            bind(versionService).to(LanceTableVersionService.class).ranked(1);  // 版本注册服务
        }
    });
}
```

### 9.2 REST 端点注册

```java
// LanceTableVersionOperations.java
@Path("/lance/v1/table/{id}/version")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class LanceTableVersionOperations {

    private final LanceTableVersionService versionService;

    @Inject
    public LanceTableVersionOperations(LanceTableVersionService versionService) {
        this.versionService = versionService;
    }

    @POST
    @Path("/create")
    public Response createTableVersion(
        @PathParam("id") String tableId,
        CreateTableVersionRequest request) {
        try {
            CreateTableVersionResponse response = 
                versionService.createTableVersion(tableId, request);
            return Response.ok(response).build();
        } catch (TableVersionAlreadyExistsException e) {
            return Response.status(Response.Status.CONFLICT)
                .entity(createConflictResponse(e))
                .build();
        }
    }

    @GET
    @Path("/latest")
    public Response getLatestVersion(@PathParam("id") String tableId) {
        CreateTableVersionResponse response = versionService.getLatestVersion(tableId);
        if (response == null) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        return Response.ok(response).build();
    }

    @GET
    @Path("/{version}")
    public Response getVersion(
        @PathParam("id") String tableId,
        @PathParam("version") Long version) {
        CreateTableVersionResponse response = versionService.getVersion(tableId, version);
        if (response == null) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        return Response.ok(response).build();
    }

    @GET
    @Path("/list")
    public Response listVersions(
        @PathParam("id") String tableId,
        @QueryParam("page_token") Long pageToken,
        @QueryParam("page_size") @DefaultValue("20") int pageSize) {
        List<CreateTableVersionResponse> versions = 
            versionService.listVersions(tableId, pageToken, pageSize);
        return Response.ok(new VersionListResponse(versions)).build();
    }
}
```

---

## 10. Lance Connector 层集成

### 10.1 当前写入入口

```java
// catalog-lakehouse-generic/LanceTableOperations.createTableInternal()
try (Dataset dataset = Dataset.write()
    .allocator(new RootAllocator())
    .schema(convertColumnsToArrowSchema(columns))
    .uri(location)
    .mode(WriteParams.WriteMode.CREATE)
    .execute()) {
    
    long lanceVersion = dataset.version();  // Lance SDK 生成的版本号
    
    // 当前：直接返回，无版本注册
    return lanceVersion;
}
```

### 10.2 改进后的写入入口

```java
// catalog-lakehouse-generic/LanceTableOperations.createTableInternal()
try (Dataset dataset = Dataset.write()
    .allocator(new RootAllocator())
    .schema(convertColumnsToArrowSchema(columns))
    .uri(location)
    .mode(WriteParams.WriteMode.CREATE)
    .execute()) {
    
    long lanceVersion = dataset.version();  // Lance SDK 生成的版本号
    
    // 新增：向 Gravitino 注册版本
    if (shouldRegisterVersion(properties)) {
        String manifestPath = location + "/_versions/" + lanceVersion + ".manifest";
        
        CreateTableVersionRequest request = CreateTableVersionRequest.builder()
            .tableId(tableId)
            .version(lanceVersion)           // Lance 版本号
            .manifestPath(manifestPath)      // Lance manifest 路径
            .manifestSize(getManifestSize(manifestPath))
            .eTag(calculateETag(manifestPath))
            .namingScheme("V2")
            .idempotencyKey(properties.get("request_id"))
            .metadata(Map.of("operation", "create"))
            .build();
        
        // 调用 Gravitino 版本注册服务
        LanceTableVersionClient client = getLanceVersionClient();
        CreateTableVersionResponse response = client.createTableVersion(request);
        
        if (response.getError() != null) {
            // 处理版本冲突
            handleVersionConflict(response, dataset);
        }
    }
    
    return lanceVersion;
}
```

---

## 11. 验收标准

### 11.1 功能验收

| 验收项 | 测试方法 |
|--------|----------|
| 版本注册成功 | 单次写入，版本注册成功 |
| 并发冲突检测 | 两 Writer 同时提交相同版本，只有一个成功 |
| 幂等处理 | 相同 idempotencyKey 重试，返回相同结果 |
| 版本查询 | GetLatestVersion 返回最新已注册版本 |
| 版本历史 | ListVersions 返回完整版本历史 |
| 批量提交 | BatchCommitTables 多表原子提交 |

### 11.2 端到端验证

```java
@Test
void testLanceVersionRegistryE2E() {
    // 1. Spark INSERT
    spark.sql("INSERT INTO lance_table VALUES (...)");
    
    // 2. Lance SDK 写入完成
    Dataset dataset = Dataset.open(tableLocation);
    long lanceVersion = dataset.version();
    
    // 3. Writer 注册版本
    CreateTableVersionResponse response = 
        gravitinoClient.createTableVersion(tableId, lanceVersion, manifestPath);
    
    // 4. 验证注册成功
    assertEquals("CREATED", response.getStatus());
    
    // 5. 验证 Reader 可访问
    CreateTableVersionResponse latest = 
        gravitinoClient.getLatestVersion(tableId);
    assertEquals(lanceVersion, latest.getVersion());
    
    // 6. 验证数据可读
    Dataset readDataset = Dataset.open(latest.getManifestPath());
    assertEquals(expectedRowCount, readDataset.count());
}
```

---

## 12. 风险与缓解

| 风险 | 缓解措施 |
|------|----------|
| Lance SDK 版本号冲突 | 注册阶段 CAS 检测，Writer rebase 重试 |
| orphan manifest | 后台清理任务，扫描未注册 manifest |
| 注册超时 | idempotencyKey 幂等重试，CommitUnknown 错误码 |
| Writer 绕过注册 | 权限隔离，_versions 写权限限制 |
| 批量提交失败 | 原子事务，全部回滚 |

---

## 13. 下一步行动

1. **Phase 1**: 实现 LanceTableVersionService 核心接口
2. **Phase 2**: REST API 端点开发
3. **Phase 3**: 幂等和错误处理完善
4. **Phase 4**: Lance connector 集成
5. **Phase 5**: E2E 测试验证

---

## 14. 参考资料

- Lance Catalog-Aware Commits 调研报告
- Lance Namespace REST API Specification
- Lance SDK Java API 文档
- Gravitino Lance REST Server 架构文档