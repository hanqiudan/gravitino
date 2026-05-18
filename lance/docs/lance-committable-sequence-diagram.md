# Lance CommitTable Implementation Sequence Diagram

## 概述

本文档描述 Lance CommitTable 在 Gravitino 上的完整实现时序图，展示各组件之间的交互流程。

### 系统架构层次

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                              应用层                                          │
│                    Spark / Flink / Ray Writer                               │
└─────────────────────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────────────────────┐
│                           Lance REST Server                                 │
│                    (独立的版本注册服务，端口 9101)                            │
│                                                                              │
│  ┌─────────────────────┐  ┌─────────────────────┐  ┌─────────────────────┐ │
│  │ NamespaceOperations │  │  TableOperations    │  │ VersionOperations   │ │
│  │   (管理 Namespace)   │  │   (管理 Table)      │  │  (版本注册核心)     │ │
│  └─────────────────────┘  └─────────────────────┘  └─────────────────────┘ │
└─────────────────────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────────────────────┐
│                             Gravitino Core                                  │
│                    (元数据管理、Catalog API、权限控制)                        │
│                                                                              │
│  ┌─────────────────────┐  ┌─────────────────────┐  ┌─────────────────────┐ │
│  │  CatalogManager     │  │   TableCatalog      │  │  NamespaceCatalog   │ │
│  │  (Catalog 管理)     │  │  (Table CRUD)       │  │  (Namespace CRUD)   │ │
│  └─────────────────────┘  └─────────────────────┘  └─────────────────────┘ │
│                                                                              │
│  ┌─────────────────────┐  ┌─────────────────────┐                          │
│  │  catalog-lakehouse- │  │   Permission        │                          │
│  │    generic          │  │    Manager          │                          │
│  │  (Lance Connector)  │  │  (权限控制)         │                          │
│  └─────────────────────┘  └─────────────────────┘                          │
└─────────────────────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────────────────────┐
│                            数据层                                            │
│                                                                              │
│  ┌─────────────────────┐  ┌─────────────────────┐  ┌─────────────────────┐ │
│  │   PostgreSQL/H2     │  │    Lance SDK        │  │   Object Storage    │ │
│  │  (版本注册表)       │  │  (数据读写引擎)     │  │  (S3/Local 文件)    │ │
│  └─────────────────────┘  └─────────────────────┘  └─────────────────────┘ │
└─────────────────────────────────────────────────────────────────────────────┘
```

### Gravitino 的角色定位

Gravitino 在 Lance CommitTable 实现中承担以下职责：

| 职责 | 说明 | 实现位置 |
|------|------|----------|
| **元数据管理** | 管理Catalog、Schema、Table元数据 | Gravitino Core |
| **Catalog API** | 提供 TableCatalog、NamespaceCatalog 接口 | catalog-lakehouse-generic |
| **权限控制** | 控制谁能创建/修改/删除表 | Gravitino Server |
| **命名空间管理** | Lance Namespace 通过 Gravitino Catalog 创建 | Lance REST Server → Gravitino |
| **表创建** | Lance Table 通过 Gravitino TableCatalog 创建 | Lance REST Server → Gravitino |
| **版本注册** | 独立的版本注册服务（Lance REST Server） | lance-rest-server |

---

## 时序图 1: 创建 Namespace（初始化流程）

### 流程说明

这个时序图展示了 Lance Namespace 的创建流程。Namespace 是 Lance 表的命名空间容器，
对应 Gravitino 中的 Metalake + Catalog + Schema 层级结构。

**关键点**：
- Lance REST Server 通过 `GravitinoLanceNamespaceWrapper` 调用 Gravitino Catalog API
- Namespace 创建后，Lance 表才能在该命名空间下创建
- Gravitino 负责元数据持久化和权限校验

```mermaid
sequenceDiagram
    autonumber
    participant Client as Lance Client
    participant REST as Lance REST Server<br/>(NamespaceOperations)
    participant Wrapper as GravitinoLance<br/>NamespaceWrapper
    participant Gravitino as Gravitino Core<br/>(Catalog API)
    participant DB as Gravitino<br/>Metastore

    Note over Client,REST: 1. 客户端请求创建 Namespace
    Client->>REST: POST /v1/namespace/create<br/>{name: "ai_lake", properties: {...}}
    
    Note over REST,Wrapper: 2. REST 层委托给 Wrapper
    REST->>Wrapper: createNamespace(name, properties)
    
    Note over Wrapper,Gravitino: 3. Wrapper 调用 Gravitino Catalog API
    Wrapper->>Gravitino: Catalog.asNamespaceCatalog()<br/>.createNamespace(name, properties)
    
    Note over Gravitino,DB: 4. Gravitino 持久化元数据
    Gravitino->>Gravitino: 校验权限
    Gravitino->>Gravitino: 校验 Namespace 不存在
    Gravitino->>DB: INSERT namespace_metadata<br/>(name, properties, audit)
    DB-->>Gravitino: SUCCESS
    
    Note over Gravitino,Wrapper: 5. 返回创建结果
    Gravitino-->>Wrapper: Namespace(name, properties)
    Wrapper-->>Wrapper: 转换为 Lance Namespace 格式
    Wrapper-->>REST: LanceNamespace(name, properties)
    
    Note over REST,Client: 6. 返回响应
    REST-->>Client: HTTP 200<br/>{name: "ai_lake", status: "CREATED"}

    Note over Client: Namespace 创建完成<br/>可以在该 Namespace 下创建表
