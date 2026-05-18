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
# Spark → Lance → Version Registry E2E 测试分析

## 1. 测试目标

实现完整的端到端测试流程：

```
Spark INSERT → Lance SDK write → 版本生成 → Gravitino 注册 → 数据可读
```

## 2. 当前基础设施分析

### 2.1 已有组件

| 组件 | 状态 | 文件 |
|------|------|------|
| Spark Session | ✅ | LanceSparkRESTServiceIT.java |
| Lance REST Server | ✅ | BaseIT auxiliary service |
| PostgreSQL Container | ✅ | ContainerSuite |
| lance-spark-bundle | ✅ | Gradle 自动下载 0.2.0 |
| LanceTableVersion REST API | ✅ | LanceTableVersionOperations.java |
| LanceTableVersionClient | ✅ | lance-common |
| LanceVersionRegistrationAdapter | ✅ | lance-common |

### 2.2 测试类继承结构

```java
// 已有测试类
LanceSparkRESTServiceIT extends BaseIT
    - Spark INSERT/SELECT 基础测试
    - lance-spark-bundle classloader 配置

LanceTableVersionIT extends BaseIT
    - REST API 端点测试
    - PostgreSQL 直接验证

LanceVersionRegistrationE2EIT extends BaseIT
    - 模拟 Lance SDK 版本生成
    - REST API + PostgreSQL 验证
```

## 3. 核心挑战：版本号获取

### 3.1 Lance SDK 版本机制

根据调研（manifeststore-lance-connector-integration-design.md）：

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

### 3.2 lance-spark-bundle 封装问题

**问题：lance-spark-bundle 可能不暴露版本号给 Spark DataFrame API**

```scala
// Spark INSERT 执行
spark.sql("INSERT INTO lance_db.table VALUES (1, 'test')")

// DataFrame API 不返回版本信息
val df = spark.table("lance_db.table")  // 没有 .version() 方法
```

### 3.3 可行的版本获取方案

| 方案 | 方法 | 可行性 |
|------|------|--------|
| A. Lance SDK Java API | `dataset.version()` | ⚠️ 需要 Lance SDK 直接调用 |
| B. 文件系统扫描 | 检查 `_versions/` 目录 | ✅ 可行，但需要知道写入完成时机 |
| C. Lance REST API | Lance 内部 API | ⚠️ 需要调研 |
| D. 修改 lance-spark-bundle | 添加版本暴露接口 | ⏳ 需要 Lance 项目修改 |

## 4. E2E 测试方案

### 方案一：基于文件系统版本检测（推荐）

**原理：Lance SDK 写入后，manifest 文件会出现在 `_versions/` 目录**

```java
@Test
void testSparkInsertWithVersionRegistry() throws Exception {
    // Step 1: Create Lance table via Spark
    sql("CREATE DATABASE lance_db");
    sql("CREATE TABLE lance_db.my_table (id INT, name STRING) USING lance");
    
    // Step 2: Get table location
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of("lance_db", "my_table"));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);
    
    // Step 3: Record initial versions
    Set<Long> initialVersions = scanVersions(tableLocation);
    
    // Step 4: Execute Spark INSERT (Lance SDK write)
    sql("INSERT INTO lance_db.my_table VALUES (1, 'Alice'), (2, 'Bob')");
    
    // Step 5: Detect new versions
    Set<Long> newVersions = scanVersions(tableLocation);
    Set<Long> addedVersions = newVersions.stream()
        .filter(v -> !initialVersions.contains(v))
        .collect(Collectors.toSet());
    
    // Step 6: Register new versions
    String tableId = CATALOG_NAME + ".lance_db.my_table";
    for (Long version : addedVersions) {
        versionAdapter.registerVersion(tableId, tableLocation, version, "append", jobId, null);
    }
    
    // Step 7: Verify registration in PostgreSQL
    CreateTableVersionResponse latest = client.getLatestVersion(tableId);
    assertNotNull(latest);
    
    // Step 8: Verify data readable
    List<Row> rows = sql("SELECT id, name FROM lance_db.my_table ORDER BY id");
    assertEquals(2, rows.size());
}
```

