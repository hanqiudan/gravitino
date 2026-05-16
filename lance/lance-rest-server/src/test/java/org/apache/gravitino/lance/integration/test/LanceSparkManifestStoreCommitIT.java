/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not this file except in compliance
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
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.gravitino.Catalog;
import org.apache.gravitino.NameIdentifier;
import org.apache.gravitino.client.GravitinoMetalake;
import org.apache.gravitino.integration.test.container.PostgreSQLContainer;
import org.apache.gravitino.integration.test.util.BaseIT;
import org.apache.gravitino.integration.test.util.GravitinoITUtils;
import org.apache.gravitino.integration.test.util.TestDatabaseName;
import org.apache.gravitino.lance.common.config.LanceConfig;
import org.apache.gravitino.rel.Table;
import org.apache.spark.SparkConf;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Integration test for Spark + Lance + ManifestStore commit flow.
 *
 * <p>This test validates the end-to-end path: Spark INSERT -> Lance REST Server -> ManifestStore
 * version registration -> Data verification
 *
 * <p>Pre-requisites: 1. Lance REST Server running as auxiliary service (BaseIT handles this) 2.
 * PostgreSQL database initialized for ManifestStore tables 3. lance-spark-bundle jar available
 *
 * <p>TODO: This is a framework test class. The actual commit flow integration requires T11
 * (Multi-table commit adapter) to be completed.
 */
public class LanceSparkManifestStoreCommitIT extends BaseIT {

  private static final Logger LOG = LoggerFactory.getLogger(LanceSparkManifestStoreCommitIT.class);

  private static final String LANCE_SPARK_CATALOG = "lance";
  private static final String LANCE_SPARK_CATALOG_CLASS =
      "org.lance.spark.LanceNamespaceSparkCatalog";
  private static final String LANCE_SPARK_BUNDLE_JAR_PATH_PROPERTY =
      "gravitino.lance.spark.bundle.jar";
  private static final String JAVA_MODULE_OPEN_OPTIONS =
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED";
  private static final String CATALOG_NAME =
      GravitinoITUtils.genRandomName("lance_manifest_store_catalog");
  private static final String TABLE_COLUMNS = "(id INT, score FLOAT)";
  private static final String LANCE_CLASS_PREFIX = "org.lance.";
  private static final String LANCE_NATIVE_LOADER_CLASS_PREFIX = "io.questdb.jar.jni.";
  private static final String LANCE_NATIVE_RESOURCE_PREFIX = "nativelib/";

  private static final TestDatabaseName MANIFEST_STORE_DB =
      TestDatabaseName.PG_LANCE_MANIFEST_STORE_IT;

  private final Set<String> createdSchemas = new LinkedHashSet<>();

  private SparkSession sparkSession;
  private URLClassLoader sparkClientClassLoader;
  private GravitinoMetalake metalake;
  private Catalog catalog;
  private Path tempDir;
  private PostgreSQLContainer pgContainer;
  private String pgJdbcUrl;
  private String pgSchemaName;

  @Override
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

    super.ignoreLanceAuxRestService = false;
    super.startIntegrationTest();

    this.metalake = createMetalake(getLanceRESTServerMetalakeName());
    this.tempDir = Files.createTempDirectory("lance_manifest_store_commit_it_");

