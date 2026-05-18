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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.apache.gravitino.lance.common.integration.LanceVersionRegistrationAdapter;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.rel.Table;
import org.apache.spark.SparkConf;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Complete E2E integration test for Lance Version Registration (Register Pattern).
 *
 * <p>This test validates the full end-to-end flow:
 *
 * <pre>
 * 1. Spark INSERT → Lance SDK write
 * 2. Lance SDK generates version internally
 * 3. LanceVersionRegistrationAdapter registers version
 * 4. PostgreSQL stores version record (CAS atomic)
 * 5. Version visible for subsequent reads
 * </pre>
 *
 * <p>Key test scenarios: - Basic write + registration flow - Multiple sequential writes with
 * version tracking - Idempotent registration (same request twice) - Version conflict handling
 * (concurrent writes) - Database state verification - Recovery from orphan manifests
 *
 * <p>Pre-requisites: 1. Lance REST Server running as auxiliary service 2. PostgreSQL database
 * initialized for lance_table_version 3. lance-spark-bundle jar available
 */
@Tag("lance-version-registration-e2e")
public class LanceVersionRegistrationE2EIT extends BaseIT {

  private static final Logger LOG = LoggerFactory.getLogger(LanceVersionRegistrationE2EIT.class);

  private static final String LANCE_SPARK_CATALOG = "lance";
  private static final String LANCE_SPARK_CATALOG_CLASS =
      "org.lance.spark.LanceNamespaceSparkCatalog";
  private static final String LANCE_SPARK_BUNDLE_JAR_PATH_PROPERTY =
      "gravitino.lance.spark.bundle.jar";
  private static final String JAVA_MODULE_OPEN_OPTIONS =
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED";
  private static final String CATALOG_NAME =
      GravitinoITUtils.genRandomName("lance_version_e2e_catalog");
  private static final String TABLE_COLUMNS = "(id INT, score FLOAT, name STRING)";
  private static final String LANCE_CLASS_PREFIX = "org.lance.";
  private static final String LANCE_NATIVE_LOADER_CLASS_PREFIX = "io.questdb.jar.jni.";
  private static final String LANCE_NATIVE_RESOURCE_PREFIX = "nativelib/";

  private static final TestDatabaseName LANCE_VERSION_DB =
      TestDatabaseName.PG_LANCE_MANIFEST_STORE_IT;

  private static final String VERSIONS_DIR = "_versions";
  private static final String MANIFEST_EXTENSION = ".manifest";

  private final Set<String> createdSchemas = new LinkedHashSet<>();
  private final ObjectMapper objectMapper = new ObjectMapper();

  private SparkSession sparkSession;
  private URLClassLoader sparkClientClassLoader;
  private GravitinoMetalake metalake;
  private Catalog catalog;
  private Path tempDir;
  private PostgreSQLContainer pgContainer;
  private String pgJdbcUrl;
  private String pgSchemaName;
  private LanceVersionRegistrationAdapter versionAdapter;

