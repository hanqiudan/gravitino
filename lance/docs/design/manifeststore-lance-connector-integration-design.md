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
# Lance Connector ManifestStore 集成设计文档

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
    → datasetVersion = ignored.version()   ← 版本号 = 1, 2, 3...
```

**核心问题**：
- 版本号由 Lance SDK 内部生成（`Dataset.version()`）
- `_versions/` 目录由 Lance SDK 管理
- Gravitino/MetaStore 只能"事后记录"，不能参与版本生效控制

### 1.2 方案五的正确流程

根据需求文档，方案五的核心是：

```text
writer/runtime 生成候选 manifest
Catalog/ManifestStore 负责 version -> manifest_location 的原子登记
新版本是否正式生效，由 Catalog 协调
```

正确流程：

```
1. Writer 读取当前最新版本（从 ManifestStore）
2. Writer 计算下一版本号 = latest + 1
3. Writer 向 ManifestStore 预占版本号 (CreateVersionIfNotExists)
4. 预占成功 → Writer 拥有该版本的提交权
5. 预占失败 → 版本冲突，重新计算版本号
6. Writer 生成候选 manifest（带预占的版本号）
7. Writer 写入 data files 和 manifest 到对象存储
8. Writer 调用 ManifestStore 确认版本生效
9. 版本正式生效，后续读取可见
```

### 1.3 当前实现 vs 正确实现

| 维度 | 当前实现 | 正确实现 |
|------|----------|----------|
| 版本号来源 | Lance SDK 生成 | ManifestStore 分配 |
| 版本生效时机 | Lance SDK write 成效 | ManifestStore 登记生效 |
| 并发协调 | Lance SDK 依赖存储原子写 | ManifestStore 中心协调 |
| Gravitino 角色 | 事后记录 | 版本协调 gatekeeper |

---

## 2. 技术调研

### 2.1 Lance SDK 版本控制机制

**Lance SDK 当前行为**：
- `Dataset.write().execute()` 自动创建版本 1
- 后续 append 通过 `Dataset.update().execute()` 增加版本
- 版本号存储在 `.lance/_versions/{version}.manifest`

**关键接口**：
```java
// Dataset.write() - 创建新表
Dataset.write()
    .allocator(allocator)
    .schema(schema)
    .uri(location)
    .mode(WriteMode.CREATE)  // 或 OVERWRITE
    .execute();

// 获取版本
long version = dataset.version();
```

**调研结论**：
- Lance SDK **不支持外部指定版本号**
- 版本号是 Lance 内部递增序列
- 需要在 connector 层适配，而非修改 Lance SDK

### 2.2 Lance REST Server 写入入口

**关键位置**：`lance-rest-server/LanceTableOperations.createTable()`

```java
// Line 121-130
CreateTableResponse response = lanceNamespace
    .asTableOps()
    .createTable(tableId, mode, delimiter, tableLocation, props, arrowStreamBody);