```

---

## 时序图 2: 创建 Table（表初始化流程）

### 流程说明

这个时序图展示了 Lance Table 的创建流程。表创建涉及两个阶段：
1. 通过 Gravitino TableCatalog 创建元数据
2. 通过 Lance SDK 在存储层创建物理表

**关键点**：
- Gravitino 负责表元数据管理（schema、properties、location）
- Lance SDK 负责物理数据写入（.lance 目录结构）
- 版本号在创建时生成（通常为 version=1）
- 表创建后可以通过版本注册服务管理版本

```mermaid
sequenceDiagram
    autonumber
    participant Client as Lance Client
    participant REST as Lance REST Server<br/>(TableOperations)
    participant Ops as GravitinoLance<br/>TableOperations
    participant Gravitino as Gravitino Core<br/>(TableCatalog)
    participant Connector as catalog-lakehouse-<br/>generic
    participant SDK as Lance SDK
    participant Storage as Object Storage<br/>(S3/Local)
    participant MetaDB as Gravitino<br/>Metastore

    Note over Client,REST: 1. 客户端请求创建表
    Client->>REST: POST /v1/table/{namespace}/{table}/create<br/>{columns: [...], properties: {...}}
    
    Note over REST,Ops: 2. REST 层委托给 Operations
    REST->>Ops: createTable(namespace, tableName, columns, properties)
    
    Note over Ops,Gravitino: 3. 调用 Gravitino TableCatalog
    Ops->>Gravitino: Catalog.asTableCatalog()<br/>.createTable(ident, schema, properties)
    
    Note over Gravitino,Connector: 4. 路由到 Lance Connector
    Gravitino->>Connector: LanceTableOperations<br/>.createTable(ident, schema, properties)
    
    Note over Connector,MetaDB: 5. Gravitino 持久化元数据
    Connector->>MetaDB: INSERT table_metadata<br/>(ident, schema, location, properties)
    MetaDB-->>Connector: SUCCESS
    
    Note over Connector,SDK: 6. Lance SDK 创建物理表
    Connector->>SDK: Dataset.write()<br/>.uri(location)<br/>.schema(arrowSchema)<br/>.mode(CREATE)<br/>.execute()
    
    SDK->>Storage: 创建 .lance 目录结构
    SDK->>Storage: 写入初始 data files
    SDK->>Storage: 写入 _versions/1.manifest
    Storage-->>SDK: SUCCESS
    
    SDK-->>Connector: Dataset(version=1)
    
    Note over Connector,Ops: 7. 返回表信息
    Connector-->>Ops: LanceTable(ident, location, version=1)
    Ops-->>REST: LanceTable(name, location, latestVersion=1)
    
    Note over REST,Client: 8. 返回响应
    REST-->>Client: HTTP 200<br/>{name: "my_table", location: "...", version: 1}

    Note over Client: 表创建完成<br/>物理数据已写入<br/>版本1已存在（但未注册到版本服务）