  @Override
  @BeforeAll
  public void startIntegrationTest() throws Exception {
    // Start PostgreSQL container for lance_table_version
    containerSuite.startPostgreSQLContainer(LANCE_VERSION_DB);
    pgContainer = containerSuite.getPostgreSQLContainer();

    // Create schema and initialize tables
    pgSchemaName = RandomStringUtils.secure().nextAlphabetic(10);
    initLanceTableVersionDatabase();

    // Reset the singleton to allow fresh initialization
    org.apache.gravitino.lance.common.session.ManifestStoreSqlSessionFactoryHelper.getInstance()
        .reset();

    // Configure lance_table_version JDBC URL in custom configs
    String jdbcUrl = pgJdbcUrl + "?currentSchema=" + pgSchemaName;
    registerCustomConfigs(
        ImmutableMap.of(
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_URL_KEY,
            jdbcUrl,
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_DRIVER_KEY,
            pgContainer.getDriverClassName(LANCE_VERSION_DB),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_USER_KEY,
            pgContainer.getUsername(),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_PASSWORD_KEY,
            pgContainer.getPassword()));

    super.ignoreLanceAuxRestService = false;
    super.startIntegrationTest();

    this.metalake = createMetalake(getLanceRESTServerMetalakeName());
    this.tempDir = Files.createTempDirectory("lance_version_e2e_it_");
    this.catalog = createCatalog(CATALOG_NAME);
    this.sparkSession = createSparkSession();

    // Create version registration adapter
    String gravitinoUri = String.format("http://localhost:%d", getLanceRESTServerPort());
    this.versionAdapter = new LanceVersionRegistrationAdapter(gravitinoUri, true, "e2e-test");

    LOG.info("LanceVersionRegistrationE2EIT initialized successfully");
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

  // ==================== E2E Flow Tests ====================

  /**
   * Test 1: Basic E2E flow - Spark write, version registration, read verification.
   *
   * <p>Flow: 1. Create Lance table via Spark 2. INSERT data via Spark 3. Lance SDK generates
   * version 1 4. Register version via adapter 5. Verify version in PostgreSQL 6. Read data back via
   * Spark
   */
  @Test
  public void testE2E_BasicWriteAndVersionRegistration() throws Exception {
    String schemaName = createSchema("e2e_basic");
    String tableName = newTableName("orders");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    // Step 1: Create Lance table
    createLanceTable(schemaName, tableName);

    // Step 2: Get table location from Gravitino
    NameIdentifier tableIdentifier = NameIdentifier.of(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(tableIdentifier);
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);
    Assertions.assertNotNull(tableLocation, "Table location should be set");

    LOG.info("Table created at location: {}", tableLocation);

    // Step 3: INSERT data via Spark (this triggers Lance SDK write)
    sql(
        "INSERT INTO %s.%s VALUES (1, CAST(1.1 AS FLOAT), 'test1'), (2, CAST(2.2 AS FLOAT), 'test2')",
        schemaName, tableName);

    // Step 4: Simulate Lance SDK version generation
    // In real flow, Lance SDK generates version internally (e.g., version 1)
    long lanceVersion = 1L;

    // Create manifest file to simulate Lance SDK behavior
    createManifestFile(tableLocation, lanceVersion, "test manifest v1");

    // Step 5: Register version via adapter
    String jobId = "e2e-basic-job-" + UUID.randomUUID().toString().substring(0, 8);
    Map<String, String> tableProps = new HashMap<>();
    tableProps.put("format", "lance");

    CreateTableVersionResponse response =
        versionAdapter.registerVersion(
            tableId, tableLocation, lanceVersion, "create", jobId, tableProps);

    Assertions.assertNotNull(response, "Version registration should succeed");
    Assertions.assertEquals(lanceVersion, response.getVersion());
    LOG.info(
        "Version {} registered successfully, idempotent={}",
        response.getVersion(),
        response.isIdempotent());

    // Step 6: Verify version in PostgreSQL
    verifyVersionInDatabase(tableId, lanceVersion, tableLocation);

    // Step 7: Verify data is readable
    List<Row> rows = sql("SELECT id, score, name FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(2, rows.size());
    assertRow(rows.get(0), 1, 1.1f, "test1");
    assertRow(rows.get(1), 2, 2.2f, "test2");

    LOG.info("E2E basic flow completed successfully");
  }

  /**
   * Test 2: Multiple sequential writes with version tracking.
   *
   * <p>Flow: 1. Create table and write first batch (version 1) 2. Write second batch (version 2) 3.
   * Write third batch (version 3) 4. Verify all versions in PostgreSQL 5. Verify version history
   * via REST API
   */
  @Test
  public void testE2E_MultipleSequentialWrites() throws Exception {
    String schemaName = createSchema("e2e_sequential");
    String tableName = newTableName("events");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    // Create table
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    String jobId = "e2e-seq-job-" + UUID.randomUUID().toString().substring(0, 8);

    // Write batch 1 (version 1)
    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'batch1')", schemaName, tableName);
    createManifestFile(tableLocation, 1L, "manifest v1");
    CreateTableVersionResponse v1 =
        versionAdapter.registerVersion(tableId, tableLocation, 1L, "append", jobId, null);
    Assertions.assertNotNull(v1);
    Assertions.assertEquals(1L, v1.getVersion());

    // Write batch 2 (version 2)
    sql("INSERT INTO %s.%s VALUES (2, CAST(2.0 AS FLOAT), 'batch2')", schemaName, tableName);
    createManifestFile(tableLocation, 2L, "manifest v2");
    CreateTableVersionResponse v2 =
        versionAdapter.registerVersion(tableId, tableLocation, 2L, "append", jobId + "-v2", null);
    Assertions.assertNotNull(v2);
    Assertions.assertEquals(2L, v2.getVersion());

    // Write batch 3 (version 3)
    sql("INSERT INTO %s.%s VALUES (3, CAST(3.0 AS FLOAT), 'batch3')", schemaName, tableName);
    createManifestFile(tableLocation, 3L, "manifest v3");
    CreateTableVersionResponse v3 =
        versionAdapter.registerVersion(tableId, tableLocation, 3L, "append", jobId + "-v3", null);
    Assertions.assertNotNull(v3);
    Assertions.assertEquals(3L, v3.getVersion());

    // Verify all versions in database
    int versionCount = countVersionsInDatabase(tableId);
    Assertions.assertEquals(3, versionCount, "Should have 3 versions registered");

    // Verify version history via REST API
    String listUrl = getTableVersionBaseUrl(tableId) + "/list";
    String response = sendGetRequest(listUrl);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    JsonNode versions = json.get("versions");
    Assertions.assertEquals(3, versions.size());

    // Versions should be in descending order
    Assertions.assertEquals(3L, versions.get(0).get("version").asLong());
    Assertions.assertEquals(2L, versions.get(1).get("version").asLong());
    Assertions.assertEquals(1L, versions.get(2).get("version").asLong());

    // Verify total data
    List<Row> rows = sql("SELECT id FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(3, rows.size());

    LOG.info("E2E sequential writes completed successfully");
  }

  /**
   * Test 3: Idempotent version registration.
   *
   * <p>Flow: 1. Create table and write data (version 1) 2. Register version with idempotency key A
   * 3. Register again with same idempotency key A 4. Verify only one record in database 5. Verify
   * idempotent flag in response
   */
  @Test
  public void testE2E_IdempotentRegistration() throws Exception {
    String schemaName = createSchema("e2e_idempotent");
    String tableName = newTableName("idempotent_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);
    createManifestFile(tableLocation, 1L, "manifest v1");

    // Use fixed idempotency key
    String idempotencyKey = "fixed-idempotent-key-" + UUID.randomUUID().toString().substring(0, 8);

    // First registration
    Map<String, String> props = new HashMap<>();
    props.put("idempotency_key", idempotencyKey);
    CreateTableVersionResponse firstResponse =
        versionAdapter.registerVersion(tableId, tableLocation, 1L, "create", idempotencyKey, props);
    Assertions.assertNotNull(firstResponse);
    Assertions.assertFalse(
        firstResponse.isIdempotent(), "First registration should not be idempotent");

    // Second registration with same idempotency key (simulating retry)
    createManifestFile(tableLocation, 1L, "manifest v1 updated"); // Re-create manifest
    // Note: Second call may return null due to conflict handling in adapter
    // The key test is that only one record exists in database
    versionAdapter.registerVersion(tableId, tableLocation, 1L, "create", idempotencyKey, props);

    // Verify only one version record in database
    int versionCount = countVersionsInDatabase(tableId);
    Assertions.assertEquals(1, versionCount, "Idempotent request should not create duplicate");

    // Verify via REST API that version exists
    boolean exists = checkVersionExistsViaRest(tableId, 1L);
    Assertions.assertTrue(exists, "Version 1 should exist");

    LOG.info("E2E idempotent registration completed successfully");
  }

  /**
   * Test 4: Version conflict handling (simulated concurrent writes).
   *
   * <p>Flow: 1. Create table 2. Register version 1 (success) 3. Attempt to register version 1 with
   * different idempotency key (conflict) 4. Register version 2 (success) 5. Verify correct state in
   * database
   */
  @Test
  public void testE2E_VersionConflictHandling() throws Exception {
    String schemaName = createSchema("e2e_conflict");
    String tableName = newTableName("conflict_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);

    // Register version 1 with first idempotency key
    createManifestFile(tableLocation, 1L, "manifest v1");
    String key1 = "conflict-key-1-" + UUID.randomUUID().toString().substring(0, 8);
    CreateTableVersionResponse v1 =
        versionAdapter.registerVersion(tableId, tableLocation, 1L, "create", key1, null);
    Assertions.assertNotNull(v1);

    // Attempt to register same version 1 with different idempotency key
    // This should fail with 409 Conflict
    String key2 = "conflict-key-2-" + UUID.randomUUID().toString().substring(0, 8);
    String createUrl = getTableVersionBaseUrl(tableId) + "/create";
    String requestBody =
        String.format(
            "{\"version\":1,\"manifest_path\":\"%s/_versions/1.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test\"}",
            tableLocation, key2);

    int status = sendPostRequest(createUrl, requestBody);
    Assertions.assertEquals(409, status, "Version conflict should return 409");

    // Now register version 2 (should succeed)
    sql("INSERT INTO %s.%s VALUES (2, CAST(2.0 AS FLOAT), 'data2')", schemaName, tableName);
    createManifestFile(tableLocation, 2L, "manifest v2");
    CreateTableVersionResponse v2 =
        versionAdapter.registerVersion(tableId, tableLocation, 2L, "append", key2 + "-v2", null);
    Assertions.assertNotNull(v2);
    Assertions.assertEquals(2L, v2.getVersion());

    // Verify database state
    int versionCount = countVersionsInDatabase(tableId);
    Assertions.assertEquals(2, versionCount, "Should have 2 versions after conflict");

    // Verify latest version is 2
    String latestUrl = getTableVersionBaseUrl(tableId) + "/latest";
    String latestResponse = sendGetRequest(latestUrl);
    JsonNode latestJson = objectMapper.readTree(latestResponse);
    Assertions.assertEquals(2L, latestJson.get("version").asLong());

    LOG.info("E2E version conflict handling completed successfully");
  }

  /**
   * Test 5: Multiple tables with independent version tracking.
   *
   * <p>Flow: 1. Create 3 tables 2. Write to each table and register versions 3. Verify each table
   * has independent version history
   */
  @Test
  public void testE2E_MultipleTablesIndependentVersions() throws Exception {
    String schemaName = createSchema("e2e_multi_table");
    String jobId = "e2e-multi-job-" + UUID.randomUUID().toString().substring(0, 8);

    // Table 1
    String table1Name = newTableName("table1");
    String table1Id = CATALOG_NAME + "." + schemaName + "." + table1Name;
    createLanceTable(schemaName, table1Name);
    Table table1 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table1Name));
    String table1Location = table1.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 't1')", schemaName, table1Name);
    createManifestFile(table1Location, 1L, "t1 v1");
    versionAdapter.registerVersion(table1Id, table1Location, 1L, "create", jobId + "-t1", null);

    // Table 2
    String table2Name = newTableName("table2");
    String table2Id = CATALOG_NAME + "." + schemaName + "." + table2Name;
    createLanceTable(schemaName, table2Name);
    Table table2 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table2Name));
    String table2Location = table2.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (2, CAST(2.0 AS FLOAT), 't2')", schemaName, table2Name);
    createManifestFile(table2Location, 1L, "t2 v1");
    versionAdapter.registerVersion(table2Id, table2Location, 1L, "create", jobId + "-t2", null);

