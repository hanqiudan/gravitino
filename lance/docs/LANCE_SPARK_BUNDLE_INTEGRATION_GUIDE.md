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
# Lance Spark Bundle Integration Guide

This guide shows how to integrate Lance Version Registry into lance-spark-bundle for atomic version registration after Spark writes.

## Overview

The Lance Version Registry follows the **Register Pattern**:

1. Spark executes INSERT/UPDATE/DELETE via Lance Spark connector
2. Lance SDK writes data and generates version number internally
3. Lance SDK creates manifest file `_versions/{version}.manifest`
4. lance-spark-bundle calls Gravitino to register the version
5. Gravitino atomically stores `(table_id, version, manifest_path)` via CAS
6. Version becomes visible to readers

## Integration Point

In lance-spark-bundle, the integration point is in the **LanceDataFrameWriter** or **LanceWriteHandler** after `Dataset.write().execute()` completes.

### Current lance-spark-bundle Flow

```scala
// In LanceDataFrameWriter.scala
def execute(): Dataset = {
  // Lance SDK write
  val dataset = Dataset.write()
    .uri(tableLocation)
    .mode(writeMode)
    .storageOptions(storageOptions)
    .execute()
  
  // Lance SDK generates version internally
  val version = dataset.version()
  
  // Return dataset to caller
  dataset
}
```

### After Integration

```scala
// In LanceDataFrameWriter.scala
def execute(): Dataset = {
  // Lance SDK write
  val dataset = Dataset.write()
    .uri(tableLocation)
    .mode(writeMode)
    .storageOptions(storageOptions)
    .execute()
  
  // Lance SDK generates version internally
  val version = dataset.version()
  
  // NEW: Register version with Gravitino (non-blocking)
  registerVersion(tableId, tableLocation, version, operationType)
  
  // Return dataset to caller
  dataset
}

private def registerVersion(
    tableId: String,
    tableLocation: String,
    version: Long,
    operationType: String): Unit = {
  if (versionRegistryEnabled) {
    try {
      val handler = new LanceSparkCommitHandler(gravitinoUri, enabled, "lance-spark-bundle")
      handler.registerVersion(tableId, tableLocation, version, operationType, sparkContext.getApplicationId())
    } catch {
      case e: Exception =>
        // Non-blocking: log warning, write succeeds
        log.warn(f"Version registration failed for table $tableId version $version: ${e.getMessage}")
    }
  }
}
```

## Implementation Details

### 1. Configuration

Add Spark configuration options:

```scala
// In SparkSession configuration
spark.conf.set("spark.sql.catalog.lance.versionRegistry.enabled", "true")
spark.conf.set("spark.sql.catalog.lance.versionRegistry.uri", "http://localhost:9101")
spark.conf.set("spark.sql.catalog.lance.versionRegistry.autoRegister", "true")
```

### 2. LanceSparkCommitHandler (Java Class)

Use the existing `MockLanceSparkCommitHandler` as reference:

```java
package org.lance.spark.commit;

import org.apache.gravitino.lance.common.client.LanceTableVersionClient;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;

public class LanceSparkCommitHandler {
  
  private final LanceTableVersionClient client;
  private final boolean enabled;
  private final String createdBy;
  
  public LanceSparkCommitHandler(String gravitinoUri, boolean enabled, String createdBy) {
    this.client = new LanceTableVersionClient(gravitinoUri);
    this.enabled = enabled && gravitinoUri != null && !gravitinoUri.isEmpty();
    this.createdBy = createdBy;
  }
  
  /**
   * Register version after Lance SDK write completes.
   * Non-blocking: returns null on failure, write succeeds regardless.
   */
  public CreateTableVersionResponse registerVersion(
      String tableId,
      String tableLocation,
      long version,
      String operationType,
      String jobId) {
    
    if (!enabled || version <= 0) {
      return null;
    }
    
    String idempotencyKey = jobId + "-v" + version;
    String manifestPath = tableLocation + "/_versions/" + version + ".manifest";
    
    CreateTableVersionRequest request = CreateTableVersionRequest.builder()
        .version(version)
        .manifestPath(manifestPath)
        .namingScheme("{version}.manifest")
        .metadata(createMetadata(operationType, jobId, version))
        .idempotencyKey(idempotencyKey)
        .createdBy(createdBy)
        .build();
    
    try {
      return client.createTableVersion(tableId, request);
    } catch (LanceTableVersionClient.VersionConflictException e) {
      // CAS conflict - log warning, Lance write succeeded
      log.warn("Version conflict: {}", e.getMessage());
      return null;
    } catch (Exception e) {
      // Other error - log warning, non-blocking
      log.warn("Registration failed: {}", e.getMessage());
      return null;
    }
  }
  
  private Map<String, String> createMetadata(String operationType, String jobId, long version) {
    return Map.of(
        "operation", operationType,
        "job_id", jobId,
        "engine", "spark",
        "lance_version", String.valueOf(version)
    );
  }
}
```

### 3. Scala Integration in LanceDataFrameWriter