```

---

## 时序图 3: 版本注册核心流程（Writer Flow）

### 流程说明

这是 CommitTable 的核心流程。当 Writer 完成 Lance SDK 写入后，
需要向 Gravitino 的版本注册服务登记版本，版本才会对外可见。

**注册模式的关键设计**：
1. **版本号由 Lance SDK 自然生成** - Gravitino 不分配版本号
2. **Gravitino 作为 Registry** - 只负责登记和可见性控制
3. **CAS 并发控制** - 通过数据库唯一约束保证原子性
4. **幂等设计** - 支持 idempotencyKey 安全重试

**Gravitino 的职责**：
- 校验 tableId 存在（通过 Catalog API）
- 原子登记 version → manifestPath 映射
- 提供版本查询接口给 Reader

```mermaid
sequenceDiagram
    autonumber
    participant App as Application/Job<br/>(Spark/Flink)
    participant SDK as Lance SDK
    participant Storage as Object Storage<br/>(S3/Local)
    participant Client as LanceTableVersion<br/>Client
    participant REST as Lance REST Server<br/>(VersionOperations)
    participant Service as LanceTableVersion<br/>Service
    participant Gravitino as Gravitino Core<br/>(Catalog API)
    participant Mapper as LanceTableVersion<br/>Mapper
    participant DB as PostgreSQL/H2<br/>(版本注册表)

    Note over App,SDK: Phase 1: Lance SDK 数据写入
    App->>SDK: write(data, tableConfig)
    SDK->>SDK: 读取当前最新版本 (v10)
    SDK->>SDK: 计算新版本号 = 10 + 1 = 11
    SDK->>Storage: 写入 data files
    SDK->>Storage: 写入 manifest<br/>_versions/11.manifest
    Storage-->>SDK: manifestPath = "s3://.../11.manifest"
    SDK-->>App: WriteResult(version=11, manifestPath)

    Note over App,Client: Phase 2: 向 Gravitino 注册版本
    App->>Client: createTableVersion(tableId, request)
    Note right of Client: request = {<br/>  version: 11,<br/>  manifestPath,<br/>  idempotencyKey: "job-123-attempt-1"<br/>}

    Client->>REST: POST /lance/v1/table/{id}/version/create<br/>JSON request body
    REST->>Service: createTableVersion(tableId, request)

    Note over Service,Gravitino: Phase 3: 校验表存在
    Service->>Gravitino: Catalog.asTableCatalog()<br/>.loadTable(tableId)
    Gravitino-->>Service: Table(ident, location)
    Note right of Service: 表存在校验通过

    Note over Service,DB: Phase 4: CAS 版本登记
    Service->>Mapper: findByIdempotencyKey(idempotencyKey)
    Mapper->>DB: SELECT * WHERE idempotency_key = ?
    DB-->>Mapper: result (null)
    Mapper-->>Service: null (新请求)

    Service->>Mapper: findByTableIdAndVersion(tableId, version)
    Mapper->>DB: SELECT * WHERE table_id=? AND version=?
    DB-->>Mapper: result (null)
    Mapper-->>Service: null (无冲突)

    Service->>Mapper: insert(versionPO)
    Mapper->>DB: INSERT INTO lance_table_version<br/>(table_id, version, manifest_path,<br/>idempotency_key, commit_time, ...)

    Note right of DB: UNIQUE(table_id, version)<br/>约束保证原子性<br/>并发插入只有一个成功

    DB-->>Mapper: SUCCESS (id=100)
    Mapper-->>Service: versionPO(id=100)
    Service->>Service: 构建 response
    Service-->>REST: CreateTableVersionResponse<br/>(version=11, idempotent=false)
    REST-->>Client: HTTP 200<br/>JSON response
    Client-->>App: Response(version=11, idempotent=false)

    Note over App: 版本 11 注册成功<br/>现在对所有 Reader 可见

    Note over App,Gravitino: Phase 5: Reader 访问
    App->>App: 其他应用通过 Gravitino<br/>getLatestVersion(tableId) = 11<br/>读取 version=11 的数据
