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
package org.apache.gravitino.lance.service.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import org.apache.gravitino.lance.common.service.LanceTableVersionService;
import org.apache.gravitino.lance.common.service.impl.LanceTableVersionServiceImpl;
import org.apache.gravitino.lance.common.session.ManifestStoreSqlSessionFactoryHelper;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit test for LanceTableVersionOperations REST endpoints using embedded H2 database.
 *
 * <p>This test verifies the REST API layer works correctly without requiring Docker.
 */
class TestLanceTableVersionOperations extends JerseyTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  @Override
  protected ResourceConfig configure() {
    enable(TestProperties.LOG_TRAFFIC);
    enable(TestProperties.DUMP_ENTITY);

    ResourceConfig config = new ResourceConfig();

    // Initialize service with H2
    LanceTableVersionService versionService =
        new LanceTableVersionServiceImpl(
            ManifestStoreSqlSessionFactoryHelper.getInstance().getSqlSessionFactory());

    // Register the REST operations
    LanceTableVersionOperations operations = new LanceTableVersionOperations(versionService);
    config.register(operations);

    return config;
  }

  @BeforeAll
  static void setUpDatabase() throws Exception {
    // Reset the singleton
    ManifestStoreSqlSessionFactoryHelper.getInstance().reset();

    // Initialize with H2 embedded database
    String h2Url = "jdbc:h2:mem:test_db;DB_CLOSE_DELAY=-1;MODE=MySQL";
    String driver = "org.h2.Driver";
    String user = "sa";
    String password = "";

    ManifestStoreSqlSessionFactoryHelper.getInstance().init(h2Url, driver, user, password);

    // Create the table schema
    try (Connection conn = DriverManager.getConnection(h2Url, user, password)) {
      Statement stmt = conn.createStatement();

      // Create lance_table_version table (H2 syntax, compatible with MySQL mode)
      stmt.execute(
          "CREATE TABLE IF NOT EXISTS lance_table_version ("
              + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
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
    }
  }

  @AfterAll
  static void tearDownDatabase() {
    ManifestStoreSqlSessionFactoryHelper.getInstance().reset();
  }

  @BeforeEach
  void clearTable() throws Exception {
    String h2Url = "jdbc:h2:mem:test_db;DB_CLOSE_DELAY=-1";
    try (Connection conn = DriverManager.getConnection(h2Url, "sa", "")) {
      Statement stmt = conn.createStatement();
      stmt.execute("DELETE FROM lance_table_version");
      stmt.close();
    }
  }

  @Test
  void testCreateVersionSuccess() throws Exception {
    String tableId = "catalog.schema.table_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey = UUID.randomUUID().toString();

    String requestBody =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\","
                + "\"manifest_size\":1024,\"e_tag\":\"etag123\",\"naming_scheme\":\"{version}.manifest\","
                + "\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey);

    // Create version
    String response =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody))
            .readEntity(String.class);

    assertNotNull(response);
    org.apache.gravitino.lance.common.model.CreateTableVersionResponse responseObj =
        OBJECT_MAPPER.readValue(
            response, org.apache.gravitino.lance.common.model.CreateTableVersionResponse.class);

    assertEquals(1L, responseObj.getVersion());
    assertEquals(tableId, responseObj.getTableId());
    assertFalse(responseObj.isIdempotent());
  }

  @Test
  void testCreateVersionIdempotency() throws Exception {
    String tableId = "catalog.schema.idempotent_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey = "fixed-key-" + UUID.randomUUID().toString().substring(0, 8);

    String requestBody =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\","
                + "\"manifest_size\":1024,\"e_tag\":\"etag123\",\"naming_scheme\":\"{version}.manifest\","
                + "\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey);

    // First request
    javax.ws.rs.core.Response response1 =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody));

    assertEquals(200, response1.getStatus());

    // Second request with same idempotency key - should return same result
    javax.ws.rs.core.Response response2 =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody));

    assertEquals(200, response2.getStatus());

    String response2Body = response2.readEntity(String.class);
    org.apache.gravitino.lance.common.model.CreateTableVersionResponse responseObj =
        OBJECT_MAPPER.readValue(
            response2Body,
            org.apache.gravitino.lance.common.model.CreateTableVersionResponse.class);

    assertTrue(responseObj.isIdempotent());
  }

  @Test
  void testVersionConflict() throws Exception {
    String tableId = "catalog.schema.conflict_" + UUID.randomUUID().toString().substring(0, 8);
    String idempotencyKey1 = UUID.randomUUID().toString();
    String idempotencyKey2 = UUID.randomUUID().toString();

    // Create version 1 with first idempotency key
    String requestBody1 =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\","
                + "\"manifest_size\":1024,\"e_tag\":\"etag1\",\"naming_scheme\":\"{version}.manifest\","
                + "\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey1);

    javax.ws.rs.core.Response response1 =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody1));

    assertEquals(200, response1.getStatus());

    // Try to create version 1 with different idempotency key - should conflict (409)
    String requestBody2 =
        String.format(
            "{\"version\":1,\"manifest_path\":\"s3://bucket/path/1.manifest\","
                + "\"manifest_size\":1024,\"e_tag\":\"etag2\",\"naming_scheme\":\"{version}.manifest\","
                + "\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            idempotencyKey2);

    javax.ws.rs.core.Response response2 =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody2));

    assertEquals(409, response2.getStatus());
  }

  @Test
  void testGetLatestVersion() throws Exception {
    String tableId = "catalog.schema.latest_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1 and 2
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());

    // Get latest version
    String response =
        target("/lance/v1/table/" + tableId + "/version/latest").request().get(String.class);

    assertNotNull(response);
    org.apache.gravitino.lance.common.model.CreateTableVersionResponse responseObj =
        OBJECT_MAPPER.readValue(
            response, org.apache.gravitino.lance.common.model.CreateTableVersionResponse.class);

    assertEquals(2L, responseObj.getVersion());
  }

  @Test
  void testGetSpecificVersion() throws Exception {
    String tableId = "catalog.schema.specific_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1, 2, 3
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());
    createVersion(tableId, 3, UUID.randomUUID().toString());

    // Get version 2
    String response =
        target("/lance/v1/table/" + tableId + "/version/2").request().get(String.class);

    assertNotNull(response);
    org.apache.gravitino.lance.common.model.CreateTableVersionResponse responseObj =
        OBJECT_MAPPER.readValue(
            response, org.apache.gravitino.lance.common.model.CreateTableVersionResponse.class);

    assertEquals(2L, responseObj.getVersion());
  }

  @Test
  void testVersionExists() throws Exception {
    String tableId = "catalog.schema.exists_" + UUID.randomUUID().toString().substring(0, 8);

    // Create version 1
    createVersion(tableId, 1, UUID.randomUUID().toString());

    // Check version 1 exists
    String response1 =
        target("/lance/v1/table/" + tableId + "/version/1/exists").request().get(String.class);

    assertTrue(response1.contains("true"));

    // Check version 999 does not exist
    String response999 =
        target("/lance/v1/table/" + tableId + "/version/999/exists").request().get(String.class);

    assertTrue(response999.contains("false"));
  }

  @Test
  void testListVersions() throws Exception {
    String tableId = "catalog.schema.list_" + UUID.randomUUID().toString().substring(0, 8);

    // Create versions 1, 2, 3
    createVersion(tableId, 1, UUID.randomUUID().toString());
    createVersion(tableId, 2, UUID.randomUUID().toString());
    createVersion(tableId, 3, UUID.randomUUID().toString());

    // List versions
    String response =
        target("/lance/v1/table/" + tableId + "/version/list")
            .queryParam("page_size", 10)
            .request()
            .get(String.class);

    assertNotNull(response);

    // Parse as JSON object with "versions" array
    com.fasterxml.jackson.databind.JsonNode jsonNode = OBJECT_MAPPER.readTree(response);
    com.fasterxml.jackson.databind.JsonNode versionsNode = jsonNode.get("versions");

    assertTrue(versionsNode.isArray());
    assertEquals(3, versionsNode.size());
    // Verify descending order (latest first)
    assertEquals(3L, versionsNode.get(0).get("version").asLong());
    assertEquals(2L, versionsNode.get(1).get("version").asLong());
    assertEquals(1L, versionsNode.get(2).get("version").asLong());
  }

  @Test
  void testNotFoundForNonExistentTable() {
    String tableId = "catalog.schema.nonexistent_" + UUID.randomUUID().toString().substring(0, 8);

    javax.ws.rs.core.Response response =
        target("/lance/v1/table/" + tableId + "/version/latest").request().get();

    assertEquals(404, response.getStatus());
  }

  @Test
  void testBadRequestInvalidVersion() {
    String tableId = "catalog.schema.invalid_" + UUID.randomUUID().toString().substring(0, 8);

    // Invalid: negative version
    String requestBody =
        "{\"version\":-1,\"manifest_path\":\"s3://bucket/path\",\"idempotency_key\":\"test\","
            + "\"created_by\":\"test\"}";

    javax.ws.rs.core.Response response =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody));

    assertEquals(400, response.getStatus());
  }

  // Helper method
  private void createVersion(String tableId, long version, String idempotencyKey) {
    String requestBody =
        String.format(
            "{\"version\":%d,\"manifest_path\":\"s3://bucket/path/%d.manifest\","
                + "\"manifest_size\":1024,\"e_tag\":\"etag%d\",\"naming_scheme\":\"{version}.manifest\","
                + "\"idempotency_key\":\"%s\",\"created_by\":\"test-user\"}",
            version, version, version, idempotencyKey);

    javax.ws.rs.core.Response response =
        target("/lance/v1/table/" + tableId + "/version/create")
            .request()
            .post(javax.ws.rs.client.Entity.json(requestBody));

    assertEquals(200, response.getStatus(), "Create version " + version + " should succeed");
  }
}