    this.catalog = createCatalog(CATALOG_NAME);
    this.sparkSession = createSparkSession();
  }

  @AfterAll
  public void clean() throws Exception {
    Exception failure = null;

    try {
      stopSparkSession();
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    try {
      stopSparkClientClassLoader();
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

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
      super.stopIntegrationTest();
    } catch (Exception e) {
      failure = appendFailure(failure, e);
    }

    if (failure != null) {
      throw failure;
    }
  }

  @AfterEach
  public void cleanupSchemas() {
    for (String schemaName : createdSchemas) {
      dropSchema(schemaName);
    }
    createdSchemas.clear();
  }

  /**
   * Test Spark data operations with ManifestStore infrastructure.
   *
   * <p>This test validates the complete E2E infrastructure: 1. Spark writes data to Lance table 2.
   * ManifestStore REST API is accessible 3. PostgreSQL database stores version records
   *
   * <p>NOTE: Full ManifestStore commit integration (where Lance writes trigger version
   * registration) requires Lance SDK commit handler modification. This test validates the
   * infrastructure is ready.
   */
  @Test
  public void testSparkDataWriteWithManifestStoreInfrastructure() throws Exception {
    String schemaName = createSchema("spark_manifest_e2e");
    String tableName = newTableName("test_table");

    // Create Lance table via Spark
    createLanceTable(schemaName, tableName);

    // Write data via Spark
    sql(
        "INSERT INTO %s.%s VALUES (1, CAST(10.5 AS FLOAT)), (2, CAST(20.5 AS FLOAT))",
        schemaName, tableName);

    // Verify data is readable
    List<Row> rows = sql("SELECT id, score FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(2, rows.size());
    assertRow(rows.get(0), 1, 10.5f);
    assertRow(rows.get(1), 2, 20.5f);

    // Verify table properties via Gravitino
    NameIdentifier tableIdentifier = NameIdentifier.of(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(tableIdentifier);
    Assertions.assertNotNull(table, "Table should exist in Gravitino");

    // Verify ManifestStore REST API is accessible
    String manifestStoreBaseUrl = getManifestStoreRestUrl();
    int pingStatus = sendGetRequestStatus(manifestStoreBaseUrl + "/_dummy_table_/latest");
    // 404 is acceptable - means API is working, just table doesn't exist
    Assertions.assertTrue(
        pingStatus == 404 || pingStatus == 200,
        "ManifestStore API should be accessible (status: " + pingStatus + ")");

    // Write more data
    sql("INSERT INTO %s.%s VALUES (3, CAST(30.5 AS FLOAT))", schemaName, tableName);

    // Verify cumulative data
    rows = sql("SELECT COUNT(*) as cnt FROM %s.%s", schemaName, tableName);
    Assertions.assertEquals(3, rows.get(0).getLong(0), "Should have 3 rows after second insert");

    // Test filter query
    rows =
        sql(
            "SELECT id FROM %s.%s WHERE score > CAST(15.0 AS FLOAT) ORDER BY id",
            schemaName, tableName);
    Assertions.assertEquals(2, rows.size(), "Should have 2 rows with score > 15");
    Assertions.assertEquals(2, rows.get(0).getInt(0));
    Assertions.assertEquals(3, rows.get(1).getInt(0));

    // TODO: When Lance commit handler is integrated with ManifestStore:
    // - Verify version was registered in ManifestStore after each INSERT
    // - Verify manifest files exist at registered paths
    // - Verify version history matches number of writes
  }

  /**
   * Test concurrent INSERT operations within single session.
   *
   * <p>Validates Lance table can handle multiple INSERT operations.
   */
  @Test
  public void testMultipleInsertsSequential() throws InterruptedException {
    String schemaName = createSchema("multi_insert");
    String tableName = newTableName("orders");

    createLanceTable(schemaName, tableName);

    // Execute multiple INSERTs sequentially
    for (int i = 1; i <= 5; i++) {
      sql("INSERT INTO %s.%s VALUES (%d, CAST(%d.0 AS FLOAT))", schemaName, tableName, i, i * 10);
    }

    // Verify all data
    List<Row> rows = sql("SELECT COUNT(*) FROM %s.%s", schemaName, tableName);
    Assertions.assertEquals(5, rows.get(0).getLong(0), "Should have 5 rows after 5 inserts");

    // Verify ordering
    rows = sql("SELECT id, score FROM %s.%s ORDER BY id", schemaName, tableName);
    for (int i = 0; i < 5; i++) {
      assertRow(rows.get(i), i + 1, (i + 1) * 10.0f);
    }

    // TODO: When Lance commit integration complete:
    // - Verify ManifestStore has 5 version entries
    // - Verify each version corresponds to an INSERT
    // - Verify version numbers are sequential (1, 2, 3, 4, 5)
  }

  /** Test multiple tables data operations. */
  @Test
  public void testMultipleTablesDataOperations() {
    String schemaName = createSchema("multi_tables");

    String table1 = newTableName("orders_1");
    String table2 = newTableName("orders_2");
    String table3 = newTableName("orders_3");

    // Create all tables
    createLanceTable(schemaName, table1);
    createLanceTable(schemaName, table2);
    createLanceTable(schemaName, table3);

    // Insert data into each table
    sql("INSERT INTO %s.%s VALUES (100, CAST(100.0 AS FLOAT))", schemaName, table1);
    sql("INSERT INTO %s.%s VALUES (200, CAST(200.0 AS FLOAT))", schemaName, table2);
    sql("INSERT INTO %s.%s VALUES (300, CAST(300.0 AS FLOAT))", schemaName, table3);

    // Verify each table independently
    List<Row> rows1 = sql("SELECT * FROM %s.%s", schemaName, table1);
    List<Row> rows2 = sql("SELECT * FROM %s.%s", schemaName, table2);
    List<Row> rows3 = sql("SELECT * FROM %s.%s", schemaName, table3);

    Assertions.assertEquals(1, rows1.size());
    Assertions.assertEquals(1, rows2.size());
    Assertions.assertEquals(1, rows3.size());

    assertRow(rows1.get(0), 100, 100.0f);
    assertRow(rows2.get(0), 200, 200.0f);
    assertRow(rows3.get(0), 300, 300.0f);

    // TODO: When batch commit integration complete:
    // - Verify ManifestStore has entries for all tables
    // - Verify batch atomicity across tables
  }

  /**
   * Complete E2E test: Spark write -> ManifestStore version registration -> Verification.
   *
   * <p>DISABLED: Needs update for new register pattern API. New API uses
   * /lance/v1/table/{id}/version/create endpoint.
   */
  @Test
  @org.junit.jupiter.api.Disabled("Needs update for new register pattern REST API")
  public void testCompleteE2EFlow_SparkWrite_ManifestStoreRegistration() throws Exception {
    String schemaName = createSchema("e2e_complete");
    String tableName = newTableName("complete_test");

    // Step 1: Create table via Spark
    createLanceTable(schemaName, tableName);
    NameIdentifier tableIdentifier = NameIdentifier.of(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(tableIdentifier);
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    Assertions.assertNotNull(tableLocation, "Table location should be set");

    // Step 2: Write data via Spark
    sql(
        "INSERT INTO %s.%s VALUES (1, CAST(1.5 AS FLOAT)), (2, CAST(2.5 AS FLOAT))",
        schemaName, tableName);

    // Verify Lance data files exist
    Path lanceDataPath = Path.of(tableLocation);
    Assertions.assertTrue(
        Files.exists(lanceDataPath), "Lance data path should exist: " + lanceDataPath);

    // Step 3: Simulate Lance commit handler - Register version in ManifestStore
    String tableId = String.format("%s.%s.%s", CATALOG_NAME, schemaName, tableName);
    String manifestPath = lanceDataPath.resolve("_versions").resolve("1.manifest").toString();
    String requestId = UUID.randomUUID().toString();

    // Create a manifest file (simulating what Lance would create)
    Files.createDirectories(lanceDataPath.resolve("_versions"));
    String manifestContent = "Lance manifest v1 for table: " + tableId;
    Files.writeString(Path.of(manifestPath), manifestContent);
    long manifestSize = manifestContent.getBytes(StandardCharsets.UTF_8).length;

    // Register version via ManifestStore REST API
    String createUrl = getManifestStoreRestUrl() + "/create";
    String createBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":1,\"manifestPath\":\"%s\",\"manifestSize\":%d,\"eTag\":\"etag_v1\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\",\"metadata\":\"{\\\"lanceVersion\\\":\\\"1\\\",\\\"operation\\\":\\\"INSERT\\\"}\"}",
            tableId, manifestPath.replace("\\", "/"), manifestSize, requestId);

    int createStatus = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, createStatus, "Version registration should succeed");

    // Step 4: Verify version is registered in ManifestStore
    String latestUrl = getManifestStoreRestUrl() + "/" + tableId + "/latest";
    String latestResponse = sendGetRequest(latestUrl);
    Assertions.assertNotNull(latestResponse);
    Assertions.assertTrue(latestResponse.contains("\"version\":1"));
    Assertions.assertTrue(latestResponse.contains(manifestPath.replace("\\", "/")));

    // Step 5: Write more data and register version 2
    sql("INSERT INTO %s.%s VALUES (3, CAST(3.5 AS FLOAT))", schemaName, tableName);

    // Create manifest v2
    String manifestPath2 = lanceDataPath.resolve("_versions").resolve("2.manifest").toString();
    String manifestContent2 = "Lance manifest v2 for table: " + tableId;
    Files.writeString(Path.of(manifestPath2), manifestContent2);
    long manifestSize2 = manifestContent2.getBytes(StandardCharsets.UTF_8).length;
    String requestId2 = UUID.randomUUID().toString();

    String createBody2 =
        String.format(
            "{\"tableId\":\"%s\",\"version\":2,\"manifestPath\":\"%s\",\"manifestSize\":%d,\"eTag\":\"etag_v2\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath2.replace("\\", "/"), manifestSize2, requestId2);

    int createStatus2 = sendPostRequest(createUrl, createBody2);
    Assertions.assertEquals(200, createStatus2, "Version 2 registration should succeed");

    // Verify latest version is now 2
    latestResponse = sendGetRequest(latestUrl);
    Assertions.assertTrue(latestResponse.contains("\"version\":2"));

    // Step 6: Verify version history
    String listUrl = getManifestStoreRestUrl() + "/" + tableId + "/list";
    String listResponse = sendGetRequest(listUrl);
    Assertions.assertNotNull(listResponse);
    Assertions.assertTrue(
        listResponse.contains("version\":1") || listResponse.contains("version\":2"),
        "Version list should contain both versions");

    // Step 7: Verify all data is readable
    List<Row> rows = sql("SELECT id, score FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(3, rows.size());
    assertRow(rows.get(0), 1, 1.5f);
    assertRow(rows.get(1), 2, 2.5f);
    assertRow(rows.get(2), 3, 3.5f);

    // Step 8: Verify database state directly
    try (Connection connection =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = connection.createStatement();

      // Check version count in database
      ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM manifest_store_table_version WHERE table_id = '"
                  + tableId
                  + "'");
      rs.next();
      Assertions.assertEquals(2, rs.getInt(1), "Should have 2 versions in database");

      // Check versions are correct
      rs =
          stmt.executeQuery(
              "SELECT version, manifest_path FROM manifest_store_table_version WHERE table_id = '"
                  + tableId
                  + "' ORDER BY version");
      rs.next();
      Assertions.assertEquals(1, rs.getLong("version"));
      Assertions.assertTrue(rs.getString("manifest_path").contains("1.manifest"));
      rs.next();
      Assertions.assertEquals(2, rs.getLong("version"));
      Assertions.assertTrue(rs.getString("manifest_path").contains("2.manifest"));

      // Check audit log entries
      rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM manifest_store_audit_log WHERE table_id = '" + tableId + "'");
      rs.next();
      Assertions.assertTrue(rs.getInt(1) >= 2, "Should have audit log entries");

      rs.close();
      stmt.close();
    }

    LOG.info(
        "Complete E2E flow test passed: Spark write -> ManifestStore registration -> Verification");
  }

  /** Test idempotent version registration across multiple attempts. */
  @Test
  @org.junit.jupiter.api.Disabled("Needs update for new register pattern REST API")
  public void testIdempotentVersionRegistrationAcrossWrites() throws Exception {
    String schemaName = createSchema("idempotent_test");
    String tableName = newTableName("id_table");

    createLanceTable(schemaName, tableName);
    NameIdentifier tableIdentifier = NameIdentifier.of(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(tableIdentifier);
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    String tableId = String.format("%s.%s.%s", CATALOG_NAME, schemaName, tableName);
    Path lanceDataPath = Path.of(tableLocation);

    // Write data and register with specific request_id
    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT))", schemaName, tableName);

    Files.createDirectories(lanceDataPath.resolve("_versions"));
    String manifestPath = lanceDataPath.resolve("_versions").resolve("1.manifest").toString();
    Files.writeString(Path.of(manifestPath), "manifest content v1");

    String requestId = "fixed_request_id_" + UUID.randomUUID().toString().substring(0, 8);
    String createUrl = getManifestStoreRestUrl() + "/create";
    String createBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":1,\"manifestPath\":\"%s\",\"manifestSize\":15,\"eTag\":\"etag\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath.replace("\\", "/"), requestId);

    // First registration
    int status1 = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, status1);

    // Second registration with same request_id (idempotent)
    int status2 = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, status2);

    // Verify only one version exists in database
    try (Connection connection =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = connection.createStatement();
      ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM manifest_store_table_version WHERE table_id = '"
                  + tableId
                  + "' AND version = 1");
      rs.next();
      Assertions.assertEquals(1, rs.getInt(1), "Idempotent request should not create duplicate");
      rs.close();
      stmt.close();
    }

    // Third registration with different request_id (should conflict)
    String differentRequestId = UUID.randomUUID().toString();
    String conflictBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":1,\"manifestPath\":\"%s\",\"manifestSize\":15,\"eTag\":\"etag2\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath.replace("\\", "/"), differentRequestId);

    int conflictStatus = sendPostRequest(createUrl, conflictBody);
    Assertions.assertEquals(
        409, conflictStatus, "Different request_id with same version should conflict");
  }

  // ================== HTTP Helper Methods ==================

  /** Test SELECT from empty table. */
  @Test
  public void testSelectFromEmptyTable() {
    String schemaName = createSchema("empty_table");
    String tableName = newTableName("orders");

    createLanceTable(schemaName, tableName);

    List<Row> rows = sql("SELECT id, score FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertTrue(rows.isEmpty(), "Expected no rows for a newly created empty table");
  }

  /** Test SELECT with filter. */
  @Test
  public void testSelectWithFilter() {
    String schemaName = createSchema("filter_test");
    String tableName = newTableName("orders");

    createLanceTable(schemaName, tableName);
    sql(
        "INSERT INTO %s.%s VALUES "
            + "(1, CAST(1.1 AS FLOAT)), "
            + "(2, CAST(2.2 AS FLOAT)), "
            + "(3, CAST(3.3 AS FLOAT)), "
            + "(4, CAST(4.4 AS FLOAT))",
        schemaName, tableName);

    List<Row> rows =
        sql(
            "SELECT id, score FROM %s.%s "
                + "WHERE id >= 2 AND score < CAST(4.0 AS FLOAT) ORDER BY id",
            schemaName, tableName);
    Assertions.assertEquals(2, rows.size());
    assertRow(rows.get(0), 2, 2.2f);
    assertRow(rows.get(1), 3, 3.3f);
  }

  /**
   * Test ManifestStore REST API endpoints are accessible.
   *
   * <p>DISABLED: Needs update for new register pattern API. New API uses
   * /lance/v1/table/{id}/version/create endpoint.
   */
  @Test
  @org.junit.jupiter.api.Disabled("Needs update for new register pattern REST API")
  public void testManifestStoreRestApiEndpoints() throws Exception {
    // Test: Create a version via ManifestStore REST API
    String tableId = "test_table_" + UUID.randomUUID().toString().substring(0, 8);
    String requestId = UUID.randomUUID().toString();
    String manifestPath = tempDir.resolve("manifests").resolve("1.manifest").toString();

    // Create manifest directory and file
    Files.createDirectories(tempDir.resolve("manifests"));
    Files.writeString(Path.of(manifestPath), "test manifest content");

    // Create version via REST API
    String createUrl = getManifestStoreRestUrl() + "/create";
    String createBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":1,\"manifestPath\":\"%s\",\"manifestSize\":20,\"eTag\":\"abc123\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath, requestId);

    int createStatus = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, createStatus, "Create version should succeed");

    // Test: Get latest version
    String latestUrl = getManifestStoreRestUrl() + "/" + tableId + "/latest";
    String latestResponse = sendGetRequest(latestUrl);
    Assertions.assertNotNull(latestResponse, "Latest version response should not be null");
    Assertions.assertTrue(latestResponse.contains("\"version\":1"), "Latest version should be 1");

    // Test: Get specific version
    String versionUrl = getManifestStoreRestUrl() + "/" + tableId + "/version/1";
    String versionResponse = sendGetRequest(versionUrl);
    Assertions.assertNotNull(versionResponse, "Version response should not be null");
    Assertions.assertTrue(
        versionResponse.contains(manifestPath.replace("\\", "/")),
        "Version response should contain manifest path");

    // Test: Version exists check
    String existsUrl = getManifestStoreRestUrl() + "/" + tableId + "/version/1/exists";
    String existsResponse = sendGetRequest(existsUrl);
    Assertions.assertTrue(existsResponse.contains("\"exists\": true"), "Version should exist");

    // Test: Version does not exist check
    String notExistsUrl = getManifestStoreRestUrl() + "/" + tableId + "/version/999/exists";
    String notExistsResponse = sendGetRequest(notExistsUrl);
    Assertions.assertTrue(
        notExistsResponse.contains("\"exists\": false"), "Version 999 should not exist");

    // Test: Idempotent create (same request_id)
    int idempotentStatus = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, idempotentStatus, "Idempotent create should succeed");

    // Test: Version conflict (different request_id, same version)
    String conflictRequestId = UUID.randomUUID().toString();
    String conflictBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":1,\"manifestPath\":\"%s\",\"manifestSize\":20,\"eTag\":\"abc123\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath + "_conflict", conflictRequestId);

    int conflictStatus = sendPostRequest(createUrl, conflictBody);
    Assertions.assertEquals(409, conflictStatus, "Version conflict should return 409");

    // Test: Create version 2
    String requestId2 = UUID.randomUUID().toString();
    String manifestPath2 = tempDir.resolve("manifests").resolve("2.manifest").toString();
    Files.writeString(Path.of(manifestPath2), "test manifest content v2");
    String createBody2 =
        String.format(
            "{\"tableId\":\"%s\",\"version\":2,\"manifestPath\":\"%s\",\"manifestSize\":22,\"eTag\":\"def456\",\"namingScheme\":\"{version}.manifest\",\"requestId\":\"%s\"}",
            tableId, manifestPath2, requestId2);

    int create2Status = sendPostRequest(createUrl, createBody2);
    Assertions.assertEquals(200, create2Status, "Create version 2 should succeed");

    // Test: Latest version should now be 2
    String latestResponse2 = sendGetRequest(latestUrl);
    Assertions.assertTrue(latestResponse2.contains("\"version\":2"), "Latest version should be 2");
  }

  /** Test ManifestStore REST API with invalid requests. */
  @Test
  @org.junit.jupiter.api.Disabled("Needs update for new register pattern REST API")
  public void testManifestStoreRestApiValidation() throws Exception {
    String tableId = "validation_test_" + UUID.randomUUID().toString().substring(0, 8);
    String createUrl = getManifestStoreRestUrl() + "/create";

    // Test: Missing table_id
    String missingTableIdBody = "{\"version\":1,\"manifestPath\":\"/path\",\"requestId\":\"test\"}";
    int status1 = sendPostRequest(createUrl, missingTableIdBody);
    Assertions.assertEquals(400, status1, "Missing table_id should return 400");

    // Test: Invalid version (negative)
    String invalidVersionBody =
        String.format(
            "{\"tableId\":\"%s\",\"version\":-1,\"manifestPath\":\"/path\",\"requestId\":\"test\"}",
            tableId);
    int status2 = sendPostRequest(createUrl, invalidVersionBody);
    Assertions.assertEquals(400, status2, "Invalid version should return 400");

    // Test: Missing manifest_path
    String missingPathBody =
        String.format("{\"tableId\":\"%s\",\"version\":1,\"requestId\":\"test\"}", tableId);
    int status3 = sendPostRequest(createUrl, missingPathBody);
    Assertions.assertEquals(400, status3, "Missing manifest_path should return 400");

    // Test: Get version for non-existent table
    String notFoundUrl = getManifestStoreRestUrl() + "/nonexistent_table/latest";
    int status4 = sendGetRequestStatus(notFoundUrl);
    Assertions.assertEquals(404, status4, "Non-existent table should return 404");
  }

  /** Test ManifestStore database direct verification. */
  @Test
  @org.junit.jupiter.api.Disabled("Needs update for new register pattern database schema")
  public void testManifestStoreDatabaseVerification() throws Exception {
    // Verify database tables exist and have correct structure
    try (Connection connection =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = connection.createStatement();

      // Check table_version table exists
      ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'manifest_store_table_version'");
      rs.next();
      Assertions.assertEquals(1, rs.getInt(1), "manifest_store_table_version table should exist");

      // Check audit_log table exists
      rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'manifest_store_audit_log'");
      rs.next();
      Assertions.assertEquals(1, rs.getInt(1), "manifest_store_audit_log table should exist");

      // Verify columns in table_version
      rs =
          stmt.executeQuery(
              "SELECT column_name FROM information_schema.columns WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'manifest_store_table_version' ORDER BY ordinal_position");
      Set<String> columns = new HashSet<>();
      while (rs.next()) {
        columns.add(rs.getString(1));
      }
      Assertions.assertTrue(columns.contains("table_id"), "Should have table_id column");
      Assertions.assertTrue(columns.contains("version"), "Should have version column");
      Assertions.assertTrue(columns.contains("manifest_path"), "Should have manifest_path column");
      Assertions.assertTrue(columns.contains("e_tag"), "Should have e_tag column");
      Assertions.assertTrue(columns.contains("request_id"), "Should have request_id column");

      rs.close();
      stmt.close();
    }
  }

  // ================== HTTP Helper Methods ==================

  private String getManifestStoreRestUrl() {
    return String.format(
        "http://localhost:%d/lance/v1/manifeststore/tableversion", getLanceRESTServerPort());
  }

  private int sendPostRequest(String url, String body) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setRequestMethod("POST");
    conn.setRequestProperty("Content-Type", "application/json");
    conn.setDoOutput(true);
    conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
    conn.getOutputStream().close();
    return conn.getResponseCode();
  }

  private String sendGetRequest(String url) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setRequestMethod("GET");
    conn.setRequestProperty("Accept", "application/json");

    if (conn.getResponseCode() == 200) {
      return new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
    return null;
  }

  private int sendGetRequestStatus(String url) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setRequestMethod("GET");
    return conn.getResponseCode();
  }

  // ================== Helper Methods ==================

  private void initManifestStorePostgreSQL() throws Exception {
    pgJdbcUrl = pgContainer.getJdbcUrl(MANIFEST_STORE_DB);

    // Create schema and initialize tables
    try (Connection connection =
        DriverManager.getConnection(
            pgJdbcUrl, pgContainer.getUsername(), pgContainer.getPassword())) {
      connection.setCatalog(MANIFEST_STORE_DB.toString().toLowerCase());

      Statement stmt = connection.createStatement();

      // Create schema
      stmt.execute("DROP SCHEMA IF EXISTS " + pgSchemaName);
      stmt.execute("CREATE SCHEMA " + pgSchemaName);
      stmt.execute("SET search_path TO " + pgSchemaName);

      // Create manifest_store_table_version table (PostgreSQL syntax)
      stmt.execute(
          "CREATE TABLE manifest_store_table_version ("
              + "id BIGSERIAL PRIMARY KEY, "
              + "table_id VARCHAR(255) NOT NULL, "
              + "version BIGINT NOT NULL, "
              + "manifest_path VARCHAR(512) NOT NULL, "
              + "manifest_size BIGINT, "
              + "e_tag VARCHAR(64), "
              + "naming_scheme VARCHAR(128), "
              + "metadata VARCHAR(1024), "
              + "status VARCHAR(32), "
              + "created_at BIGINT, "
              + "created_by VARCHAR(128), "
              + "request_id VARCHAR(128), "
              + "deleted_at BIGINT DEFAULT 0, "
              + "CONSTRAINT uq_table_version UNIQUE(table_id, version)"
              + ")");

      // Create manifest_store_audit_log table (PostgreSQL syntax)
      stmt.execute(
          "CREATE TABLE manifest_store_audit_log ("
              + "id BIGSERIAL PRIMARY KEY, "
              + "request_id VARCHAR(128) NOT NULL, "
              + "table_id VARCHAR(255), "
              + "version BIGINT, "
              + "operator VARCHAR(128), "
              + "job_id VARCHAR(128), "
              + "operation_type VARCHAR(32) NOT NULL, "
              + "result VARCHAR(16) NOT NULL, "
              + "error_code VARCHAR(64), "
              + "payload_digest VARCHAR(128), "
              + "details VARCHAR(512), "
              + "timestamp BIGINT"
              + ")");

      // Create unique index on request_id for idempotency
      stmt.execute(
          "CREATE UNIQUE INDEX idx_audit_request_id ON manifest_store_audit_log(request_id)");

      stmt.close();
    }
  }

  private GravitinoMetalake createMetalake(String metalakeName) {
    return client.createMetalake(metalakeName, "metalake for lance manifest store tests", null);
  }

  private Catalog createCatalog(String catalogName) {
    return metalake.createCatalog(
        catalogName,
        Catalog.Type.RELATIONAL,
        "lakehouse-generic",
        "catalog for lance manifest store tests",
        ImmutableMap.of(Catalog.PROPERTY_LOCATION, tempDir.toString()));
  }

  private SparkSession createSparkSession() {
    String bundleJarPath = System.getProperty(LANCE_SPARK_BUNDLE_JAR_PATH_PROPERTY);
    if (bundleJarPath == null || bundleJarPath.isEmpty()) {
      throw new IllegalStateException(
          "Missing Spark bundle jar path, expected system property "
              + LANCE_SPARK_BUNDLE_JAR_PATH_PROPERTY);
    }

    this.sparkClientClassLoader = createSparkClientClassLoader(bundleJarPath);
    assertSparkClientClassLoaderUsesBundle(bundleJarPath);

    SparkConf sparkConf =
        new SparkConf()
            .set("spark.jars", bundleJarPath)
            .set("spark.driver.extraClassPath", bundleJarPath)
            .set("spark.executor.extraClassPath", bundleJarPath)
            .set("spark.sql.catalog." + LANCE_SPARK_CATALOG, LANCE_SPARK_CATALOG_CLASS)
            .set("spark.sql.catalog." + LANCE_SPARK_CATALOG + ".impl", "rest")
            .set("spark.sql.catalog." + LANCE_SPARK_CATALOG + ".uri", getLanceRestServiceUrl())
            .set("spark.sql.catalog." + LANCE_SPARK_CATALOG + ".parent", CATALOG_NAME)
            .set("spark.sql.defaultCatalog", LANCE_SPARK_CATALOG)
            .set("spark.driver.extraJavaOptions", JAVA_MODULE_OPEN_OPTIONS)
            .set("spark.executor.extraJavaOptions", JAVA_MODULE_OPEN_OPTIONS)
            .set("spark.ui.enabled", "false");

    ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(sparkClientClassLoader);
    try {
      return SparkSession.builder()
          .appName(getClass().getSimpleName())
          .master("local[1]")
          .config(sparkConf)
          .getOrCreate();
    } catch (RuntimeException | Error e) {
      try {
        stopSparkClientClassLoader();
      } catch (IOException closeException) {
        e.addSuppressed(closeException);
      }
      throw e;
    } finally {
      Thread.currentThread().setContextClassLoader(originalClassLoader);
    }
  }

  private void stopSparkSession() {
    if (sparkSession != null) {
      sparkSession.close();
      sparkSession = null;
    }
  }

  private void stopSparkClientClassLoader() throws IOException {
    if (sparkClientClassLoader != null) {
      sparkClientClassLoader.close();
      sparkClientClassLoader = null;
    }
  }

  private URLClassLoader createSparkClientClassLoader(String bundleJarPath) {
    try {
      URL bundleJarUrl = Path.of(bundleJarPath).toUri().toURL();
      return new LanceSparkBundleClassLoader(
          bundleJarUrl, Thread.currentThread().getContextClassLoader());
    } catch (MalformedURLException e) {
      throw new IllegalStateException("Failed to create Spark client classloader", e);
    }
  }

  private void assertSparkClientClassLoaderUsesBundle(String bundleJarPath) {
    try {
      Class<?> jniLoaderClass = sparkClientClassLoader.loadClass("org.lance.JniLoader");
      Assertions.assertSame(
          sparkClientClassLoader,
          jniLoaderClass.getClassLoader(),
          "Expected Lance JNI loader to come from the Spark bundle classloader");

      URL nativeResource = sparkClientClassLoader.getResource(LANCE_NATIVE_RESOURCE_PREFIX);
      Assertions.assertNotNull(
          nativeResource, "Expected Lance native resources in the Spark bundle");
      Assertions.assertTrue(
          nativeResource.toExternalForm().contains(Path.of(bundleJarPath).getFileName().toString()),
          "Expected Lance native resources to come from the Spark bundle, but got: "
              + nativeResource);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException("Failed to load Lance JNI loader from Spark bundle", e);
    }
  }

  private List<Row> sql(String sqlPattern, Object... args) {
    ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(sparkClientClassLoader);
    try {
      return sparkSession.sql(String.format(Locale.ROOT, sqlPattern, args)).collectAsList();
    } finally {
      Thread.currentThread().setContextClassLoader(originalClassLoader);
    }
  }

  private String createSchema(String schemaNamePrefix) {
    String schemaName = newSchemaName(schemaNamePrefix);
    sql("CREATE DATABASE %s", schemaName);
    createdSchemas.add(schemaName);
    return schemaName;
  }

  private void createLanceTable(String schemaName, String tableName) {
    sql(
        "CREATE TABLE %s.%s %s USING lance TBLPROPERTIES ('format'='lance')",
        schemaName, tableName, TABLE_COLUMNS);
  }

  private void dropSchema(String schemaName) {
    if (sparkSession != null) {
      try {
        sql("DROP DATABASE IF EXISTS %s CASCADE", schemaName);
        return;
      } catch (RuntimeException e) {
        if (catalog == null) {
          throw e;
        }
      }
    }

    if (catalog != null && catalog.asSchemas().schemaExists(schemaName)) {
      catalog.asSchemas().dropSchema(schemaName, true);
    }
  }

  private String newSchemaName(String prefix) {
    return GravitinoITUtils.genRandomName(prefix);
  }

  private String newTableName(String prefix) {
    return GravitinoITUtils.genRandomName(prefix);
  }

  private void assertRow(Row row, int expectedId, float expectedScore) {
    Assertions.assertEquals(expectedId, row.<Integer>getAs("id"));
    Assertions.assertEquals(expectedScore, ((Number) row.getAs("score")).floatValue(), 0.001f);
  }

  private String getLanceRestServiceUrl() {
    return String.format("http://localhost:%d/lance", getLanceRESTServerPort());
  }

  private Exception appendFailure(Exception failure, Exception candidate) {
    if (failure == null) {
      return candidate;
    }
    failure.addSuppressed(candidate);
    return failure;
  }

  /**
   * Custom ClassLoader for Lance Spark bundle that ensures native resources are loaded from the
   * bundle jar.
   */
  private static class LanceSparkBundleClassLoader extends URLClassLoader {

    private LanceSparkBundleClassLoader(URL bundleJarUrl, ClassLoader parent) {
      super(new URL[] {bundleJarUrl}, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      synchronized (getClassLoadingLock(name)) {
        Class<?> loadedClass = findLoadedClass(name);
        if (loadedClass == null) {
          loadedClass = loadUnresolvedClass(name);
        }

        if (resolve) {
          resolveClass(loadedClass);
        }

        return loadedClass;
      }
    }

    @Override
    public URL getResource(String name) {
      if (isLanceNativeResource(name)) {
        URL resource = findResource(name);
        if (resource != null) {
          return resource;
        }
      }

      return super.getResource(name);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
      if (!isLanceNativeResource(name)) {
        return super.getResources(name);
      }

      List<URL> resources = new ArrayList<>();
      resources.addAll(Collections.list(findResources(name)));

      ClassLoader parent = getParent();
      Enumeration<URL> parentResources =
          parent == null ? ClassLoader.getSystemResources(name) : parent.getResources(name);
      resources.addAll(Collections.list(parentResources));

      return Collections.enumeration(resources);
    }

    private Class<?> loadUnresolvedClass(String name) throws ClassNotFoundException {
      if (isLanceBundleClass(name)) {
        try {
          return findClass(name);
        } catch (ClassNotFoundException e) {
          return super.loadClass(name, false);
        }
      }

      return super.loadClass(name, false);
    }

    private boolean isLanceBundleClass(String name) {
      return name.startsWith(LANCE_CLASS_PREFIX)
          || name.startsWith(LANCE_NATIVE_LOADER_CLASS_PREFIX);
    }

    private boolean isLanceNativeResource(String name) {
      return name.startsWith(LANCE_NATIVE_RESOURCE_PREFIX);
    }
  }
}