```

---

## 时序图 4: Reader 获取最新版本（读取流程）

### 流程说明

这个时序图展示了 Reader 如何通过 Gravitino 版本注册服务获取最新版本，
然后使用 Lance SDK 读取数据。

**关键点**：
- Reader 不直接读取 _versions 目录
- 通过版本注册服务获取已注册的最新版本
- 只有已注册的版本才对 Reader 可见
- 支持权限控制和版本治理

```mermaid
sequenceDiagram
    autonumber
    participant Reader as Reader Application
    participant Client as LanceTableVersion<br/>Client
    participant REST as Lance REST Server<br/>(VersionOperations)
    participant Service as LanceTableVersion<br/>Service
    participant Mapper as LanceTableVersion<br/>Mapper
    participant DB as PostgreSQL/H2<br/>(版本注册表)
    participant SDK as Lance SDK
    participant Storage as Object Storage<br/>(S3/Local)

    Note over Reader,Client: Phase 1: 获取最新版本
    Reader->>Client: getLatestVersion(tableId)
    Client->>REST: GET /lance/v1/table/{id}/version/latest
    REST->>Service: getLatestVersion(tableId)

    Service->>Mapper: findLatestByTableId(tableId)
    Mapper->>DB: SELECT * FROM lance_table_version<br/>WHERE table_id = ?<br/>AND status = 'CREATED'<br/>ORDER BY version DESC LIMIT 1
    
    Note right of DB: 只返回已注册的版本<br/>未注册的版本不可见

    DB-->>Mapper: versionPO(version=11, manifestPath)
    Mapper-->>Service: latestVersion

    Service-->>REST: CreateTableVersionResponse<br/>(version=11, manifestPath)
    REST-->>Client: HTTP 200<br/>JSON response
    Client-->>Reader: Response(version=11, manifestPath)

    Note over Reader,SDK: Phase 2: 使用 Lance SDK 读取数据
    Reader->>SDK: Dataset.open(manifestPath)<br/>或 Dataset.open(location, version=11)
    
    SDK->>Storage: 读取 _versions/11.manifest
    Storage-->>SDK: manifest content
    
    SDK->>SDK: 解析 manifest<br/>获取 data files 列表
    SDK->>Storage: 读取 data files
    Storage-->>SDK: data
    
    SDK-->>Reader: Dataset(rows, columns)

    Note over Reader: Reader 使用 version=11 的数据<br/>该版本已通过 Gravitino 注册<br/>保证是有效的、经过治理的版本