### 方案二：使用 Lance SDK 直接调用

**原理：绕过 Spark，直接使用 Lance Java SDK 测试版本注册流程**

```java
@Test
void testLanceSDKWriteWithVersionRegistry() throws Exception {
    // Step 1: Create Lance table via Lance SDK
    String tableLocation = tempDir.resolve("lance_table").toString();
    Dataset dataset = Dataset.create(tableLocation, schema);
    
    // Step 2: Write data
    dataset = Dataset.write()
        .uri(tableLocation)
        .mode(WriteMode.APPEND)
        .data(data)
        .execute();
    
    // Step 3: Get version from Lance SDK
    long version = dataset.version();  // ← Lance SDK 提供
    
    // Step 4: Register version
    versionAdapter.registerVersion(tableId, tableLocation, version, "append", jobId, null);
    
    // Step 5: Verify
    assertTrue(client.versionExists(tableId, version));
}
```

### 方案三：完整集成测试（依赖 lance-spark-bundle 修改）

**需要 Lance 项目修改 lance-spark-bundle 添加版本暴露**

```scala
// lance-spark-bundle 修改后
val writer = df.write.format("lance").mode("append")
val result = writer.saveWithVersion("lance_db.my_table")
val version = result.version  // 新增 API

// 或 DataFrame 扩展
val version = spark.lance.getLastVersion("lance_db.my_table")
```

## 5. 推荐实现路径

### Phase 1: 基于文件系统的 E2E 测试（立即可实现）

**优点：**
- 不依赖 Lance SDK API
- 不需要修改 lance-spark-bundle
- 可以完整验证流程

**实现步骤：**

```
1. 创建 LanceSparkVersionRegistryE2EIT 继承 BaseIT
2. 配置 PostgreSQL + Lance REST Server + Spark
3. 实现 scanVersions() 方法扫描 _versions 目录
4. 执行 Spark INSERT
5. 检测新版本并注册
6. 验证 PostgreSQL + REST API + 数据读取
```

### Phase 2: 添加 Lance SDK 直接测试（可选）

**需要：**
- 添加 Lance Java SDK 依赖
- 直接调用 Dataset.write().execute()
- 使用 dataset.version() 获取版本

### Phase 3: lance-spark-bundle 集成（外部项目）

**需要：**
- Lance 项目修改 lance-spark-bundle
- 添加版本暴露 API
- 集成 LanceVersionRegistrationAdapter

## 6. Phase 1 详细实现计划

### 6.1 测试类结构

```java
package org.apache.gravitino.lance.integration.test;

/**
 * Complete E2E test: Spark → Lance write → Version Registry → Data read
 * 
 * Flow:
 * 1. Spark INSERT → Lance SDK writes data
 * 2. Lance SDK creates _versions/{version}.manifest
 * 3. Detect new versions by scanning _versions directory
 * 4. Register versions via LanceTableVersionClient
 * 5. Verify in PostgreSQL
 * 6. Verify data readable via Spark
 */
public class LanceSparkVersionRegistryE2EIT extends BaseIT {
    
    // PostgreSQL container
    // Lance REST Server (auxiliary)
    // Spark Session with lance-spark-bundle
    
    @Test
    void testSparkInsertWithVersionRegistration() { ... }
    
    @Test
    void testMultipleInsertsWithVersionHistory() { ... }
    
    @Test
    void testConcurrentWriteVersionConflict() { ... }
    
    // Helper: scan _versions directory
    private Set<Long> scanVersions(String tableLocation) { ... }
}
```

### 6.2 关键方法实现