```

这是 HTTP 请求到内部操作的桥接点。

### 2.3 catalog-lakehouse-generic Lance SDK 调用

**关键位置**：`catalog-lakehouse-generic/LanceTableOperations.createTableInternal()`

```java
// Line 281-291
try (Dataset ignored = Dataset.write()
    .allocator(new RootAllocator())
    .schema(convertColumnsToArrowSchema(columns))
    .uri(location)
    .mode(WriteParams.WriteMode.CREATE)
    .execute()) {
    long datasetVersion = ignored.version();  // 版本号在此获取
    // ...
}
```

---

## 3. 设计方案

### 3.1 整体架构

```
┌─────────────────────────────────────────────────────────────────────────────────────┐
│                           Lance Connector ManifestStore 集成架构                      │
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
│  │  ┌─────────────────────────────────────────────────────────────────────────────┐││
│  │  │  LanceTableOperations (REST Controller)                                     │││
│  │  │  POST /v1/table/{id}/create                                                 │││
│  │  │      │                                                                      │││
│  │  │      │ 检查 ManifestStore 是否启用                                          │││
│  │  │      │                                                                      │││
│  │  │      ├─ ManifestStore 未启用 → 直接调用 Lance SDK                           │││
│  │  │      │                                                                      │││
│  │  │      ├─ ManifestStore 启用 ★                                               │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 1. 查询 ManifestStore 获取当前最新版本                        │││
│  │  │      │      │    GET /v1/manifeststore/tableversion/{tableId}/latest        │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 2. 计算下一版本号 = latest + 1                                │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 3. 预占版本号                                                 │││
│  │  │      │      │    POST /v1/manifeststore/tableversion/create                │││
│  │  │      │      │    { table_id, version=N+1, status="PENDING" }               │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 4. 预占成功 → 继续写入                                        │││
│  │  │      │      │    预占失败 → 冲突，重新获取版本                              │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 5. 调用 Lance SDK write (用预占的版本号命名 manifest)         │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 6. Lance SDK 写入成功                                         │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 7. 确认版本生效                                               │││
│  │  │      │      │    POST /v1/manifeststore/tableversion/{id}/confirm          │││
│  │  │      │      │    { version=N+1, status="ACTIVE", manifest_path=... }       │││
│  │  │      │      │                                                              │││
│  │  │      │      │ 8. 返回成功响应                                               │││
│  │  │      │      │                                                              │││
│  │  │      │      ▼                                                              │││
│  │  │      │  GravitinoLanceTableOperations                                      │││
│  │  │      │      │                                                              │││
│  │  │      │      │ (如果 ManifestStore 未启用，直接调用原流程)                    │││
│  │  │      │      │                                                              │││
│  │  │      │      ▼                                                              │││
│  │  │      │  Gravitino Catalog API                                              │││
│  │  │      │      │                                                              │││
│  │  │      │      ▼                                                              │││
│  │  │      │  catalog-lakehouse-generic                                          │││
│  │  │      │      │                                                              │││
│  │  │      │      │ Lance SDK Dataset.write()                                    │││
│  │  │      │      │                                                              │││
│  │  │      │      ▼                                                              │││
│  │  │      │  Lance Storage (_versions/)                                         │││
│  │  │      │                                                                      │││
│  │  │      └──────────────────────────────────────────────────────────────────────│││
│  │  └─────────────────────────────────────────────────────────────────────────────┘││
│  │                                                                                  ││
│  │  ┌─────────────────────────────────────────────────────────────────────────────┐││
│  │  │  ManifestStore REST API                                                      │││
│  │  │  ┌─────────────────────────────────────────────────────────────────────────┐│││
│  │  │  │  ManifestStoreTableVersionOperations                                    ││││
│  │  │  │  ├── POST /create          创建/预占版本                                ││││
│  │  │  │  ├── POST /confirm         确认版本生效                                 ││││
│  │  │  │  ├── GET  /{tableId}/latest 获取最新版本                                ││││
│  │  │  │  ├── GET  /{tableId}/version/{version} 获取特定版本                     ││││
│  │  │  │  ├── GET  /{tableId}/list   列出所有版本                                ││││
│  │  │  │  └─────────────────────────────────────────────────────────────────────┘│││
│  │  │  ┌─────────────────────────────────────────────────────────────────────────┐│││
│  │  │  │  ManifestStoreTableVersionService                                       ││││
│  │  │  │  ├── createVersionIfNotExists(tableId, version, status=PENDING)         ││││
│  │  │  │  ├── confirmVersion(tableId, version, manifestPath) → ACTIVE            ││││
│  │  │  │  ├── getLatestVersion(tableId)                                          ││││
│  │  │  │  ├── versionExists(tableId, version)                                    ││││
│  │  │  │  └─────────────────────────────────────────────────────────────────────┘│││
│  │  │  ┌─────────────────────────────────────────────────────────────────────────┐│││
│  │  │  │  PostgreSQL Database                                                    ││││
│  │  │  │  manifest_store_table_version                                           ││││
│  │  │  │  ├── table_id, version, manifest_path                                   ││││
│  │  │  │  ├── status (PENDING → ACTIVE)                                          ││││
│  │  │  │  ├── UNIQUE(table_id, version)                                          ││││
│  │  │  │  └─────────────────────────────────────────────────────────────────────┘│││
│  │  │  └─────────────────────────────────────────────────────────────────────────┘│││
│  │  └─────────────────────────────────────────────────────────────────────────────┘││
│  └─────────────────────────────────────────────────────────────────────────────────┘│
│                                                                                      │
│  ┌─────────────────────────────────────────────────────────────────────────────────┐│
│  │                          Lance Table Storage                                    ││
│  │  /path/to/table/.lance                                                          ││
│  │  ├── _versions/                                                                 ││
│  │  │   ├── 1.manifest  ← ManifestStore 预占的版本号                              ││
│  │  │   ├── 2.manifest                                                             ││
│  │  │   └───────────────                                                           ││
│  │  ├── data/                                                                      ││
│  │  │   └───────────────                                                           ││
│  │  └─────────────────────────────────────────────────────────────────────────────┘│
└─────────────────────────────────────────────────────────────────────────────────────┘
```

### 3.2 版本状态模型

```text
版本状态流转：