```

---

## 时序图 5: 并发冲突处理（CAS Retry Flow）

### 流程说明

这个时序图展示了两个 Writer 同时写入相同版本时的冲突处理流程。
由于 Lance SDK 可能生成相同的版本号，需要通过 Gravitino 版本注册的 CAS 机制检测冲突。

**CAS 机制原理**：
- 数据库 UNIQUE 约束 `(table_id, version)` 保证同一表同一版本只能注册一次
- 第一个注册成功，后续注册收到 409 Conflict
- Writer 根据 Conflict 响应决定是否 rebase

**Gravitino 的作用**：
- 检测版本冲突（通过数据库约束）
- 提供当前最新版本信息（帮助 Writer rebase）
- 不参与 rebase 决策（由 Lance Runtime/Writer 决定）

```mermaid
sequenceDiagram
    autonumber
    participant W1 as Writer-1<br/>(Spark Job A)
    participant W2 as Writer-2<br/>(Spark Job B)
    participant SDK1 as Lance SDK (W1)
    participant SDK2 as Lance SDK (W2)
    participant Client1 as Version Client (W1)
    participant Client2 as Version Client (W2)
    participant REST as Lance REST Server<br/>(VersionOperations)
    participant Service as LanceTableVersion<br/>Service
    participant DB as PostgreSQL<br/>(版本注册表)
    participant Storage as Object Storage

    Note over W1,W2: 两个 Writer 同时基于 version=10 写入

    par Writer-1 写入流程
        W1->>SDK1: write(data)
        SDK1->>Storage: 写入 _versions/11.manifest
        SDK1-->>W1: version=11
    and Writer-2 写入流程
        W2->>SDK2: write(data)
        SDK2->>Storage: 写入 _versions/11.manifest<br/>(相同版本号!)
        SDK2-->>W2: version=11
    end

    Note over W1,W2: 两个 Writer 都生成了 version=11<br/>都尝试注册

    Note over W1,REST: Writer-1 先注册
    W1->>Client1: createTableVersion(tableId, {version: 11})
    Client1->>REST: POST /version/create {version: 11}
    REST->>Service: createTableVersion(tableId, {version: 11})
    Service->>DB: INSERT (table_id, version=11)
    
    Note right of DB: UNIQUE 约束检查<br/>version=11 不存在<br/>插入成功

    DB-->>Service: SUCCESS
    Service-->>REST: 200 OK
    REST-->>Client1: 200 OK {version: 11, idempotent: false}
    Client1-->>W1: Version 11 注册成功

    Note over W2,REST: Writer-2 后注册（冲突）
    W2->>Client2: createTableVersion(tableId, {version: 11})
    Client2->>REST: POST /version/create {version: 11}
    REST->>Service: createTableVersion(tableId, {version: 11})
    Service->>DB: INSERT (table_id, version=11)

    Note right of DB: UNIQUE 约束检查<br/>version=11 已存在!<br/>插入失败

    DB-->>Service: ERROR: duplicate key<br/>violates unique constraint
    Service->>Service: 构建 Conflict 响应
    Service-->>REST: TableVersionAlreadyExists<br/>(retryable=true, currentLatest=11)
    REST-->>Client2: HTTP 409 Conflict<br/>{error: "TableVersionAlreadyExists",<br/> retryable: true, currentLatest: 11}
    Client2-->>W2: VersionConflictException

    Note over W2: Writer-2 处理冲突

    alt Writer-2 可以 Rebase
        Note over W2,Storage: Writer-2 选择 Rebase
        W2->>W2: Lance Runtime 判断可 rebase
        W2->>SDK2: write(data) [rebase]
        SDK2->>SDK2: 读取最新 version=11
        SDK2->>SDK2: 计算新版本 = 11 + 1 = 12
        SDK2->>Storage: 写入 _versions/12.manifest
        SDK2-->>W2: version=12
        
        W2->>Client2: createTableVersion(tableId, {version: 12})
        Note right of Client2: 新的 idempotencyKey<br/>"job-B-attempt-2"
        Client2->>REST: POST /version/create {version: 12}
        REST->>Service: createTableVersion
        Service->>DB: INSERT (table_id, version=12)
        
        Note right of DB: version=12 不存在<br/>插入成功

        DB-->>Service: SUCCESS
        Service-->>REST: 200 OK
        REST-->>Client2: 200 OK {version: 12}
        Client2-->>W2: Version 12 注册成功

        Note over W2: Rebase 成功<br/>Writer-2 数据作为 version=12 生效
    else Writer-2 不能 Rebase
        Note over W2: Writer-2 无法 Rebase
        W2->>W2: Lance Runtime 判断不可 rebase<br/>(如：operation 不兼容)
        W2-->>W2: Transaction 失败<br/>向用户报告错误
        Note over Storage: _versions/11.manifest<br/>成为 orphan manifest<br/>需要后台清理
    end

    Note over W1,W2: 最终结果:<br/>Writer-1: version=11 注册成功<br/>Writer-2: version=12 注册成功 (rebase)<br/>版本历史完整，无数据丢失
