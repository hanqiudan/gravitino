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
import com.google.errorprone.annotations.FormatMethod;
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
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
 * Complete E2E test for Spark → Lance → Version Registry flow.
 *
 * <p>This test validates the full end-to-end path:
 *
 * <pre>
 * 1. Spark executes INSERT/UPDATE operations
 * 2. Lance SDK writes data and creates manifest files in _versions/
 * 3. Detect new versions by scanning _versions directory
 * 4. Register versions via LanceTableVersionClient/Adapter
 * 5. PostgreSQL stores version records atomically (CAS)
 * 6. Verify version registration via REST API
 * 7. Verify data is readable via Spark SELECT
 * </pre>
 *
 * <p>Key design: - Lance SDK generates version internally (not exposed to Spark DataFrame API) -
 * Versions are detected by scanning _versions/{version}.manifest files - Registration is atomic via
 * PostgreSQL UNIQUE constraint (table_id, version) - Non-blocking: registration failure does not
 * prevent data read
 *
 * <p>Pre-requisites: 1. Lance REST Server running as auxiliary service 2. PostgreSQL database for
 * lance_table_version 3. lance-spark-bundle jar available (auto-downloaded by Gradle)
 */
@Tag("lance-spark-version-registry-e2e")
public class LanceSparkVersionRegistryE2EIT extends BaseIT {

  private static final Logger LOG = LoggerFactory.getLogger(LanceSparkVersionRegistryE2EIT.class);

  // Spark configuration
  private static final String LANCE_SPARK_CATALOG = "lance";
  private static final String LANCE_SPARK_CATALOG_CLASS =
      "org.lance.spark.LanceNamespaceSparkCatalog";
  private static final String LANCE_SPARK_BUNDLE_JAR_PATH_PROPERTY =
      "gravitino.lance.spark.bundle.jar";
  private static final String JAVA_MODULE_OPEN_OPTIONS =
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED";
  private static final String CATALOG_NAME =
      GravitinoITUtils.genRandomName("lance_version_registry_catalog");
  private static final String TABLE_COLUMNS = "(id INT, score FLOAT, name STRING)";

  // Lance classloader configuration
  private static final String LANCE_CLASS_PREFIX = "org.lance.";
  private static final String LANCE_NATIVE_LOADER_CLASS_PREFIX = "io.questdb.jar.jni.";
  private static final String LANCE_NATIVE_RESOURCE_PREFIX = "nativelib/";

  // Lance version directory structure
  private static final String LANCE_DATA_DIR = ".lance";
  private static final String VERSIONS_DIR = "_versions";
  private static final String MANIFEST_EXTENSION = ".manifest";

  // PostgreSQL configuration
  private static final TestDatabaseName LANCE_VERSION_DB =
      TestDatabaseName.PG_LANCE_MANIFEST_STORE_IT;

  private final Set<String> createdSchemas = new LinkedHashSet<>();
  private final ObjectMapper objectMapper = new ObjectMapper();

  // Spark components
  private SparkSession sparkSession;
  private URLClassLoader sparkClientClassLoader;
  private GravitinoMetalake metalake;
  private Catalog catalog;
  private Path tempDir;

  // PostgreSQL components
  private PostgreSQLContainer pgContainer;
  private String pgJdbcUrl;
  private String pgSchemaName;

  // Version registry components
  private LanceVersionRegistrationAdapter versionAdapter;