PENDING (预占) → ACTIVE (生效) → DELETED (删除)

          ┌─────────────────────────────────────────────────────────────┐
          │                                                             │
          │  Writer 请求预占版本                                         │
          │  POST /create { version=N, status="PENDING" }               │
          │                                                             │
          ▼                                                             │
     ┌─────────┐                                                        │
     │ PENDING │  ← 版本号已预占，等待写入完成                           │
     └─────────┘                                                        │
          │                                                             │
          │  Lance SDK 写入成功                                          │
          │  Writer 确认生效                                             │
          │  POST /confirm { version=N, manifest_path=... }             │
          │                                                             │
          ▼                                                             │
     ┌─────────┐                                                        │
     │ ACTIVE  │  ← 版本正式生效，可被读取                               │
     └─────────┘                                                        │
          │                                                             │
          │  表删除 / 版本清理                                           │
          │                                                             │
          ▼                                                             │
     ┌─────────┐                                                        │
     │ DELETED │  ← 版本已删除                                           │
     └─────────┘                                                        │
          │                                                             │
          └─────────────────────────────────────────────────────────────┘
```

### 3.3 并发冲突处理

```text
并发 Writer A 和 Writer B 同时基于 v10 提交：

时间线：
T1: Writer A 读取最新版本 = 10
T2: Writer B 读取最新版本 = 10
T3: Writer A 计算下一版本 = 11
T4: Writer B 计算下一版本 = 11
T5: Writer A 预占版本 11 → 成功 ★ (ManifestStore 唯一约束)
T6: Writer B 预占版本 11 → 失败 ✗ (版本 11 已存在)
    │
    │ Writer B 进入冲突处理：
    │   1. 重新查询最新版本 = 11 (Writer A 已预占)
    │   2. 计算下一版本 = 12
    │   3. 预占版本 12 → 成功
    │   4. 继续写入
    │
T7: Writer A Lance SDK 写入完成
T8: Writer A 确认版本 11 生效 → ACTIVE
T9: Writer B Lance SDK 写入完成
T10: Writer B 确认版本 12 生效 → ACTIVE

结果：
  - 版本 11 由 Writer A 成功占用
  - 版本 12 由 Writer B 成功占用
  - 无版本冲突，两者都成功提交
```

### 3.4 关键 API 设计

#### 3.4.1 版本预占接口

```java
/**
 * 预占版本号（PENDING 状态）
 * 
 * @param tableId 表标识
 * @param version 要预占的版本号
 * @param requestId 请求ID（幂等）
 * @return 预占结果
 */
POST /v1/manifeststore/tableversion/reserve
{
  "table_id": "catalog.schema.table",
  "version": 11,
  "request_id": "uuid-xxx"
}

Response 200: { "status": "PENDING", "version": 11 }  // 预占成功
Response 409: { "error": "VERSION_EXISTS" }           // 版本已存在
```

#### 3.4.2 版本确认接口

```java
/**
 * 确认版本生效（从 PENDING → ACTIVE）
 * 
 * @param tableId 表标识
 * @param version 版本号
 * @param manifestPath Lance manifest 文件路径
 */
POST /v1/manifeststore/tableversion/{tableId}/confirm
{
  "version": 11,
  "manifest_path": "/path/to/_versions/11.manifest",
  "manifest_size": 1024,
  "e_tag": "md5hash"
}