```

---

## 时序图 6: 幂等请求处理（Retry Safety）

### 流程说明

这个时序图展示了网络故障场景下的幂等重试流程。当 Writer 注册版本时发生网络超时，
可以使用相同的 idempotencyKey 安全重试，不会产生重复版本。

**幂等设计原理**：
- 每个请求携带唯一的 `idempotencyKey`（如 "job-123-attempt-1"）
- 服务端存储 idempotencyKey 与执行结果的映射
- 重试时，服务端检测到相同 idempotencyKey，返回原结果

**Gravitino 的保障**：
- 数据库层面 `idempotency_key` unique 约束
- 服务层面幂等检测逻辑
- 防止重复注册，保证 exactly-once 语义

```mermaid
sequenceDiagram
    autonumber
    participant Job as Spark Job
    participant Client as LanceTableVersion<br/>Client
    participant REST as Lance REST Server<br/>(VersionOperations)
    participant Service as LanceTableVersion<br/>Service
    participant Mapper as LanceTableVersion<br/>Mapper
    participant DB as PostgreSQL<br/>(版本注册表)

    Note over Job: Job 执行写入<br/>idempotencyKey = "job-123-attempt-1"

    Note over Job,REST: 第一次请求
    Job->>Client: createTableVersion(tableId,<br/>{version: 10, idempotencyKey: "job-123-attempt-1"})
    Client->>REST: POST /version/create<br/>{version: 10, idempotencyKey: "job-123-attempt-1"}
    REST->>Service: createTableVersion(tableId, request)
    
    Service->>Mapper: findByIdempotencyKey("job-123-attempt-1")
    Mapper->>DB: SELECT WHERE idempotency_key = ?
    DB-->>Mapper: null (不存在)
    Mapper-->>Service: null
    
    Service->>Mapper: findByTableIdAndVersion(tableId, 10)
    Mapper->>DB: SELECT WHERE table_id=? AND version=?
    DB-->>Mapper: null
    Mapper-->>Service: null
    
    Service->>Mapper: insert(versionPO)
    Mapper->>DB: INSERT lance_table_version<br/>(version=10, idempotency_key="job-123-attempt-1")
    
    Note right of DB: idempotency_key unique 约束<br/>保证幂等性

    DB-->>Mapper: SUCCESS
    Mapper-->>Service: versionPO
    Service-->>REST: response (idempotent=false)

    Note over REST,Client: 网络超时！<br/>响应未到达 Client
    REST--x Client: Network Timeout<br/>(响应丢失)

    Note over Job: Client 未收到响应<br/>Job 决定重试

    Note over Job,REST: 第二次请求（重试）
    Job->>Job: 检测超时，准备重试<br/>使用相同 idempotencyKey
    Job->>Client: createTableVersion(tableId,<br/>{version: 10, idempotencyKey: "job-123-attempt-1"})
    Note right of Client: 相同的 idempotencyKey!<br/>这是安全重试的关键
    
    Client->>REST: POST /version/create<br/>{version: 10, idempotencyKey: "job-123-attempt-1"}
    REST->>Service: createTableVersion(tableId, request)
    
    Service->>Mapper: findByIdempotencyKey("job-123-attempt-1")
    Mapper->>DB: SELECT WHERE idempotency_key = ?
    
    Note right of DB: idempotencyKey 已存在!<br/>这是幂等请求

    DB-->>Mapper: versionPO(version=10)
    Mapper-->>Service: existingVersion
    
    Note right of Service: 幂等检测通过<br/>返回已有结果<br/>不重复插入

    Service-->>REST: response (idempotent=true)<br/>包含原版本信息
    REST-->>Client: HTTP 200<br/>{version: 10, idempotent: true}
    Client-->>Job: Version 10 已注册<br/>(幂等重试成功)

    Note over Job: 重试成功<br/>无重复版本产生<br/>Job 继续执行

    Note over Job,DB: 幂等保障总结:<br/>1. idempotencyKey unique 约束<br/>2. 服务端幂等检测逻辑<br/>3. 重试返回相同结果<br/>4. 保证 exactly-once 语义
