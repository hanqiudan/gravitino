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
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.gravitino.integration.test.container.PostgreSQLContainer;
import org.apache.gravitino.integration.test.util.BaseIT;
import org.apache.gravitino.integration.test.util.TestDatabaseName;
import org.apache.gravitino.lance.common.config.LanceConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Integration test for Lance Table Version REST API (Register Pattern).
 *
 * <p>Tests the new REST API endpoints: - POST /lance/v1/table/{id}/version/create - GET
 * /lance/v1/table/{id}/version/latest - GET /lance/v1/table/{id}/version/{version} - GET
 * /lance/v1/table/{id}/version/{version}/exists - GET /lance/v1/table/{id}/version/list
 *
 * <p>DISABLED: Needs database schema auto-creation and REST service startup verification.
 */
@org.junit.jupiter.api.Disabled(
    "Needs database schema auto-creation and REST service startup verification")
public class LanceTableVersionIT extends BaseIT {

  private static final Logger LOG = LoggerFactory.getLogger(LanceTableVersionIT.class);

  private static final TestDatabaseName LANCE_VERSION_DB =
      TestDatabaseName.PG_LANCE_MANIFEST_STORE_IT;

  private PostgreSQLContainer pgContainer;
  private String pgJdbcUrl;
  private String pgSchemaName;
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Override
  @BeforeAll
  public void startIntegrationTest() throws Exception {
    // Start PostgreSQL container
    containerSuite.startPostgreSQLContainer(LANCE_VERSION_DB);
    pgContainer = containerSuite.getPostgreSQLContainer();

    // Create schema and initialize tables
    pgSchemaName = RandomStringUtils.secure().nextAlphabetic(10);
    initLanceTableVersionDatabase();

    // Reset the singleton to allow fresh initialization
    org.apache.gravitino.lance.common.session.ManifestStoreSqlSessionFactoryHelper.getInstance()
        .reset();

    // Configure ManifestStore JDBC URL in custom configs
    String manifestStoreJdbcUrl = pgJdbcUrl + "?currentSchema=" + pgSchemaName;
    registerCustomConfigs(
        ImmutableMap.of(
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_URL_KEY,
            manifestStoreJdbcUrl,
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_DRIVER_KEY,
            pgContainer.getDriverClassName(LANCE_VERSION_DB),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_USER_KEY,
            pgContainer.getUsername(),
            LANCE_CONFIG_PREFIX + LanceConfig.MANIFEST_STORE_JDBC_PASSWORD_KEY,
            pgContainer.getPassword()));

    super.ignoreLanceAuxRestService = false;
    super.startIntegrationTest();
  }

  @AfterAll
  public void cleanup() throws Exception {
    super.stopIntegrationTest();
  }

  @Test
  public void testCreateTableVersion_Success() throws Exception {
    String tableId = "test_table_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey = UUID.randomUUID().toString();

    // Create version via REST API
    String url = getTableVersionBaseUrl(tableId) + "/create";
    String requestBody =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\",\"manifest_size\":1024,\"e_tag\":\"etag123\",\"naming_scheme\":\"{version}.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey);

    int status = sendPostRequest(url, requestBody);
    Assertions.assertEquals(200, status, "Create version should succeed");

    // Verify response
    String response = sendGetRequest(url.replace("/create", "/latest"));
    Assertions.assertNotNull(response);
    JsonNode json = objectMapper.readTree(response);
    Assertions.assertEquals(1L, json.get("version").asLong());
    Assertions.assertEquals(tableId, json.get("table_id").asText());
    Assertions.assertFalse(json.get("idempotent").asBoolean());
  }