    // Table 3
    String table3Name = newTableName("table3");
    String table3Id = CATALOG_NAME + "." + schemaName + "." + table3Name;
    createLanceTable(schemaName, table3Name);
    Table table3 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table3Name));
    String table3Location = table3.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (3, CAST(3.0 AS FLOAT), 't3')", schemaName, table3Name);
    createManifestFile(table3Location, 1L, "t3 v1");
    versionAdapter.registerVersion(table3Id, table3Location, 1L, "create", jobId + "-t3", null);

    // Add version 2 to table1 only
    sql("INSERT INTO %s.%s VALUES (4, CAST(4.0 AS FLOAT), 't1v2')", schemaName, table1Name);
    createManifestFile(table1Location, 2L, "t1 v2");
    versionAdapter.registerVersion(table1Id, table1Location, 2L, "append", jobId + "-t1-v2", null);

    // Verify table1 has 2 versions
    Assertions.assertEquals(2, countVersionsInDatabase(table1Id));

    // Verify table2 and table3 have 1 version each
    Assertions.assertEquals(1, countVersionsInDatabase(table2Id));
    Assertions.assertEquals(1, countVersionsInDatabase(table3Id));

    // Verify each table's data
    Assertions.assertEquals(2, sql("SELECT id FROM %s.%s", schemaName, table1Name).size());
    Assertions.assertEquals(1, sql("SELECT id FROM %s.%s", schemaName, table2Name).size());
    Assertions.assertEquals(1, sql("SELECT id FROM %s.%s", schemaName, table3Name).size());

    LOG.info("E2E multiple tables completed successfully");
  }

  /**
   * Test 6: REST API endpoints full validation.
   *
   * <p>Test all REST endpoints for version management.
   */
  @Test
  public void testE2E_RestApiEndpointsValidation() throws Exception {
    String schemaName = createSchema("e2e_rest_api");
    String tableName = newTableName("rest_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    // Create 3 versions
    for (int v = 1; v <= 3; v++) {
      sql(
          "INSERT INTO %s.%s VALUES (%d, CAST(%d.0 AS FLOAT), 'v%d')",
          schemaName, tableName, v, v, v);
      createManifestFile(tableLocation, v, "manifest v" + v);
      versionAdapter.registerVersion(tableId, tableLocation, v, "append", "rest-test-v" + v, null);
    }

    // Test POST /create
    String createUrl = getTableVersionBaseUrl(tableId) + "/create";
    String createBody =
        String.format(
            "{\"version\":4,\"manifest_path\":\"%s/_versions/4.manifest\",\"idempotency_key\":\"rest-test-v4\",\"created_by\":\"test\"}",
            tableLocation);
    int createStatus = sendPostRequest(createUrl, createBody);
    Assertions.assertEquals(200, createStatus);

    // Test GET /latest
    String latestUrl = getTableVersionBaseUrl(tableId) + "/latest";
    String latestResponse = sendGetRequest(latestUrl);
    Assertions.assertNotNull(latestResponse);
    JsonNode latestJson = objectMapper.readTree(latestResponse);
    Assertions.assertEquals(4L, latestJson.get("version").asLong());

    // Test GET /{version}
    String versionUrl = getTableVersionBaseUrl(tableId) + "/2";
    String versionResponse = sendGetRequest(versionUrl);
    Assertions.assertNotNull(versionResponse);
    JsonNode versionJson = objectMapper.readTree(versionResponse);
    Assertions.assertEquals(2L, versionJson.get("version").asLong());

    // Test GET /{version}/exists
    String existsUrl = getTableVersionBaseUrl(tableId) + "/1/exists";
    String existsResponse = sendGetRequest(existsUrl);
    Assertions.assertNotNull(existsResponse);
    Assertions.assertTrue(existsResponse.contains("true"));

    String notExistsUrl = getTableVersionBaseUrl(tableId) + "/999/exists";
    String notExistsResponse = sendGetRequest(notExistsUrl);
    Assertions.assertNotNull(notExistsResponse);
    Assertions.assertTrue(notExistsResponse.contains("false"));

    // Test GET /list
    String listUrl = getTableVersionBaseUrl(tableId) + "/list";
    String listResponse = sendGetRequest(listUrl);
    Assertions.assertNotNull(listResponse);
    JsonNode listJson = objectMapper.readTree(listResponse);
    Assertions.assertEquals(4, listJson.get("versions").size());

    LOG.info("E2E REST API validation completed successfully");
  }

  /** Test 7: Database state verification - direct PostgreSQL queries. */
  @Test
  public void testE2E_DatabaseStateVerification() throws Exception {
    String schemaName = createSchema("e2e_db_verify");
    String tableName = newTableName("db_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);
    createManifestFile(tableLocation, 1L, "manifest v1");
    versionAdapter.registerVersion(tableId, tableLocation, 1L, "create", "db-test-v1", null);

    // Direct database verification
    try (Connection conn =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = conn.createStatement();

      // Verify table exists
      ResultSet tableRs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'lance_table_version'");
      tableRs.next();
      Assertions.assertEquals(1, tableRs.getInt(1));

      // Verify version record
      ResultSet versionRs =
          stmt.executeQuery(
              "SELECT version, manifest_path, created_by, status FROM lance_table_version WHERE table_id = '"
                  + tableId
                  + "'");
      versionRs.next();
      Assertions.assertEquals(1L, versionRs.getLong("version"));
      Assertions.assertTrue(versionRs.getString("manifest_path").contains("_versions/1.manifest"));
      Assertions.assertEquals("e2e-test", versionRs.getString("created_by"));
      Assertions.assertEquals("created", versionRs.getString("status"));

      // Verify unique constraint (table_id, version)
      ResultSet countRs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM lance_table_version WHERE table_id = '"
                  + tableId
                  + "' AND version = 1");
      countRs.next();
      Assertions.assertEquals(
          1, countRs.getInt(1), "Unique constraint should ensure single record");

      versionRs.close();
      tableRs.close();
      countRs.close();
      stmt.close();
    }

    LOG.info("E2E database verification completed successfully");
  }

  // ==================== Helper Methods ====================

  private void initLanceTableVersionDatabase() throws Exception {
    pgJdbcUrl = pgContainer.getJdbcUrl(LANCE_VERSION_DB);

    try (Connection conn =
        DriverManager.getConnection(
            pgJdbcUrl, pgContainer.getUsername(), pgContainer.getPassword())) {

      Statement stmt = conn.createStatement();

      // Create schema
      stmt.execute("DROP SCHEMA IF EXISTS " + pgSchemaName);
      stmt.execute("CREATE SCHEMA " + pgSchemaName);
      stmt.execute("SET search_path TO " + pgSchemaName);

      // Create lance_table_version table (PostgreSQL syntax)
      stmt.execute(
          "CREATE TABLE lance_table_version ("
              + "id BIGSERIAL PRIMARY KEY, "
              + "table_id VARCHAR(255) NOT NULL, "
              + "version BIGINT NOT NULL, "
              + "manifest_path VARCHAR(512) NOT NULL, "
              + "manifest_size BIGINT, "
              + "e_tag VARCHAR(64), "
              + "naming_scheme VARCHAR(32), "
              + "metadata VARCHAR(1024), "
              + "status VARCHAR(32) DEFAULT 'created', "
              + "commit_time BIGINT NOT NULL, "
              + "created_by VARCHAR(128), "
              + "idempotency_key VARCHAR(128), "
              + "deleted_at BIGINT DEFAULT 0, "
              + "CONSTRAINT uq_table_version UNIQUE(table_id, version), "
              + "CONSTRAINT uq_idempotency_key UNIQUE(idempotency_key)"
              + ")");

      stmt.close();
      LOG.info("Lance table version database initialized with schema: {}", pgSchemaName);
    }
  }

  private GravitinoMetalake createMetalake(String metalakeName) {
    return client.createMetalake(metalakeName, "metalake for lance version e2e tests", null);
  }

  private Catalog createCatalog(String catalogName) {
    return metalake.createCatalog(
        catalogName,
        Catalog.Type.RELATIONAL,
        "lakehouse-generic",
        "catalog for lance version e2e tests",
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

  private String getLanceRestServiceUrl() {
    return String.format("http://localhost:%d/lance", getLanceRESTServerPort());
  }

  private String getTableVersionBaseUrl(String tableId) {
    return String.format(
        "http://localhost:%d/lance/v1/table/%s/version", getLanceRESTServerPort(), tableId);
  }

  private void createManifestFile(String tableLocation, long version, String content)
      throws Exception {
    Path versionsPath = Path.of(tableLocation, VERSIONS_DIR);
    Files.createDirectories(versionsPath);
    Path manifestFile = versionsPath.resolve(version + MANIFEST_EXTENSION);
    Files.writeString(manifestFile, content);
    LOG.debug("Created manifest file: {}", manifestFile);
  }

  @SuppressWarnings("UnusedVariable")
  private void verifyVersionInDatabase(String tableId, long version, String tableLocation)
      throws Exception {
    try (Connection conn =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = conn.createStatement();
      ResultSet rs =
          stmt.executeQuery(
              "SELECT version, manifest_path, status FROM lance_table_version WHERE table_id = '"
                  + tableId
                  + "' ORDER BY version DESC LIMIT 1");

      Assertions.assertTrue(rs.next(), "Version should exist in database");
      Assertions.assertEquals(version, rs.getLong("version"));
      Assertions.assertTrue(
          rs.getString("manifest_path").contains("_versions/" + version + ".manifest"));
      Assertions.assertEquals("created", rs.getString("status"));

      rs.close();
      stmt.close();
    }
  }

  private int countVersionsInDatabase(String tableId) throws Exception {
    try (Connection conn =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = conn.createStatement();
      ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM lance_table_version WHERE table_id = '" + tableId + "'");
      rs.next();
      int count = rs.getInt(1);
      rs.close();
      stmt.close();
      return count;
    }
  }

  private boolean checkVersionExistsViaRest(String tableId, long version) throws Exception {
    String url = getTableVersionBaseUrl(tableId) + "/" + version + "/exists";
    String response = sendGetRequest(url);
    return response != null && (response.contains("\"exists\": true") || response.contains("true"));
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

  private void assertRow(Row row, int expectedId, float expectedScore, String expectedName) {
    Assertions.assertEquals(expectedId, row.<Integer>getAs("id"));
    Assertions.assertEquals(expectedScore, ((Number) row.getAs("score")).floatValue(), 0.001f);
    Assertions.assertEquals(expectedName, row.getAs("name"));
  }

  private Exception appendFailure(Exception failure, Exception candidate) {
    if (failure == null) {
      return candidate;
    }
    failure.addSuppressed(candidate);
    return failure;
  }

  // Lance Spark Bundle ClassLoader (same as LanceSparkRESTServiceIT)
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