```

---

## 时序图 7: ManifestStaging 提交流程（完整 CommitHandler）

### 流程说明

这个时序图展示了 `LanceManifestStoreCommitHandler` 的完整提交流程，
包含 manifest 暂存、版本注册、提交确认和审计日志记录。

**流程阶段**：
1. **Staging**: 将 manifest 写入临时暂存位置
2. **Register**: 向 Gravitino 版本服务注册
3. **Commit**: 将暂存文件移动到最终位置
4. **Audit**: 记录审计日志
5. **Cleanup**: 失败时清理暂存文件

**Gravitino 的职责**：
- 版本注册（核心功能）
- 提供版本存在校验
- 审计日志存储

```mermaid
sequenceDiagram
    autonumber
    participant Handler as LanceManifestStore<br/>CommitHandler
    participant Staging as ManifestStaging<br/>Adapter
    participant VersionSvc as LanceTableVersion<br/>Service
    participant AuditSvc as AuditLog<br/>Service
    participant Storage as Object Storage<br/>(S3/Local)
    participant DB as PostgreSQL<br/>(版本表+审计表)

    Note over Handler: CommitHandler 入口<br/>处理 ManifestStore 提交请求

    rect rgb(200, 220, 240)
        Note over Handler,Storage: Phase 1: Staging - 暂存 Manifest
        Handler->>Staging: stageManifest(tableId, manifestContent)
        Staging->>Storage: 写入暂存文件<br/>_staging/{uuid}.manifest.tmp
        Storage-->>Staging: stagingPath
        Staging-->>Handler: stagingPath
        
        Note right of Handler: manifest 暂存成功<br/>等待版本注册
    end

    rect rgb(220, 240, 200)
        Note over Handler,DB: Phase 2: Register - 版本注册
        Handler->>Handler: 生成 idempotencyKey<br/>"commit-{tableId}-{version}-{uuid}"
        
        Handler->>VersionSvc: createTableVersion(tableId,<br/>{version, manifestPath, idempotencyKey})
        
        VersionSvc->>DB: 幂等检测 + CAS 插入
        Note right of DB: UNIQUE(table_id, version)<br/>UNIQUE(idempotency_key)
        
        DB-->>VersionSvc: SUCCESS (version registered)
        VersionSvc-->>Handler: response (version registered)
        
        Note right of Handler: 版本注册成功<br/>可以继续 commit
    end

    rect rgb(240, 220, 200)
        Note over Handler,Storage: Phase 3: Commit - 提交暂存文件
        Handler->>Staging: commitStagedManifest(stagingPath, finalPath)
        Note right of Staging: finalPath = _versions/{version}.manifest
        
        Staging->>Storage: 移动/重命名文件<br/>_staging/tmp → _versions/N.manifest
        Storage-->>Staging: finalPath
        
        Staging-->>Handler: commit SUCCESS
        Note right of Handler: manifest 已提交到最终位置
    end

    rect rgb(200, 200, 240)
        Note over Handler,DB: Phase 4: Audit - 记录审计日志
        Handler->>AuditSvc: logCommit(tableId, version,<br/>operation="COMMIT", status="SUCCESS")
        
        AuditSvc->>DB: INSERT audit_log<br/>(table_id, version, operation,<br/>result, timestamp, details)
        DB-->>AuditSvc: logged
        
        AuditSvc-->>Handler: audit logged
        
        Note right of Handler: 审计日志已记录<br/>提交流程完成
    end

    Handler-->>Handler: Commit Complete<br/>版本 {version} 已生效

    rect rgb(240, 200, 200)
        Note over Handler,Storage: 失败处理分支
        Note over Handler: 如果任何阶段失败
        
        Handler->>Staging: abortStagedManifest(stagingPath)
        Staging->>Storage: 删除暂存文件
        Storage-->>Staging: deleted
        Staging-->>Handler: abort done
        
        Handler->>AuditSvc: logCommit(tableId, version,<br/>operation="COMMIT", status="FAILED")
        AuditSvc->>DB: INSERT audit_log (FAILED)
        DB-->>AuditSvc: logged
        
        Handler-->>Handler: Commit Failed<br/>已清理暂存文件
    end

    Note over Handler,DB: 完整流程保障:<br/>1. 暂存机制防止 orphan manifest<br/>2. 版本注册保证原子性<br/>3. 提交确认保证一致性<br/>4. 审计日志保证可追溯<br/>5. 失败清理保证资源回收