```java
/**
 * Scan _versions directory for manifest files.
 * Manifest naming: _versions/{version}.manifest
 */
private Set<Long> scanVersions(String tableLocation) throws IOException {
    Path versionsPath = Path.of(tableLocation, ".lance", "_versions");
    if (!Files.exists(versionsPath)) {
        return Collections.emptySet();
    }
    
    try (Stream<Path> files = Files.list(versionsPath)) {
        return files
            .filter(p -> p.getFileName().toString().endsWith(".manifest"))
            .map(p -> {
                String name = p.getFileName().toString();
                return Long.parseLong(name.replace(".manifest", ""));
            })
            .collect(Collectors.toSet());
    }
}
```

### 6.3 测试用例清单

| 测试方法 | 内容 | 验证点 |
|----------|------|--------|
| `testSparkInsertWithVersionRegistration` | 单次 INSERT | 版本检测、注册、数据读取 |
| `testMultipleInsertsWithVersionHistory` | 多次 INSERT | 版本递增、历史查询 |
| `testOverwriteCreatesNewVersion` | OVERWRITE | 新版本创建、旧数据不可见 |
| `testIdempotentRegistration` | 重试注册 | 幂等处理 |
| `testVersionConflictHandling` | 模拟冲突 | 409 返回、当前版本信息 |
| `testRecoveryFromOrphanManifests` | 恢复测试 | orphan 清理 |

## 7. 执行命令

```bash
# 设置环境变量
export GRAVITINO_LANCE_SPARK_BUNDLE_JAR=/path/to/lance-spark-bundle-3.5_2.12-0.2.0.jar

# 运行测试
cd gravitino
./gradlew :lance:lance-rest-server:test \
    --tests "LanceSparkVersionRegistryE2EIT"
```

## 8. 预期结果

### 8.1 测试成功标准

| 验证项 | 验证方法 |
|--------|----------|
| Lance SDK 写入成功 | `_versions/` 目录存在 manifest 文件 |
| 版本检测成功 | scanVersions() 返回新版本号 |
| 版本注册成功 | REST API GET /latest 返回版本 |
| PostgreSQL 记录正确 | SELECT COUNT(*) = 1 |
| 数据可读 | Spark SELECT 返回正确数据 |
| 幂等性正常 | 相同 idempotencyKey 返回相同结果 |

### 8.2 数据库验证 SQL

```sql
-- 验证版本记录
SELECT version, manifest_path, status, commit_time 
FROM lance_table_version 
WHERE table_id = 'catalog.schema.table' 
ORDER BY version DESC;

-- 验证唯一约束
SELECT COUNT(*) FROM lance_table_version 
WHERE table_id = 'X' AND version = 1;
-- 期望: 1 (唯一约束生效)

-- 验证幂等性
SELECT idempotency_key FROM lance_table_version 
WHERE table_id = 'X' AND version = 1;
-- 期望: 与请求相同的 key
```

## 9. 局限性与后续改进

### 9.1 当前局限

1. **版本检测时机** - 需要等待 Lance SDK 写入完成
2. **文件系统依赖** - 需要本地文件系统访问
3. **云存储限制** - S3/GCS 可能无法直接扫描 `_versions/`

### 9.2 后续改进方向

1. **Lance REST API** - Lance 内部版本查询 API
2. **lance-spark-bundle 集成** - 添加版本暴露接口
3. **事件驱动** - Lance SDK 写入完成回调

## 10. 结论

**推荐采用方案一（基于文件系统版本检测）**：

- 可以立即实现
- 完整验证 E2E 流程
- 不依赖外部项目修改
- 测试覆盖：Spark → Lance → Registry → PostgreSQL → 数据读取

**下一步行动：**

| 步骤 | 内容 | 优先级 |
|------|------|--------|
| 1 | 创建 LanceSparkVersionRegistryE2EIT 测试类 | 高 |
| 2 | 实现 scanVersions() 版本检测方法 | 高 |
| 3 | 编写基础 INSERT + 注册测试 | 高 |
| 4 | 添加多次写入、冲突、恢复测试 | 中 |
| 5 | 验证测试可执行 | 高 |