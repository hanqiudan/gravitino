/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.gravitino.lance.integration.test;

import static org.apache.gravitino.lance.common.config.LanceConfig.LANCE_CONFIG_PREFIX;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Maps;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.types.FloatingPointPrecision;
import org.apache.arrow.vector.types.pojo.ArrowType;
import org.apache.arrow.vector.types.pojo.Field;
import org.apache.arrow.vector.types.pojo.Schema;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.gravitino.Catalog;
import org.apache.gravitino.client.GravitinoMetalake;
import org.apache.gravitino.integration.test.container.PostgreSQLContainer;
import org.apache.gravitino.integration.test.util.BaseIT;
import org.apache.gravitino.integration.test.util.GravitinoITUtils;
import org.apache.gravitino.integration.test.util.TestDatabaseName;
import org.apache.gravitino.json.JsonUtils;
import org.apache.gravitino.lance.common.config.LanceConfig;
import org.apache.gravitino.lance.common.model.CommitTableRequest;
import org.apache.gravitino.lance.common.model.CommitTableResult;
import org.apache.gravitino.lance.common.utils.ArrowUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Integration tests for CommitTable REST API - Upper-level interface.
 *
 * <p>This test validates the complete commit flow: reserve → Lance write → confirm.
 *
 * <p>Environment setup: 1. PostgreSQL container for ManifestStore database 2. Lance REST Server as
 * Gravitino auxiliary service 3. Gravitino server with lakehouse-generic catalog
 */
public class LanceCommitTableIT extends BaseIT {

  private static final String CATALOG_NAME = GravitinoITUtils.genRandomName("commit_table_catalog");
  private static final String SCHEMA_NAME = GravitinoITUtils.genRandomName("commit_table_schema");
  private static final String DELIMITER = ".";

  private static final TestDatabaseName MANIFEST_STORE_DB =
      TestDatabaseName.PG_LANCE_MANIFEST_STORE_IT;

  private GravitinoMetalake metalake;
  private Catalog catalog;
  private final BufferAllocator allocator = new RootAllocator(Long.MAX_VALUE);
  private Path tempDir;
  private CommitTableApiClient commitTableClient;
  private PostgreSQLContainer pgContainer;
  private String pgJdbcUrl;
  private String pgSchemaName;

  @BeforeAll
  public void startIntegrationTest() throws Exception {
    // Start PostgreSQL container for ManifestStore
    containerSuite.startPostgreSQLContainer(MANIFEST_STORE_DB);
    pgContainer = containerSuite.getPostgreSQLContainer();

    // Create schema and initialize tables
    pgSchemaName = RandomStringUtils.secure().nextAlphabetic(10);
    initManifestStorePostgreSQL();

    // Configure ManifestStore JDBC URL in custom configs before starting Gravitino
    String manifestStoreJdbcUrl = pgJdbcUrl + "?currentSchema=" + pgSchemaName;
    registerCustomConfigs(
        ImmutableMap.of(
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_URL_KEY,
            manifestStoreJdbcUrl,
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_DRIVER_KEY,
            pgContainer.getDriverClassName(MANIFEST_STORE_DB),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_USER_KEY,
            pgContainer.getUsername(),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_PASSWORD_KEY,
            pgContainer.getPassword()));

    // Enable Lance auxiliary service
    super.ignoreLanceAuxRestService = false;
    super.startIntegrationTest();

    this.metalake = createMetalake(getLanceRESTServerMetalakeName());
    this.catalog = createCatalog(CATALOG_NAME);
    createSchema();

    this.tempDir = Files.createTempDirectory("test_commit_table_it_");
    this.commitTableClient = new CommitTableApiClient(getLanceRestServiceUrl());
  }