Response 200: { "status": "ACTIVE", "version": 11 }  // 生效成功
Response 404: { "error": "VERSION_NOT_RESERVED" }    // 版本未预占
```

---

## 4. 实现计划

### 4.1 阶段划分

| 阶段 | 内容 | 文件位置 |
|------|------|----------|
| Phase 1 | ManifestStore 数据层 | lance-common (已完成) |
| Phase 2 | ManifestStore REST API | lance-rest-server (已完成) |
| Phase 3 | Lance REST Server 写入拦截 | lance-rest-server/LanceTableOperations |
| Phase 4 | 版本预占/确认流程 | GravitinoLanceTableOperations |
| Phase 5 | Lance SDK manifest 命名适配 | catalog-lakehouse-generic/LanceTableOperations |
| Phase 6 | 端到端验证 | 集成测试 |

### 4.2 需要修改的文件

#### Phase 3: Lance REST Server 写入拦截

**文件**: `lance-rest-server/src/main/java/org/apache/gravitino/lance/service/rest/LanceTableOperations.java`

**修改点**:
```java
@POST
@Path("/create")
public Response createTable(...) {
    // 新增：检查 ManifestStore 是否启用
    if (manifestStoreEnabled) {
        // 新增：预占版本号流程
        Long reservedVersion = reserveNextVersion(tableId);
        // 新增：传递预占版本号到下游
        props.put(LANCE_RESERVED_VERSION, reservedVersion);
    }
    
    CreateTableResponse response = lanceNamespace.asTableOps().createTable(...);
    
    // 新增：确认版本生效
    if (manifestStoreEnabled) {
        confirmVersion(tableId, reservedVersion, response.getLocation());
    }
    
    return Response.ok(response).build();
}
```

#### Phase 4: 版本预占/确认流程

**文件**: `lance-common/src/main/java/org/apache/gravitino/lance/common/ops/gravitino/GravitinoLanceTableOperations.java`

**新增方法**:
```java
public class GravitinoLanceTableOperations {
    
    /**
     * 预占下一版本号
     */
    private Long reserveNextVersion(String tableId) {
        ManifestStoreTableVersionPO latest = versionService.getLatestVersion(tableId);
        Long nextVersion = (latest == null) ? 1L : latest.getVersion() + 1;
        
        // 尝试预占，失败则重试
        while (true) {
            try {
                versionService.createVersionIfNotExists(
                    tableId, nextVersion, null, "PENDING", requestId);
                return nextVersion;
            } catch (VersionConflictException e) {
                // 重新获取最新版本
                latest = versionService.getLatestVersion(tableId);
                nextVersion = latest.getVersion() + 1;
            }
        }
    }
    
    /**
     * 确认版本生效
     */
    private void confirmVersion(String tableId, Long version, String manifestPath) {
        versionService.updateVersionStatus(tableId, version, "ACTIVE", manifestPath);
    }
}
```

#### Phase 5: Lance SDK manifest 命名适配

**文件**: `catalogs/catalog-lakehouse-generic/src/main/java/org/apache/gravitino/catalog/lakehouse/lance/LanceTableOperations.java`

**修改点**:
```java
// createTableInternal() 方法
String reservedVersion = properties.get(LANCE_RESERVED_VERSION);
if (reservedVersion != null) {
    // 使用预占的版本号命名 manifest
    // Lance SDK 会写入 _versions/{reservedVersion}.manifest
}
```

**注意**: 需要调研 Lance SDK 是否支持指定 manifest 文件名。

---

## 5. Lance SDK 适配调研

### 5.1 调研结论

**调研时间**: 2026-05-15
**调研范围**: Lance SDK Java API、manifest 文件命名、commit handler 接口

#### Q1: Lance SDK 是否支持外部指定版本号？

**结论: ❌ 不支持**

证据：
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
long version = dataset.version();  // 版本 = 1 (新建表)
```

WriteParams 可用选项：
| Option | Description |
|--------|-------------|
| WriteMode | CREATE or OVERWRITE |
| withMaxRowsPerFile | Maximum rows per file |
| withMaxBytesPerFile | Maximum bytes per file |
| withMaxRowsPerGroup | Maximum rows per group |
| withStorageOptions | Cloud storage options |

#### Q2: manifest 文件命名规则是否可自定义？

**结论: ❌ 不可自定义**

证据：
- 命名格式固定: `_versions/{version}.manifest`
- `{version}` 是 Lance SDK 内部递增整数 (1, 2, 3...)
- `_versions/` 目录由 Lance SDK 内部管理

#### Q3: Lance SDK 是否有 ExternalManifestCommitHandler？

**结论: ❌ Gravitino 项目中未发现**

在 Gravitino 使用的 Lance SDK Java 绑定中，未发现 ExternalManifestCommitHandler 或类似的 commit hook 接口。

### 5.2 Lance SDK 版本号生成机制