```

---

## 时序图 8: 批量提交多表版本（BatchCommitTables）

### 流程说明

这个时序图展示了批量提交多个表版本的流程。适用场景包括：
- 分区表多个 partition 同时提交
- 数据表 + 索引表一起提交
- 样本表 + label 表一起提交

**原子性保证**：
- 所有表的版本注册在一个数据库事务中
- 全部成功或全部失败
- 使用全局 idempotencyKey 保证幂等

```mermaid
sequenceDiagram
    autonumber
    participant Job as Batch Job<br/>(Multi-table Writer)
    participant Client as LanceTableVersion<br/>Client
    participant REST as Lance REST Server<br/>(BatchOperations)
    participant Service as LanceTableVersion<br/>Service
    participant BatchSvc as BatchTableVersion<br/>Adapter
    participant Mapper as LanceTableVersion<br/>Mapper
    participant DB as PostgreSQL<br/>(版本注册表)

    Note over Job: 批量写入完成<br/>需要原子注册多个表版本

    Job->>Job: Lance SDK 写入 table1 → version=11<br/>Lance SDK 写入 table2 → version=8

    Note over Job,Client: Phase 1: 构建批量请求
    Job->>Client: batchCommitTables(request)
    Note right of Client: request = {<br/>  operations: [<br/>    {tableId: "table1", version: 11},<br/>    {tableId: "table2", version: 8}<br/>  ],<br/>  idempotencyKey: "batch-job-456"<br/>}

    Client->>REST: POST /lance/v1/tables/batchCommit<br/>JSON request
    REST->>Service: batchCommitTables(request)

    Note over Service,BatchSvc: Phase 2: 批量处理
    Service->>BatchSvc: processBatchCommit(request)

    BatchSvc->>BatchSvc: 校验所有表存在
    BatchSvc->>BatchSvc: 校验所有 idempotencyKey

    Note over BatchSvc,DB: Phase 3: 原子事务
    BatchSvc->>DB: BEGIN TRANSACTION

    loop For each table
        BatchSvc->>Mapper: insert(table1_version_11)
        Mapper->>DB: INSERT lance_table_version<br/>(table_id="table1", version=11)
        
        Note right of DB: 事务内插入<br/>失败则整体回滚

        DB-->>Mapper: SUCCESS
        
        BatchSvc->>Mapper: insert(table2_version_8)
        Mapper->>DB: INSERT lance_table_version<br/>(table_id="table2", version=8)
        DB-->>Mapper: SUCCESS
    end

    BatchSvc->>DB: COMMIT TRANSACTION
    Note right of DB: 事务提交<br/>所有版本原子生效

    DB-->>BatchSvc: COMMIT SUCCESS

    Note over BatchSvc,DB: Phase 4: 幂等检测（重试场景）
    alt 新请求
        Note over BatchSvc: 全部插入成功
    else 幂等重试
        BatchSvc->>DB: SELECT WHERE idempotency_key = "batch-job-456"
        DB-->>BatchSvc: 找到已有记录
        BatchSvc->>BatchSvc: 返回已有结果<br/>不重复插入
    end

    BatchSvc-->>Service: BatchCommitResponse<br/>(results: [{table1, v11}, {table2, v8}])
    Service-->>REST: response
    REST-->>Client: HTTP 200<br/>JSON response
    Client-->>Job: 批量提交成功<br/>所有版本已原子生效

    Note over Job: 结果:<br/>table1 version=11 生效<br/>table2 version=8 生效<br/>原子性保证：要么全部成功，要么全部失败

    rect rgb(240, 200, 200)
        Note over BatchSvc,DB: 失败场景
        BatchSvc->>DB: BEGIN TRANSACTION
        BatchSvc->>Mapper: insert(table1)
        Mapper->>DB: INSERT table1 SUCCESS
        
        BatchSvc->>Mapper: insert(table2)
        Mapper->>DB: INSERT table2<br/>UNIQUE 冲突!
        DB-->>Mapper: ERROR duplicate key
        
        BatchSvc->>DB: ROLLBACK TRANSACTION
        Note right of DB: 事务回滚<br/>table1 的插入也被撤销
        
        BatchSvc-->>Service: BatchCommitFailed<br/>(部分冲突)
        Service-->>REST: HTTP 409 Conflict
        REST-->>Client: 409 {error: "BatchCommitFailed"}
        Client-->>Job: 批量提交失败<br/>需要重试或调整
    end

    Note over Job,DB: 批量提交保障:<br/>1. 数据库事务保证原子性<br/>2. 全局 idempotencyKey 保证幂等<br/>3. 失败时全部回滚<br/>4. 支持多表协同提交
```

---

## 总结

### Gravitino 在各流程中的角色

| 流程 | Gravitino 角色 | 关键职责 |
|------|---------------|----------|
| **创建 Namespace** | 元数据管理 | 创建 Schema、持久化元数据、权限校验 |
| **创建 Table** | 元数据管理 + Catalog | 创建 Table、路由到 Connector、持久化 schema |
| **版本注册** | 版本 Registry | 校验表存在、CAS 版本登记、幂等处理 |
| **版本查询** | 版本 Registry | 返回已注册版本、提供 manifestPath |
| **冲突处理** | 冲突检测 | 检测版本冲突、返回当前最新版本 |
| **幂等重试** | 幂等保证 | idempotencyKey 检测、返回原结果 |
| **ManifestStaging** | 注册 + Audit | 版本注册、审计日志记录 |
| **批量提交** | 原子事务 | 多表原子注册、事务控制 |

### 设计原则总结

1. **注册模式** - 版本号由 Lance SDK 生成，Gravitino 只负责登记
2. **CAS 并发控制** - 数据库 UNIQUE 约束保证原子性
3. **幂等设计** - idempotencyKey 保证安全重试
4. **职责分离** - Lance SDK 负责 transaction，Gravitino 负责 registry
5. **原子性保证** - 单表 CAS + 多表事务
6. **审计追踪** - 完整的操作日志记录