  @Test
  public void testCreateTableVersion_Idempotency() throws Exception {
    String tableId = "idempotent_table_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey = "fixed_idempotency_key_" + UUID.randomUUID().toString().substring(0, 8);

    String url = getTableVersionBaseUrl(tableId) + "/create";
    String requestBody =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\",\"manifest_size\":1024,\"e_tag\":\"etag123\",\"naming_scheme\":\"{version}.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey);

    // First request
    int status1 = sendPostRequest(url, requestBody);
    Assertions.assertEquals(200, status1);

    // Second request with same idempotency key - should return same result
    int status2 = sendPostRequest(url, requestBody);
    Assertions.assertEquals(200, status2);

    // Verify idempotent flag
    String response = sendGetRequest(getTableVersionBaseUrl(tableId) + "/latest");
    JsonNode json = objectMapper.readTree(response);
    Assertions.assertEquals(idempotencyKey, json.get("idempotency_key").asText());

    // Verify only one record in database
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
      Assertions.assertEquals(1, rs.getInt(1), "Idempotent request should not create duplicate");
      rs.close();
      stmt.close();
    }
  }

  @Test
  public void testCreateTableVersion_VersionConflict() throws Exception {
    String tableId = "conflict_table_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey1 = UUID.randomUUID().toString();
    String idempotencyKey2 = UUID.randomUUID().toString();

    String url = getTableVersionBaseUrl(tableId) + "/create";

    // Create version 1 with first idempotency key
    String requestBody1 =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\",\"manifest_size\":1024,\"e_tag\":\"etag1\",\"naming_scheme\":\"{version}.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey1);

    int status1 = sendPostRequest(url, requestBody1);
    Assertions.assertEquals(200, status1);

    // Try to create version 1 with different idempotency key - should conflict
    String requestBody2 =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\",\"manifest_size\":1024,\"e_tag\":\"etag2\",\"naming_scheme\":\"{version}.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey2);

    int status2 = sendPostRequest(url, requestBody2);
    Assertions.assertEquals(409, status2, "Version conflict should return 409");
  }

  @Test
  public void testGetLatestVersion() throws Exception {
    String tableId = "latest_table_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1 and 2
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());

    // Get latest version
    String url = getTableVersionBaseUrl(tableId) + "/latest";
    String response = sendGetRequest(url);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    Assertions.assertEquals(2L, json.get("version").asLong(), "Latest version should be 2");
  }

  @Test
  public void testGetSpecificVersion() throws Exception {
    String tableId = "specific_table_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1, 2, 3
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());
    createVersion(tableId, 3, UUID.randomUUID().toString());

    // Get version 2
    String url = getTableVersionBaseUrl(tableId) + "/2";
    String response = sendGetRequest(url);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    Assertions.assertEquals(2L, json.get("version").asLong(), "Should get version 2");
  }

  @Test
  public void testVersionExists() throws Exception {
    String tableId = "exists_table_" + UUID.randomUUID().toString().substring(0, 8);

    // Create version 1
    createVersion(tableId, 1, UUID.randomUUID().toString());

    // Check version 1 exists
    String url1 = getTableVersionBaseUrl(tableId) + "/1/exists";
    String response1 = sendGetRequest(url1);
    Assertions.assertNotNull(response1);
    Assertions.assertTrue(response1.contains("\"exists\": true") || response1.contains("true"));

    // Check version 999 does not exist
    String url999 = getTableVersionBaseUrl(tableId) + "/999/exists";
    String response999 = sendGetRequest(url999);
    Assertions.assertNotNull(response999);
    Assertions.assertTrue(
        response999.contains("\"exists\": false") || response999.contains("false"));
  }

  @Test
  public void testListVersions() throws Exception {
    String tableId = "list_table_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1, 2, 3
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());
    createVersion(tableId, 3, UUID.randomUUID().toString());

    // List versions
    String url = getTableVersionBaseUrl(tableId) + "/list";
    String response = sendGetRequest(url);
    Assertions.assertNotNull(response);

    JsonNode json = objectMapper.readTree(response);
    JsonNode versions = json.get("versions");
    Assertions.assertTrue(versions.isArray());
    Assertions.assertEquals(3, versions.size(), "Should have 3 versions");

    // Verify versions are in descending order (latest first)
    Assertions.assertEquals(3L, versions.get(0).get("version").asLong());
    Assertions.assertEquals(2L, versions.get(1).get("version").asLong());
    Assertions.assertEquals(1L, versions.get(2).get("version").asLong());
  }

  @Test
  public void testNotFoundForNonExistentTable() throws Exception {
    String tableId = "nonexistent_table_" + UUID.randomUUID().toString().substring(0, 8);

    String url = getTableVersionBaseUrl(tableId) + "/latest";
    int status = sendGetRequestStatus(url);
    Assertions.assertEquals(404, status, "Non-existent table should return 404");
  }

  @Test
  public void testBadRequestInvalidVersion() throws Exception {
    String tableId = "invalid_table_" + UUID.randomUUID().toString().substring(0, 8);

    String url = getTableVersionBaseUrl(tableId) + "/create";
    // Invalid: negative version
    String requestBody =
        "{\"version\":-1,\"manifest_path\":\"s3://bucket/path\",\"idempotency_key\":\"test\",\"created_by\":\"test\"}";

    int status = sendPostRequest(url, requestBody);
    Assertions.assertEquals(400, status, "Invalid version should return 400");
  }

  @Test
  public void testDatabaseVerification() throws Exception {
    // Verify database table exists with correct schema
    try (Connection conn =
        DriverManager.getConnection(
            pgJdbcUrl + "?currentSchema=" + pgSchemaName,
            pgContainer.getUsername(),
            pgContainer.getPassword())) {

      Statement stmt = conn.createStatement();

      // Check lance_table_version table exists
      ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'lance_table_version'");
      rs.next();
      Assertions.assertEquals(1, rs.getInt(1), "lance_table_version table should exist");

      // Check required columns exist
      rs =
          stmt.executeQuery(
              "SELECT column_name FROM information_schema.columns WHERE table_schema = '"
                  + pgSchemaName
                  + "' AND table_name = 'lance_table_version'");

      java.util.Set<String> columns = new java.util.HashSet<>();
      while (rs.next()) {
        columns.add(rs.getString(1));
      }

      Assertions.assertTrue(columns.contains("table_id"), "Should have table_id column");
      Assertions.assertTrue(columns.contains("version"), "Should have version column");
      Assertions.assertTrue(columns.contains("manifest_path"), "Should have manifest_path column");
      Assertions.assertTrue(
          columns.contains("idempotency_key"), "Should have idempotency_key column");
      Assertions.assertTrue(columns.contains("status"), "Should have status column");
      Assertions.assertTrue(columns.contains("commit_time"), "Should have commit_time column");

      rs.close();
      stmt.close();
    }
  }

  // ================== Helper Methods ==================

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

  private String getTableVersionBaseUrl(String tableId) {
    return String.format(
        "http://localhost:%d/lance/v1/table/%s/version", getLanceRESTServerPort(), tableId);
  }

  private void createVersion(String tableId, long version, String idempotencyKey) throws Exception {
    String url = getTableVersionBaseUrl(tableId) + "/create";
    String requestBody =
        String.format(
            "{\"version\":%d,\"manifest_path\":\"s3://bucket/path/%d.manifest\",\"manifest_size\":1024,\"e_tag\":\"etag%d\",\"naming_scheme\":\"{version}.manifest\",\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            version, version, version, idempotencyKey);

    int status = sendPostRequest(url, requestBody);
    Assertions.assertEquals(200, status, "Create version " + version + " should succeed");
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
}