```
Lance SDK 内部版本生成流程：

Dataset.write().execute()
    │
    ▼ (Lance SDK 内部)
┌─────────────────────────────────────────────────────────┐
│ 1. 检查 _versions/ 目录是否存在                           │
│ 2. 如果不存在 → 创建版本 1                                │
│ 3. 如果存在 → 读取现有版本 → 创建下一版本                  │
│ 4. 写入 manifest 文件: _versions/{version}.manifest      │
│ 5. 返回 Dataset 对象，包含 version 属性                   │
└─────────────────────────────────────────────────────────┘
    │
    ▼ (Gravitino 获取)
long version = dataset.version();
```

### 5.3 可行的适配方案

由于 Lance SDK 不支持外部版本号，有以下适配方案：

#### 方案 A: 混合版本映射（推荐）

**原理**: ManifestStore 版本和 Lance 版本分开管理，建立映射关系

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        混合版本映射架构                                   │
│                                                                          │
│  ManifestStore Version    Lance Internal Version                         │
│  ┌─────────────────┐      ┌─────────────────┐                           │
│  │ Version Registry│      │ Lance _versions/│                           │
│  │                 │      │                 │                           │
│  │ v1 (ACTIVE)     │─────▶│ 1.manifest      │  ← 映射                   │
│  │ v2 (ACTIVE)     │─────▶│ 2.manifest      │                           │
│  │ v3 (PENDING)    │ ─    │                 │  ← 预占但未写入            │
│  │                 │      │                 │                           │
│  └─────────────────┘      └─────────────────┘                           │
│                                                                          │
│  manifest_store_table_version 表增加字段:                                │
│  - lance_internal_version: Lance SDK 生成的实际版本号                    │
│  - manifest_store_version: ManifestStore 协调的版本号                    │
│                                                                          │
│  读取流程:                                                               │
│  1. 查询 ManifestStore 获取最新版本                                      │
│  2. 从映射关系获取 lance_internal_version                                │
│  3. 用 lance_internal_version 访问 Lance _versions/                     │
│                                                                          │
│  写入流程:                                                               │
│  1. 向 ManifestStore 预占版本号 N                                        │
│  2. Lance SDK 写入 → 生成内部版本 M                                      │
│  3. 在 ManifestStore 建立映射: N → M                                     │
│  4. 确认版本 N 生效                                                       │
└─────────────────────────────────────────────────────────────────────────┘
```

**优点**:
- 不修改 Lance SDK
- Lance 原生语义完全保留
- ManifestStore 作为版本协调中心
- 读取层通过 ManifestStore 找到正确版本

**缺点**:
- 版本号可能不一致（ManifestStore v3 → Lance v2）
- 需要额外映射查询

**数据库设计**:
```sql
CREATE TABLE manifest_store_table_version (
  id BIGSERIAL PRIMARY KEY,
  table_id VARCHAR(255) NOT NULL,
  version BIGINT NOT NULL,                    -- ManifestStore 版本号
  lance_internal_version BIGINT,              -- Lance SDK 生成的实际版本
  manifest_path VARCHAR(512) NOT NULL,
  manifest_size BIGINT,
  e_tag VARCHAR(64),
  status VARCHAR(32),                         -- PENDING/ACTIVE
  naming_scheme VARCHAR(128),
  metadata VARCHAR(1024),
  created_at BIGINT,
  created_by VARCHAR(128),
  request_id VARCHAR(128),
  deleted_at BIGINT DEFAULT 0,
  CONSTRAINT uq_table_version UNIQUE(table_id, version)
);
```

#### 方案 B: 后写入 manifest 重命名

**原理**: Lance SDK 写入后，重命名 manifest 文件为预占版本号

```
写入流程:
1. ManifestStore 预占版本 11 (PENDING)
2. Lance SDK 写入 → 生成 _versions/5.manifest
3. Connector 层重命名: 5.manifest → 11.manifest
4. ManifestStore 确认版本 11 生效 (ACTIVE)

问题:
- Lance SDK 可能期望特定版本号顺序
- 重命名可能破坏 Lance 内部一致性
- 有风险，不推荐
```

#### 方案 C: 自定义 manifest 写入（高级）

**原理**: Lance SDK 生成 manifest 内容，Connector 写入自定义路径

```
写入流程:
1. Lance SDK 生成 manifest 内容（内存中）
2. 不调用 Lance SDK 文件写入
3. Connector 写入: _versions/{reserved_version}.manifest
4. Lance SDK 需要知道如何找到 manifest