  @Override
  @BeforeAll
  public void startIntegrationTest() throws Exception {
    // Step 1: Start PostgreSQL container for lance_table_version
    containerSuite.startPostgreSQLContainer(LANCE_VERSION_DB);
    pgContainer = containerSuite.getPostgreSQLContainer();

    // Step 2: Create schema and initialize lance_table_version table
    pgSchemaName = RandomStringUtils.secure().nextAlphabetic(10);
    initLanceTableVersionDatabase();

    // Step 3: Reset the singleton to allow fresh initialization
    org.apache.gravitino.lance.common.session.ManifestStoreSqlSessionFactoryHelper.getInstance()
        .reset();

    // Step 4: Configure lance_table_version JDBC URL in custom configs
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

    // Step 5: Start Gravitino + Lance REST Server
    super.ignoreLanceAuxRestService = false;
    super.startIntegrationTest();

    // Step 6: Create metalake and catalog
    this.metalake = createMetalake(getLanceRESTServerMetalakeName());
    this.tempDir = Files.createTempDirectory("lance_version_registry_e2e_");
    this.catalog = createCatalog(CATALOG_NAME);

    // Step 7: Create Spark session with lance-spark-bundle
    this.sparkSession = createSparkSession();

    // Step 8: Create version registration adapter
    String gravitinoUri = String.format("http://localhost:%d", getLanceRESTServerPort());
    this.versionAdapter = new LanceVersionRegistrationAdapter(gravitinoUri, true, "spark-e2e-test");

    LOG.info("LanceSparkVersionRegistryE2EIT initialized successfully");
    LOG.info("PostgreSQL JDBC URL: {}", jdbcUrl);
    LOG.info("Lance REST Server port: {}", getLanceRESTServerPort());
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

  // ==================== E2E Tests ====================

  /**
   * Test 1: Basic E2E flow - Single INSERT with version detection and registration.
   *
   * <p>Flow: 1. Create Lance table via Spark 2. Record initial versions in _versions directory 3.
   * Execute Spark INSERT 4. Detect new versions by scanning _versions directory 5. Register new
   * versions via adapter 6. Verify version in PostgreSQL and REST API 7. Verify data is readable
   */
  @Test
  public void testE2E_SingleInsertWithVersionRegistration() throws Exception {
    String schemaName = createSchema("e2e_single");
    String tableName = newTableName("orders");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E Single Insert Test: {} ===", tableId);

    // Step 1: Create Lance table
    createLanceTable(schemaName, tableName);

    // Step 2: Get table location from Gravitino
    NameIdentifier tableIdentifier = NameIdentifier.of(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(tableIdentifier);
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);
    Assertions.assertNotNull(tableLocation, "Table location should be set");

    LOG.info("Table created at location: {}", tableLocation);

    // Step 3: Record initial versions (empty for new table)
    Set<Long> initialVersions = scanVersions(tableLocation);
    LOG.info("Initial versions before INSERT: {}", initialVersions);

    // Step 4: Execute Spark INSERT (this triggers Lance SDK write)
    sql(
        "INSERT INTO %s.%s VALUES (1, CAST(1.1 AS FLOAT), 'Alice'), (2, CAST(2.2 AS FLOAT), 'Bob')",
        schemaName, tableName);

    LOG.info("INSERT executed successfully");

    // Step 5: Detect new versions after INSERT
    Set<Long> afterVersions = scanVersions(tableLocation);
    LOG.info("Versions after INSERT: {}", afterVersions);

    Set<Long> newVersions =
        afterVersions.stream()
            .filter(v -> !initialVersions.contains(v))
            .collect(Collectors.toSet());

    LOG.info("New versions detected: {}", newVersions);

    // Step 6: Register new versions
    String jobId = "e2e-single-job-" + UUID.randomUUID().toString().substring(0, 8);
    int registeredCount = 0;

    for (Long version : newVersions) {
      String manifestPath = constructManifestPath(tableLocation, version);

      // Verify manifest file exists
      Assertions.assertTrue(
          Files.exists(Path.of(manifestPath)), "Manifest file should exist: " + manifestPath);

      CreateTableVersionResponse response =
          versionAdapter.registerVersion(
              tableId, tableLocation, version, "append", jobId + "-v" + version, null);

      if (response != null) {
        registeredCount++;
        LOG.info(
            "Version {} registered successfully, idempotent={}",
            response.getVersion(),
            response.isIdempotent());
      }
    }

    Assertions.assertTrue(registeredCount > 0, "At least one version should be registered");

    // Step 7: Verify version in PostgreSQL
    verifyVersionInDatabase(tableId, newVersions);

    // Step 8: Verify version via REST API
    String latestUrl = getTableVersionBaseUrl(tableId) + "/latest";
    String response = sendGetRequest(latestUrl);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    long latestVersion = json.get("version").asLong();
    Assertions.assertTrue(
        newVersions.contains(latestVersion),
        "Latest version should be one of the registered versions");

    LOG.info("Latest version from REST API: {}", latestVersion);

    // Step 9: Verify data is readable
    List<Row> rows = sql("SELECT id, score, name FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(2, rows.size());
    assertRow(rows.get(0), 1, 1.1f, "Alice");
    assertRow(rows.get(1), 2, 2.2f, "Bob");

    LOG.info("=== E2E Single Insert Test Completed Successfully ===");
  }

  /**
   * Test 2: Multiple sequential INSERTs with version history tracking.
   *
   * <p>Flow: 1. Create table 2. Execute multiple INSERTs sequentially 3. Detect and register
   * versions after each INSERT 4. Verify version history in PostgreSQL and REST API
   */
  @Test
  public void testE2E_MultipleInsertsWithVersionHistory() throws Exception {
    String schemaName = createSchema("e2e_history");
    String tableName = newTableName("events");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E Multiple Inserts Test: {} ===", tableId);

    // Create table
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    String jobId = "e2e-history-job-" + UUID.randomUUID().toString().substring(0, 8);
    Set<Long> allRegisteredVersions = new HashSet<>();

    // INSERT 1
    Set<Long> before1 = scanVersions(tableLocation);
    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'batch1')", schemaName, tableName);
    Set<Long> after1 = scanVersions(tableLocation);
    Set<Long> new1 = findNewVersions(before1, after1);
    registerVersions(tableId, tableLocation, new1, "append", jobId + "-v1");
    allRegisteredVersions.addAll(new1);
    LOG.info("INSERT 1: new versions = {}", new1);

    // INSERT 2
    Set<Long> before2 = scanVersions(tableLocation);
    sql("INSERT INTO %s.%s VALUES (2, CAST(2.0 AS FLOAT), 'batch2')", schemaName, tableName);
    Set<Long> after2 = scanVersions(tableLocation);
    Set<Long> new2 = findNewVersions(before2, after2);
    registerVersions(tableId, tableLocation, new2, "append", jobId + "-v2");
    allRegisteredVersions.addAll(new2);
    LOG.info("INSERT 2: new versions = {}", new2);

    // INSERT 3
    Set<Long> before3 = scanVersions(tableLocation);
    sql("INSERT INTO %s.%s VALUES (3, CAST(3.0 AS FLOAT), 'batch3')", schemaName, tableName);
    Set<Long> after3 = scanVersions(tableLocation);
    Set<Long> new3 = findNewVersions(before3, after3);
    registerVersions(tableId, tableLocation, new3, "append", jobId + "-v3");
    allRegisteredVersions.addAll(new3);
    LOG.info("INSERT 3: new versions = {}", new3);

    // Verify all versions registered
    Assertions.assertTrue(allRegisteredVersions.size() >= 3, "Should have at least 3 versions");

    // Verify version count in PostgreSQL
    int versionCount = countVersionsInDatabase(tableId);
    Assertions.assertEquals(
        allRegisteredVersions.size(), versionCount, "All versions should be in database");

    // Verify version history via REST API /list
    String listUrl = getTableVersionBaseUrl(tableId) + "/list";
    String response = sendGetRequest(listUrl);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    JsonNode versions = json.get("versions");
    Assertions.assertEquals(allRegisteredVersions.size(), versions.size());

    // Versions should be in descending order (latest first)
    for (int i = 0; i < versions.size() - 1; i++) {
      long v1 = versions.get(i).get("version").asLong();
      long v2 = versions.get(i + 1).get("version").asLong();
      Assertions.assertTrue(v1 > v2, "Versions should be in descending order");
    }

    // Verify total data count
    List<Row> rows = sql("SELECT id FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(3, rows.size());

    LOG.info("=== E2E Multiple Inserts Test Completed Successfully ===");
  }

  /**
   * Test 3: OVERWRITE operation creates new version.
   *
   * <p>Flow: 1. Create table and INSERT initial data 2. Execute INSERT OVERWRITE 3. Detect new
   * versions 4. Verify overwrite replaced data
   */
  @Test
  public void testE2E_OverwriteCreatesNewVersion() throws Exception {
    String schemaName = createSchema("e2e_overwrite");
    String tableName = newTableName("overwrite_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E Overwrite Test: {} ===", tableId);

    // Create table and initial INSERT
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'original')", schemaName, tableName);

    Set<Long> beforeOverwrite = scanVersions(tableLocation);
    LOG.info("Versions before OVERWRITE: {}", beforeOverwrite);

    // Execute OVERWRITE
    sql(
        "INSERT OVERWRITE %s.%s VALUES (2, CAST(2.0 AS FLOAT), 'overwritten')",
        schemaName, tableName);

    Set<Long> afterOverwrite = scanVersions(tableLocation);
    LOG.info("Versions after OVERWRITE: {}", afterOverwrite);

    Set<Long> newVersions = findNewVersions(beforeOverwrite, afterOverwrite);
    LOG.info("New versions from OVERWRITE: {}", newVersions);

    // Register new versions
    String jobId = "e2e-overwrite-job-" + UUID.randomUUID().toString().substring(0, 8);
    registerVersions(tableId, tableLocation, newVersions, "overwrite", jobId);

    // Verify data was overwritten
    List<Row> rows = sql("SELECT id, name FROM %s.%s ORDER BY id", schemaName, tableName);
    Assertions.assertEquals(1, rows.size());
    assertRowName(rows.get(0), 2, "overwritten");

    LOG.info("=== E2E Overwrite Test Completed Successfully ===");
  }

  /**
   * Test 4: Idempotent version registration (retry with same idempotency key).
   *
   * <p>Flow: 1. Create table and INSERT 2. Detect and register version with specific idempotency
   * key 3. Attempt to register again with same key 4. Verify single record in database
   */
  @Test
  public void testE2E_IdempotentRegistration() throws Exception {
    String schemaName = createSchema("e2e_idempotent");
    String tableName = newTableName("idempotent_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E Idempotent Test: {} ===", tableId);

    // Create table and INSERT
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);

    Set<Long> versions = scanVersions(tableLocation);
    Assertions.assertFalse(versions.isEmpty(), "Should have at least one version");

    Long versionToRegister = versions.iterator().next();
    String fixedIdempotencyKey =
        "fixed-idempotent-key-" + UUID.randomUUID().toString().substring(0, 8);

    // First registration
    CreateTableVersionResponse firstResponse =
        versionAdapter.registerVersion(
            tableId, tableLocation, versionToRegister, "append", fixedIdempotencyKey, null);

    Assertions.assertNotNull(firstResponse);
    Assertions.assertFalse(
        firstResponse.isIdempotent(), "First registration should not be idempotent");

    LOG.info(
        "First registration: version={}, idempotent={}",
        firstResponse.getVersion(),
        firstResponse.isIdempotent());

    // Record database count
    int countAfterFirst = countVersionsInDatabase(tableId);

    // Second registration with same idempotency key (retry scenario)
    // Adapter may return null on conflict, or return same result
    versionAdapter.registerVersion(
        tableId, tableLocation, versionToRegister, "append", fixedIdempotencyKey, null);

    // Key verification: database should still have same count

    int countAfterSecond = countVersionsInDatabase(tableId);
    Assertions.assertEquals(
        countAfterFirst, countAfterSecond, "Idempotent request should not create duplicate");

    LOG.info("=== E2E Idempotent Test Completed Successfully ===");
  }