  @AfterAll
  public void clean() throws Exception {
    Exception failure = null;

    try {
      if (client != null) {
        client.dropMetalake(getLanceRESTServerMetalakeName(), true);
      }
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    try {
      if (tempDir != null) {
        FileUtils.deleteDirectory(tempDir.toFile());
      }
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    try {
      allocator.close();
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    try {
      super.stopIntegrationTest();
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    if (failure != null) {
      throw failure;
    }
  }

  @AfterEach
  public void clearMetalake() {
    Arrays.stream(metalake.listCatalogs()).forEach(c -> metalake.dropCatalog(c, true));
  }

  @Test
  void testCommitTable_CreateOperation() throws Exception {
    String tableName = "test_create_table";
    String tableId = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, tableName);
    String tableLocation = tempDir.resolve(tableName).toString();

    // Create Arrow schema
    Schema schema =
        new Schema(
            Arrays.asList(
                Field.nullable("id", new ArrowType.Int(32, true)),
                Field.nullable("name", new ArrowType.Utf8()),
                Field.nullable(
                    "value", new ArrowType.FloatingPoint(FloatingPointPrecision.DOUBLE))));
    byte[] arrowStreamBody = ArrowUtils.generateIpcStream(schema);

    // Commit with CREATE operation
    String requestId = "create-request-" + System.currentTimeMillis();
    Map<String, String> properties = ImmutableMap.of("key1", "value1");

    CommitTableResult result =
        commitTableClient.commitTable(
            tableId,
            tableLocation,
            "CREATE",
            requestId,
            null, // schemaJson
            properties,
            arrowStreamBody,
            "test-user");

    Assertions.assertNotNull(result);
    Assertions.assertEquals(tableId, result.getTableId());
    Assertions.assertNotNull(result.getManifestStoreVersion());
    Assertions.assertNotNull(result.getLanceInternalVersion());
    Assertions.assertFalse(result.isIdempotent());
    Assertions.assertNotNull(result.getManifestPath());
    Assertions.assertNotNull(result.getETag());

    // Verify the table location exists
    Assertions.assertTrue(Files.exists(Path.of(tableLocation)));
  }

  @Test
  void testCommitTable_AppendOperation() throws Exception {
    // First create a table
    String tableName = "test_append_table";
    String tableId = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, tableName);
    String tableLocation = tempDir.resolve(tableName).toString();

    Schema schema =
        new Schema(
            Arrays.asList(
                Field.nullable("id", new ArrowType.Int(32, true)),
                Field.nullable("data", new ArrowType.Utf8())));
    byte[] arrowStreamBody = ArrowUtils.generateIpcStream(schema);

    // CREATE first
    commitTableClient.commitTable(
        tableId,
        tableLocation,
        "CREATE",
        "create-request-1",
        null,
        ImmutableMap.of(),
        arrowStreamBody,
        "test-user");

    // Now APPEND
    Schema appendSchema =
        new Schema(
            Arrays.asList(
                Field.nullable("id", new ArrowType.Int(32, true)),
                Field.nullable("data", new ArrowType.Utf8())));
    byte[] appendBody = ArrowUtils.generateIpcStream(appendSchema);

    CommitTableResult appendResult =
        commitTableClient.commitTable(
            tableId,
            tableLocation,
            "APPEND",
            "append-request-" + System.currentTimeMillis(),
            null,
            ImmutableMap.of(),
            appendBody,
            "test-user");

    Assertions.assertNotNull(appendResult);
    Assertions.assertEquals(tableId, appendResult.getTableId());
    Assertions.assertNotNull(appendResult.getLanceInternalVersion());
  }

  @Test
  void testCommitTable_OverwriteOperation() throws Exception {
    // First create a table
    String tableName = "test_overwrite_table";
    String tableId = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, tableName);
    String tableLocation = tempDir.resolve(tableName).toString();

    Schema schema = new Schema(Arrays.asList(Field.nullable("id", new ArrowType.Int(32, true))));
    byte[] arrowStreamBody = ArrowUtils.generateIpcStream(schema);

    // CREATE first
    commitTableClient.commitTable(
        tableId,
        tableLocation,
        "CREATE",
        "create-request-overwrite",
        null,
        ImmutableMap.of(),
        arrowStreamBody,
        "test-user");

    // Now OVERWRITE
    Schema overwriteSchema =
        new Schema(
            Arrays.asList(
                Field.nullable("id", new ArrowType.Int(32, true)),
                Field.nullable("new_col", new ArrowType.Utf8())));
    byte[] overwriteBody = ArrowUtils.generateIpcStream(overwriteSchema);

    CommitTableResult overwriteResult =
        commitTableClient.commitTable(
            tableId,
            tableLocation,
            "OVERWRITE",
            "overwrite-request-" + System.currentTimeMillis(),
            null,
            ImmutableMap.of(),
            overwriteBody,
            "test-user");

    Assertions.assertNotNull(overwriteResult);
    Assertions.assertEquals(tableId, overwriteResult.getTableId());
  }

  @Test
  void testCommitTable_Idempotency() throws Exception {
    String tableName = "test_idempotent_table";
    String tableId = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, tableName);
    String tableLocation = tempDir.resolve(tableName).toString();
    String requestId = "idempotent-request-" + System.currentTimeMillis();

    Schema schema = new Schema(Arrays.asList(Field.nullable("id", new ArrowType.Int(32, true))));
    byte[] arrowStreamBody = ArrowUtils.generateIpcStream(schema);

    // First commit
    CommitTableResult firstResult =
        commitTableClient.commitTable(
            tableId,
            tableLocation,
            "CREATE",
            requestId,
            null,
            ImmutableMap.of(),
            arrowStreamBody,
            "test-user");

    Assertions.assertNotNull(firstResult);
    Assertions.assertFalse(firstResult.isIdempotent());

    // Same request again - should be idempotent
    CommitTableResult idempotentResult =
        commitTableClient.commitTable(
            tableId,
            tableLocation,
            "CREATE",
            requestId,
            null,
            ImmutableMap.of(),
            arrowStreamBody,
            "test-user");

    Assertions.assertNotNull(idempotentResult);
    Assertions.assertTrue(idempotentResult.isIdempotent());
    Assertions.assertEquals(firstResult.getRequestId(), idempotentResult.getRequestId());
  }