问题:
- 需要 Lance SDK 暴露 manifest 生成接口
- 可能需要 Lance SDK 源码修改
- 复杂度高，暂不考虑
```

### 5.4 推荐方案: 混合版本映射（方案 A）

**选择理由**:
1. 不侵入 Lance SDK
2. Lance 原生语义完全保留
3. ManifestStore 作为版本协调中心
4. 实现复杂度可控

**实现步骤**:

1. **扩展 ManifestStore 数据模型**
   - 增加 `lance_internal_version` 字段
   - 存储映射关系

2. **版本预占流程**
   ```
   Writer 查询 ManifestStore.latest_version = 10
   Writer 计算下一版本 = 11
   Writer 预占版本 11 (PENDING)
   Lance SDK 写入 → 内部版本 = 5
   Writer 更新映射: version=11, lance_internal_version=5
   Writer 确认版本 11 生效 (ACTIVE)
   ```

3. **版本读取流程**
   ```
   Reader 查询 ManifestStore.latest_version = 11
   Reader 获取 lance_internal_version = 5
   Reader 访问 Lance: _versions/5.manifest
   ```

4. **并发处理**
   ```
   Writer A 预占版本 11 → 成功
   Writer B 预占版本 11 → 失败
   Writer B 预占版本 12 → 成功
   
   Lance SDK 写入:
   Writer A → Lance 内部版本 5
   Writer B → Lance 内部版本 6
   
   映射:
   ManifestStore 11 → Lance 5
   ManifestStore 12 → Lance 6
   ```

### 5.5 Lance SDK 版本信息

**来源**: `gradle/libs.versions.toml`

```toml
lance = "2.0.1"           # Lance Java SDK
lance-namespace = "0.4.5" # Lance Namespace
```

---

## 6. 验收标准

### 6.1 功能验收

| 验收项 | 测试方法 |
|--------|----------|
| 版本预占 | 单次写入，版本预占成功 |
| 并发冲突 | 两个 Writer 同时预占同一版本，只有一个成功 |
| 版本生效 | 预占 → 写入 → 确认，版本可读取 |
| 幂等处理 | 同一 requestId 重复请求，返回相同结果 |

### 6.2 端到端验证

```java
// E2E 测试流程
@Test
void testManifestStoreE2ECommit() {
    // 1. Spark INSERT
    spark.sql("INSERT INTO lance_table VALUES (...)");
    
    // 2. 验证 ManifestStore 版本
    ManifestStoreTableVersionPO version = versionService.getLatestVersion(tableId);
    assertNotNull(version);
    assertEquals("ACTIVE", version.getStatus());
    
    // 3. 验证 Lance 文件
    Path manifestPath = Path.of(version.getManifestPath());
    assertTrue(Files.exists(manifestPath));
    
    // 4. 验证数据可读
    Dataset dataset = Dataset.open(manifestPath);
    assertEquals(expectedRowCount, dataset.count());
}
```

---

## 7. 依赖与约束

### 7.1 外部依赖

- PostgreSQL 数据库（ManifestStore 持久化）
- Lance SDK（版本调研）
- Lance REST Server（写入入口）

### 7.2 设计约束

- 不修改 Lance SDK 核心逻辑
- 版本号保持 Lance 递增语义
- manifest 文件格式符合 Lance 规范
- 与 Lance `_versions` 目录兼容

---

## 8. 风险与缓解

| 风险 | 缓解措施 |
|------|----------|
| Lance SDK 不支持指定版本 | connector 层重命名 manifest |
| 预占版本未确认生效 | 定期清理 PENDING 状态版本 |
| 并发预占失败率高 | 自动重试机制 |
| 跨系统一致性 | 两阶段提交 + 补偿机制 |

---

## 9. 下一步行动

1. **调研 Lance SDK 版本控制接口**
   - 确认是否支持外部版本号
   - 确认 manifest 命名规则

2. **实现 Phase 3-5**
   - Lance REST Server 写入拦截
   - 版本预占/确认流程
   - Lance SDK 适配

3. **端到端验证**
   - Spark INSERT → ManifestStore 版本验证
   - 并发写入冲突验证

---

## 10. 参考资料

- Lance Catalog-Aware Commits 调研报告
- Gravitino Lance ManifestStore PoC 需求文档
- Lance SDK API 文档
- Lance REST Server 架构文档