  /**
   * Test 5: Version conflict detection (different idempotency keys for same version).
   *
   * <p>Flow: 1. Create table and INSERT 2. Register version with key A 3. Attempt to register same
   * version with key B via REST API 4. Verify 409 Conflict response
   */
  @Test
  public void testE2E_VersionConflictDetection() throws Exception {
    String schemaName = createSchema("e2e_conflict");
    String tableName = newTableName("conflict_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E Version Conflict Test: {} ===", tableId);

    // Create table and INSERT
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);

    Set<Long> versions = scanVersions(tableLocation);
    Assertions.assertFalse(versions.isEmpty());

    Long versionToRegister = versions.iterator().next();
    String keyA = "conflict-key-A-" + UUID.randomUUID().toString().substring(0, 8);
    String keyB = "conflict-key-B-" + UUID.randomUUID().toString().substring(0, 8);

    // Register with key A (success)
    CreateTableVersionResponse responseA =
        versionAdapter.registerVersion(
            tableId, tableLocation, versionToRegister, "append", keyA, null);
    Assertions.assertNotNull(responseA);

    LOG.info("Registered with key A: version={}", responseA.getVersion());

    // Attempt to register same version with key B (should conflict)
    String createUrl = getTableVersionBaseUrl(tableId) + "/create";
    String manifestPath = constructManifestPath(tableLocation, versionToRegister);
    String requestBody =
        String.format(
            "{\"version\":%d,\"manifest_path\":\"%s\",\"idempotency_key\":\"%s\",\"created_by\":\"test\"}",
            versionToRegister, manifestPath, keyB);