  @Test
  void testBatchCommitTables() throws Exception {
    String table1Name = "batch_table_1";
    String table2Name = "batch_table_2";
    String table1Id = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, table1Name);
    String table2Id = String.join(DELIMITER, CATALOG_NAME, SCHEMA_NAME, table2Name);
    String table1Location = tempDir.resolve(table1Name).toString();
    String table2Location = tempDir.resolve(table2Name).toString();

    Schema schema = new Schema(Arrays.asList(Field.nullable("id", new ArrowType.Int(32, true))));
    byte[] arrowStreamBody = ArrowUtils.generateIpcStream(schema);

    CommitTableRequest request1 =
        CommitTableRequest.builder()
            .tableId(table1Id)
            .tableLocation(table1Location)
            .operationType(CommitTableRequest.OperationType.CREATE)
            .arrowStreamBody(arrowStreamBody)
            .requestId("batch-request-1")
            .createdBy("test-user")
            .build();

    CommitTableRequest request2 =
        CommitTableRequest.builder()
            .tableId(table2Id)
            .tableLocation(table2Location)
            .operationType(CommitTableRequest.OperationType.CREATE)
            .arrowStreamBody(arrowStreamBody)
            .requestId("batch-request-2")
            .createdBy("test-user")
            .build();

    List<CommitTableResult> results =
        commitTableClient.batchCommitTables(Arrays.asList(request1, request2));

    Assertions.assertNotNull(results);
    Assertions.assertEquals(2, results.size());