```scala
package org.lance.spark

import org.apache.spark.sql.Dataset
import org.lance.spark.commit.LanceSparkCommitHandler

class LanceDataFrameWriter(df: Dataset[_]) {
  
  private var versionRegistryEnabled = false
  private var gravitinoUri: String = null
  private val commitHandler: Option[LanceSparkCommitHandler] = None
  
  def versionRegistry(enabled: Boolean): LanceDataFrameWriter = {
    this.versionRegistryEnabled = enabled
    this
  }
  
  def gravitinoUri(uri: String): LanceDataFrameWriter = {
    this.gravitinoUri = uri
    if (uri != null && uri.nonEmpty) {
      this.commitHandler = Some(new LanceSparkCommitHandler(uri, versionRegistryEnabled, "lance-spark-3.5"))
    }
    this
  }
  
  def execute(): Dataset = {
    // Lance SDK write
    val dataset = Dataset.write()
      .uri(tableLocation)
      .mode(writeMode)
      .storageOptions(storageOptions)
      .execute()
    
    val version = dataset.version()
    
    // Register version (non-blocking)
    if (versionRegistryEnabled && commitHandler.isDefined) {
      val tableId = catalogName + "." + schemaName + "." + tableName
      val operationType = writeMode match {
        case "append" => "append"
        case "overwrite" => "overwrite"
        case "errorifexists" => "create"
        case _ => "write"
      }
      
      commitHandler.foreach { handler =>
        handler.registerVersion(
          tableId,
          tableLocation,
          version,
          operationType,
          sparkContext.getApplicationId()
        )
      }
    }
    
    dataset
  }
}
```

### 4. Dependency Management

Add to `lance-spark-bundle` dependencies:

```xml
<!-- In pom.xml or build.sbt -->
<dependency>
  <groupId>org.apache.gravitino</groupId>
  <artifactId>lance-common</artifactId>
  <version>${gravitino.version}</version>
</dependency>
```

Or in Scala:

```scala
// In build.sbt
libraryDependencies += "org.apache.gravitino" % "lance-common" % gravitinoVersion
```

## Usage Examples

### Basic Spark INSERT

```scala
// Spark session with version registry enabled
val spark = SparkSession.builder()
  .appName("LanceVersionRegistryExample")
  .config("spark.sql.catalog.lance", "org.lance.spark.LanceNamespaceSparkCatalog")
  .config("spark.sql.catalog.lance.uri", "http://localhost:9101/lance")
  .config("spark.sql.catalog.lance.versionRegistry.enabled", "true")
  .config("spark.sql.catalog.lance.versionRegistry.uri", "http://localhost:9101")
  .getOrCreate()

// Create table
spark.sql("CREATE DATABASE lance_db")
spark.sql("""
  CREATE TABLE lance_db.my_table (id INT, name STRING)
  USING lance
""")

// INSERT with automatic version registration
spark.sql("""
  INSERT INTO lance_db.my_table VALUES (1, 'Alice'), (2, 'Bob')
""")

// Version is automatically registered with Gravitino
// Readers can now see the data at the registered version
```

### Manual Version Registration (Optional)

```scala
// If auto-registration is disabled
spark.conf.set("spark.sql.catalog.lance.versionRegistry.autoRegister", "false")

// Write data
val df = spark.createDataFrame(Seq((1, "Alice")))
df.write
  .format("lance")
  .mode("append")
  .versionRegistry(true)
  .gravitinoUri("http://localhost:9101")
  .saveAsTable("lance_db.my_table")

// Manual registration (if needed)
val handler = new LanceSparkCommitHandler("http://localhost:9101", true, "manual")
handler.registerVersion("catalog.lance_db.my_table", tableLocation, 1L, "append", "manual-job")
```

## Error Handling

### Non-Blocking Behavior

The version registration is **non-blocking**:

- Registration failure does not prevent Spark write from succeeding
- Data is still written to Lance table
- Version may not be immediately visible to readers
- Recovery handler can clean up orphan manifests

```scala
// Even if registration fails, write succeeds
try {
  spark.sql("INSERT INTO lance_db.my_table VALUES (1, 'Alice')")
} catch {
  case e: Exception =>
    // This is a Lance write error, not registration error
    println(f"Write failed: ${e.getMessage}")
}

// Write succeeded, version registration may have failed silently
```

### Conflict Handling

When CAS conflict occurs (two writers trying same version):

```scala
// Writer A and Writer B both attempt version 11
// Writer A wins, Writer B gets 409 Conflict

// In LanceDataFrameWriter:
catch {
  case e: VersionConflictException =>
    // Log warning, Lance write succeeded
    log.warn(f"Version conflict detected, Lance write succeeded but version may not be visible")
    
    // Lance SDK will generate new version on next write
    // No immediate rebase needed
}
```

## Testing

### Unit Tests

```java
@Test
void testRegisterVersionSuccess() {
  LanceSparkCommitHandler handler = 
      new LanceSparkCommitHandler("http://localhost:9101", true, "test");
  
  // After Lance SDK write (version 11)
  CreateTableVersionResponse response = handler.registerVersion(
      "catalog.schema.table",
      "s3://bucket/table",
      11L,
      "append",
      "spark-job-001");
  
  assertNotNull(response);
  assertEquals(11L, response.getVersion());
  assertFalse(response.isIdempotent());
}
```

### Integration Tests

Run `LanceVersionRegistrationE2EIT` for complete E2E validation.

## Checklist for Integration

| Item | Status | Notes |
|------|--------|-------|
| Add lance-common dependency | ⏳ | Required for client classes |
| Create LanceSparkCommitHandler | ⏳ | Use MockLanceSparkCommitHandler as reference |
| Integrate in LanceDataFrameWriter.execute() | ⏳ | Add version registration call |
| Add Spark configuration options | ⏳ | versionRegistry.enabled, versionRegistry.uri |
| Test with Spark INSERT | ⏳ | Verify version registration |
| Test concurrent writes | ⏳ | Verify CAS conflict handling |
| Test idempotent retries | ⏳ | Verify same idempotencyKey returns same result |

## References

- `MockLanceSparkCommitHandler.java` - Reference implementation
- `LanceVersionRegistrationAdapter.java` - Non-blocking adapter
- `LanceTableVersionClient.java` - HTTP client for REST API
- `LANCE_VERSION_REGISTRY_GUIDE.md` - Full REST API documentation
- `LanceVersionRegistrationE2EIT.java` - E2E integration tests