    int status = sendPostRequest(createUrl, requestBody);
    Assertions.assertEquals(409, status, "Version conflict should return 409");

    LOG.info("Version conflict detected: 409 status returned");

    // Verify database still has correct count
    int versionCount = countVersionsInDatabase(tableId);
    Assertions.assertEquals(1, versionCount, "Should still have only one version record");

    LOG.info("=== E2E Version Conflict Test Completed Successfully ===");
  }

  /**
   * Test 6: Multiple tables with independent version tracking.
   *
   * <p>Flow: 1. Create multiple tables 2. INSERT data to each table 3. Register versions
   * independently 4. Verify each table has independent version history
   */
  @Test
  public void testE2E_MultipleTablesIndependentVersions() throws Exception {
    String schemaName = createSchema("e2e_multi");
    String jobId = "e2e-multi-job-" + UUID.randomUUID().toString().substring(0, 8);

    LOG.info("=== Starting E2E Multiple Tables Test ===");

    // Table 1
    String table1Name = newTableName("table1");
    String table1Id = CATALOG_NAME + "." + schemaName + "." + table1Name;
    createLanceTable(schemaName, table1Name);
    Table table1 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table1Name));
    String table1Location = table1.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 't1')", schemaName, table1Name);
    Set<Long> versions1 = scanVersions(table1Location);
    registerVersions(table1Id, table1Location, versions1, "append", jobId + "-t1");

    // Table 2
    String table2Name = newTableName("table2");
    String table2Id = CATALOG_NAME + "." + schemaName + "." + table2Name;
    createLanceTable(schemaName, table2Name);
    Table table2 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table2Name));
    String table2Location = table2.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (2, CAST(2.0 AS FLOAT), 't2')", schemaName, table2Name);
    Set<Long> versions2 = scanVersions(table2Location);
    registerVersions(table2Id, table2Location, versions2, "append", jobId + "-t2");

    // Table 3
    String table3Name = newTableName("table3");
    String table3Id = CATALOG_NAME + "." + schemaName + "." + table3Name;
    createLanceTable(schemaName, table3Name);
    Table table3 = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, table3Name));
    String table3Location = table3.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (3, CAST(3.0 AS FLOAT), 't3')", schemaName, table3Name);
    Set<Long> versions3 = scanVersions(table3Location);
    registerVersions(table3Id, table3Location, versions3, "append", jobId + "-t3");

    // Verify each table has independent version count
    int count1 = countVersionsInDatabase(table1Id);
    int count2 = countVersionsInDatabase(table2Id);
    int count3 = countVersionsInDatabase(table3Id);

    LOG.info(
        "Table 1 versions: {}, Table 2 versions: {}, Table 3 versions: {}", count1, count2, count3);

    Assertions.assertEquals(versions1.size(), count1);
    Assertions.assertEquals(versions2.size(), count2);
    Assertions.assertEquals(versions3.size(), count3);

    // Verify data in each table
    Assertions.assertEquals(1, sql("SELECT id FROM %s.%s", schemaName, table1Name).size());
    Assertions.assertEquals(1, sql("SELECT id FROM %s.%s", schemaName, table2Name).size());
    Assertions.assertEquals(1, sql("SELECT id FROM %s.%s", schemaName, table3Name).size());

    LOG.info("=== E2E Multiple Tables Test Completed Successfully ===");
  }

  /**
   * Test 7: Full E2E with PostgreSQL direct verification.
   *
   * <p>Flow: 1. Complete INSERT + register flow 2. Direct PostgreSQL query verification 3. Verify
   * unique constraint, columns, metadata
   */
  @Test
  public void testE2E_PostgreSQLDirectVerification() throws Exception {
    String schemaName = createSchema("e2e_pg_verify");
    String tableName = newTableName("pg_test");
    String tableId = CATALOG_NAME + "." + schemaName + "." + tableName;

    LOG.info("=== Starting E2E PostgreSQL Direct Verification Test ===");

    // Create table and INSERT
    createLanceTable(schemaName, tableName);
    Table table = catalog.asTableCatalog().loadTable(NameIdentifier.of(schemaName, tableName));
    String tableLocation = table.properties().get(Table.PROPERTY_LOCATION);

    sql("INSERT INTO %s.%s VALUES (1, CAST(1.0 AS FLOAT), 'data')", schemaName, tableName);

    Set<Long> versions = scanVersions(tableLocation);
    String jobId = "e2e-pg-verify-job-" + UUID.randomUUID().toString().substring(0, 8);
    registerVersions(tableId, tableLocation, versions, "append", jobId);

    // Direct PostgreSQL verification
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

      // Verify version records exist for this table
      ResultSet versionRs =
          stmt.executeQuery(
              "SELECT version, manifest_path, status, created_by FROM lance_table_version WHERE table_id = '"
                  + tableId
                  + "'");
      Assertions.assertTrue(versionRs.next(), "Should have version records");

      long dbVersion = versionRs.getLong("version");
      Assertions.assertTrue(
          versions.contains(dbVersion), "DB version should match detected versions");
      Assertions.assertEquals("created", versionRs.getString("status"));
      Assertions.assertEquals("spark-e2e-test", versionRs.getString("created_by"));

      // Verify unique constraint (count should be exactly versions.size())
      ResultSet countRs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM lance_table_version WHERE table_id = '" + tableId + "'");
      countRs.next();
      Assertions.assertEquals(
          versions.size(), countRs.getInt(1), "Unique constraint ensures no duplicates");

      versionRs.close();
      tableRs.close();
      countRs.close();
      stmt.close();
    }

    LOG.info("=== E2E PostgreSQL Direct Verification Test Completed Successfully ===");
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

      // Create lance_table_version table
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

  /**
   * Scan Lance _versions directory for manifest files.
   *
   * <p>Lance manifest naming: _versions/{version}.manifest
   *
   * @param tableLocation Lance table location path
   * @return Set of version numbers found
   */
  private Set<Long> scanVersions(String tableLocation) throws IOException {
    Path lanceDir = Path.of(tableLocation, LANCE_DATA_DIR);
    Path versionsPath = lanceDir.resolve(VERSIONS_DIR);

    if (!Files.exists(versionsPath)) {
      LOG.debug("No _versions directory found at: {}", versionsPath);
      return Collections.emptySet();
    }

    try (Stream<Path> files = Files.list(versionsPath)) {
      return files
          .filter(p -> p.getFileName().toString().endsWith(MANIFEST_EXTENSION))
          .map(
              p -> {
                String fileName = p.getFileName().toString();
                String versionStr =
                    fileName.substring(0, fileName.length() - MANIFEST_EXTENSION.length());
                try {
                  return Long.parseLong(versionStr);
                } catch (NumberFormatException e) {
                  LOG.warn("Could not parse version from manifest file: {}", fileName);
                  return null;
                }
              })
          .filter(v -> v != null)
          .collect(Collectors.toSet());
    }
  }

  private Set<Long> findNewVersions(Set<Long> before, Set<Long> after) {
    return after.stream().filter(v -> !before.contains(v)).collect(Collectors.toSet());
  }

  private void registerVersions(
      String tableId, String tableLocation, Set<Long> versions, String operation, String jobId) {
    for (Long version : versions) {
      versionAdapter.registerVersion(
          tableId, tableLocation, version, operation, jobId + "-v" + version, null);
    }
  }

  private String constructManifestPath(String tableLocation, Long version) {
    return tableLocation
        + "/"
        + LANCE_DATA_DIR
        + "/"
        + VERSIONS_DIR
        + "/"
        + version
        + MANIFEST_EXTENSION;
  }

  private void verifyVersionInDatabase(String tableId, Set<Long> versions) throws Exception {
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
                  + "'");

      Set<Long> dbVersions = new HashSet<>();
      while (rs.next()) {
        dbVersions.add(rs.getLong("version"));
        Assertions.assertEquals("created", rs.getString("status"));
      }

      Assertions.assertTrue(
          dbVersions.containsAll(versions), "All detected versions should be in database");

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

  private GravitinoMetalake createMetalake(String metalakeName) {
    return client.createMetalake(
        metalakeName, "metalake for lance spark version registry e2e tests", null);
  }

  private Catalog createCatalog(String catalogName) {
    return metalake.createCatalog(
        catalogName,
        Catalog.Type.RELATIONAL,
        "lakehouse-generic",
        "catalog for lance spark version registry e2e tests",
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

  @SuppressWarnings("UnusedVariable")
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
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException("Failed to load Lance JNI loader from Spark bundle", e);
    }
  }

  @FormatMethod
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

  private void assertRowName(Row row, int expectedId, String expectedName) {
    Assertions.assertEquals(expectedId, row.<Integer>getAs("id"));
    Assertions.assertEquals(expectedName, row.getAs("name"));
  }

  private Exception appendFailure(Exception failure, Exception candidate) {
    if (failure == null) {
      return candidate;
    }
    failure.addSuppressed(candidate);
    return failure;
  }

  // Lance Spark Bundle ClassLoader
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