    for (CommitTableResult result : results) {
      Assertions.assertNotNull(result);
      Assertions.assertNotNull(result.getManifestStoreVersion());
    }
  }

  // Helper methods

  private void initManifestStorePostgreSQL() throws Exception {
    pgJdbcUrl = pgContainer.getJdbcUrl(MANIFEST_STORE_DB);

    // Connect to PostgreSQL and create schema + ManifestStore tables
    try (Connection connection =
        DriverManager.getConnection(
            pgJdbcUrl, pgContainer.getUsername(), pgContainer.getPassword())) {
      Statement statement = connection.createStatement();

      // Create schema
      statement.execute("CREATE SCHEMA IF NOT EXISTS " + pgSchemaName);

      // Create manifest_store_table_version table
      statement.execute(
          "CREATE TABLE IF NOT EXISTS "
              + pgSchemaName
              + ".manifest_store_table_version ("
              + "id BIGSERIAL PRIMARY KEY, "
              + "table_id VARCHAR(255) NOT NULL, "
              + "version BIGINT NOT NULL, "
              + "lance_internal_version BIGINT, "
              + "manifest_path VARCHAR(512), "
              + "manifest_size BIGINT, "
              + "etag VARCHAR(64), "
              + "status VARCHAR(32) NOT NULL DEFAULT 'PENDING', "
              + "request_id VARCHAR(128), "
              + "naming_scheme VARCHAR(64), "
              + "metadata TEXT, "
              + "created_by VARCHAR(128), "
              + "created_at BIGINT NOT NULL, "
              + "updated_by VARCHAR(128), "
              + "updated_at BIGINT, "
              + "deleted_at BIGINT DEFAULT 0)");

      // Create index on table_id and version
      statement.execute(
          "CREATE INDEX IF NOT EXISTS idx_table_version ON "
              + pgSchemaName
              + ".manifest_store_table_version (table_id, version)");

      // Create manifest_store_audit_log table
      statement.execute(
          "CREATE TABLE IF NOT EXISTS "
              + pgSchemaName
              + ".manifest_store_audit_log ("
              + "id BIGSERIAL PRIMARY KEY, "
              + "request_id VARCHAR(128), "
              + "table_id VARCHAR(255) NOT NULL, "
              + "version BIGINT, "
              + "operator VARCHAR(128), "
              + "operation_type VARCHAR(64) NOT NULL, "
              + "result_type VARCHAR(32) NOT NULL, "
              + "error_code VARCHAR(64), "
              + "payload_digest VARCHAR(128), "
              + "details TEXT, "
              + "created_at BIGINT NOT NULL)");
    }
  }

  private GravitinoMetalake createMetalake(String metalakeName) {
    return client.createMetalake(metalakeName, "metalake for commit table tests", null);
  }

  private Catalog createCatalog(String catalogName) {
    return metalake.createCatalog(
        catalogName,
        Catalog.Type.RELATIONAL,
        "lakehouse-generic",
        "catalog for commit table tests",
        new HashMap<>());
  }

  private void createSchema() {
    Map<String, String> schemaProperties = Maps.newHashMap();
    String comment = "schema for commit table tests";
    catalog.asSchemas().createSchema(SCHEMA_NAME, comment, schemaProperties);
    catalog.asSchemas().loadSchema(SCHEMA_NAME);
  }

  private String getLanceRestServiceUrl() {
    return String.format("http://%s:%d/lance", "localhost", getLanceRESTServerPort());
  }

  private Exception appendFailure(Exception failure, Exception candidate) {
    if (failure == null) {
      return candidate;
    }
    failure.addSuppressed(candidate);
    return failure;
  }

  /** Simple HTTP client for CommitTable REST API. */
  static class CommitTableApiClient {
    private final String baseUrl;
    private final java.net.http.HttpClient httpClient;

    CommitTableApiClient(String baseUrl) {
      this.baseUrl = baseUrl;
      this.httpClient = java.net.http.HttpClient.newHttpClient();
    }

    CommitTableResult commitTable(
        String tableId,
        String tableLocation,
        String operationType,
        String requestId,
        String schemaJson,
        Map<String, String> properties,
        byte[] arrowStreamBody,
        String createdBy)
        throws IOException, InterruptedException {

      String url = baseUrl + "/v1/committable/commit";

      Map<String, String> headers = new HashMap<>();
      headers.put("X-Table-Id", tableId);
      headers.put("X-Lance-Table-Location", tableLocation);
      headers.put("X-Operation-Type", operationType);
      if (requestId != null) {
        headers.put("X-Request-Id", requestId);
      }
      if (schemaJson != null) {
        headers.put("X-Schema-Json", schemaJson);
      }
      if (createdBy != null) {
        headers.put("X-Created-By", createdBy);
      }
      if (properties != null && !properties.isEmpty()) {
        headers.put(
            "X-Lance-Table-Properties", JsonUtils.anyFieldMapper().writeValueAsString(properties));
      }

      java.net.http.HttpRequest.Builder requestBuilder =
          java.net.http.HttpRequest.newBuilder()
              .uri(java.net.URI.create(url))
              .header("Content-Type", "application/vnd.apache.arrow.stream")
              .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(arrowStreamBody));

      headers.forEach(requestBuilder::header);

      java.net.http.HttpRequest request = requestBuilder.build();
      java.net.http.HttpResponse<String> response =
          httpClient.send(
              request, java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

      if (response.statusCode() >= 400) {
        throw new RuntimeException(
            "CommitTable request failed: " + response.statusCode() + " - " + response.body());
      }

      return JsonUtils.anyFieldMapper().readValue(response.body(), CommitTableResult.class);
    }

    List<CommitTableResult> batchCommitTables(List<CommitTableRequest> requests)
        throws IOException, InterruptedException {

      String url = baseUrl + "/v1/committable/batch-commit";

      String body = JsonUtils.anyFieldMapper().writeValueAsString(requests);

      java.net.http.HttpRequest request =
          java.net.http.HttpRequest.newBuilder()
              .uri(java.net.URI.create(url))
              .header("Content-Type", "application/json")
              .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
              .build();

      java.net.http.HttpResponse<String> response =
          httpClient.send(
              request, java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

      if (response.statusCode() >= 400) {
        throw new RuntimeException(
            "BatchCommitTables request failed: " + response.statusCode() + " - " + response.body());
      }

      return JsonUtils.anyFieldMapper()
          .readValue(
              response.body(),
              JsonUtils.anyFieldMapper()
                  .getTypeFactory()
                  .constructCollectionType(java.util.List.class, CommitTableResult.class));
    }
  }
}
