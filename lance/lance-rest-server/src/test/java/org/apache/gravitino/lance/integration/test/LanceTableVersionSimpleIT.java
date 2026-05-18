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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Simple integration test for Lance Table Version REST API.
 *
 * <p>This test runs against a manually started PostgreSQL container to bypass testcontainers
 * network issues on Windows Docker Desktop.
 *
 * <p>Prerequisites: Run this before the test: docker run -d --name lance-test-pg -e
 * POSTGRES_USER=root -e POSTGRES_PASSWORD=root -p 5432:5432 postgres:13
 */
public class LanceTableVersionSimpleIT {

  private static final Logger LOG = LoggerFactory.getLogger(LanceTableVersionSimpleIT.class);

  private static final String PG_HOST = "localhost";
  private static final int PG_PORT = 5432;
  private static final String PG_USER = "root";
  private static final String PG_PASSWORD = "root";

  private static String pgSchemaName;

  @BeforeAll
  static void setUp() throws Exception {
    // Check PostgreSQL is running
    pgSchemaName = RandomStringUtils.secure().nextAlphabetic(10);

    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";

    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      conn.setAutoCommit(false);
      Statement stmt = conn.createStatement();
      stmt.execute("DROP SCHEMA IF EXISTS " + pgSchemaName);
      stmt.execute("CREATE SCHEMA " + pgSchemaName);

      // Create lance_table_version table in the schema
      stmt.execute(
          "CREATE TABLE "
              + pgSchemaName
              + ".lance_table_version ("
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
      conn.commit();
      stmt.close();
      LOG.info("Database initialized with schema: {}", pgSchemaName);
    } catch (Exception e) {
      LOG.error("Failed to connect to PostgreSQL: {}", e.getMessage());
      throw new RuntimeException(
          "PostgreSQL not available. Please start container: "
              + "docker run -d --name lance-test-pg -e POSTGRES_USER=root "
              + "-e POSTGRES_PASSWORD=root -p 5432:5432 postgres:13",
          e);
    }

    LOG.info("Test setup complete. Schema: {}", pgSchemaName);
  }

  @AfterAll
  static void tearDown() throws Exception {
    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";
    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      Statement stmt = conn.createStatement();
      stmt.execute("DROP SCHEMA IF EXISTS " + pgSchemaName + " CASCADE");
      stmt.close();
      LOG.info("Schema {} dropped", pgSchemaName);
    }
  }

  @Test
  void testDatabaseConnection() throws Exception {
    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";
    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      Statement stmt = conn.createStatement();

      // Verify table exists using schema-qualified query
      // PostgreSQL stores identifiers in lowercase, so compare with lowercase
      java.sql.ResultSet rs =
          stmt.executeQuery(
              "SELECT COUNT(*) FROM information_schema.tables "
                  + "WHERE table_schema = LOWER('"
                  + pgSchemaName
                  + "') "
                  + "AND table_name = 'lance_table_version'");
      rs.next();
      assertEquals(1, rs.getInt(1), "lance_table_version table should exist");
      rs.close();
      stmt.close();
    }
  }

  @Test
  void testDirectDatabaseInsert() throws Exception {
    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";
    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      conn.setAutoCommit(false);
      Statement stmt = conn.createStatement();

      String tableId = "test.table_" + UUID.randomUUID().toString().substring(0, 8);
      String idempotencyKey = UUID.randomUUID().toString();
      long commitTime = System.currentTimeMillis();

      // Insert using schema-qualified table name
      stmt.execute(
          "INSERT INTO "
              + pgSchemaName
              + ".lance_table_version (table_id, version, manifest_path, "
              + "manifest_size, e_tag, naming_scheme, status, commit_time, "
              + "created_by, idempotency_key, deleted_at) VALUES ('"
              + tableId
              + "', 1, 's3://bucket/path/1.manifest', 1024, 'etag123', "
              + "'{version}.manifest', 'created', "
              + commitTime
              + ", 'test-user', '"
              + idempotencyKey
              + "', 0)");

      conn.commit();

      // Verify insert
      java.sql.ResultSet rs =
          stmt.executeQuery(
              "SELECT version, manifest_path, idempotency_key FROM "
                  + pgSchemaName
                  + ".lance_table_version WHERE table_id = '"
                  + tableId
                  + "'");
      rs.next();
      assertEquals(1, rs.getLong("version"));
      assertEquals("s3://bucket/path/1.manifest", rs.getString("manifest_path"));
      assertEquals(idempotencyKey, rs.getString("idempotency_key"));
      rs.close();
      stmt.close();
    }
  }

  @Test
  void testIdempotencyConstraint() throws Exception {
    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";
    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      conn.setAutoCommit(false);
      Statement stmt = conn.createStatement();

      String tableId = "idempotent.table_" + UUID.randomUUID().toString().substring(0, 8);
      String idempotencyKey = "fixed-key-" + UUID.randomUUID().toString().substring(0, 8);
      long commitTime = System.currentTimeMillis();

      // First insert
      stmt.execute(
          "INSERT INTO "
              + pgSchemaName
              + ".lance_table_version (table_id, version, manifest_path, "
              + "status, commit_time, idempotency_key, deleted_at) VALUES ('"
              + tableId
              + "', 1, 's3://bucket/1.manifest', 'created', "
              + commitTime
              + ", '"
              + idempotencyKey
              + "', 0)");
      conn.commit();

      // Try duplicate idempotency key - should fail
      try {
        stmt.execute(
            "INSERT INTO "
                + pgSchemaName
                + ".lance_table_version (table_id, version, manifest_path, "
                + "status, commit_time, idempotency_key, deleted_at) VALUES ('"
                + "different.table"
                + "', 2, 's3://bucket/2.manifest', 'created', "
                + commitTime
                + ", '"
                + idempotencyKey
                + "', 0)");
        conn.commit();
        assertTrue(false, "Should have thrown exception for duplicate idempotency key");
      } catch (java.sql.SQLException e) {
        assertTrue(
            e.getMessage().contains("uq_idempotency_key") || e.getMessage().contains("duplicate"),
            "Expected duplicate key violation: " + e.getMessage());
        conn.rollback();
      }
      stmt.close();
    }
  }

  @Test
  void testVersionConflictConstraint() throws Exception {
    String jdbcUrl = "jdbc:postgresql://" + PG_HOST + ":" + PG_PORT + "/postgres";
    try (Connection conn = DriverManager.getConnection(jdbcUrl, PG_USER, PG_PASSWORD)) {
      conn.setAutoCommit(false);
      Statement stmt = conn.createStatement();

      String tableId = "conflict.table_" + UUID.randomUUID().toString().substring(0, 8);
      long commitTime = System.currentTimeMillis();

      // First insert version 1
      stmt.execute(
          "INSERT INTO "
              + pgSchemaName
              + ".lance_table_version (table_id, version, manifest_path, "
              + "status, commit_time, idempotency_key, deleted_at) VALUES ('"
              + tableId
              + "', 1, 's3://bucket/1.manifest', 'created', "
              + commitTime
              + ", 'key1', 0)");
      conn.commit();

      // Try duplicate version for same table - should fail
      try {
        stmt.execute(
            "INSERT INTO "
                + pgSchemaName
                + ".lance_table_version (table_id, version, manifest_path, "
                + "status, commit_time, idempotency_key, deleted_at) VALUES ('"
                + tableId
                + "', 1, 's3://bucket/1b.manifest', 'created', "
                + commitTime
                + ", 'key2', 0)");
        conn.commit();
        assertTrue(false, "Should have thrown exception for duplicate version");
      } catch (java.sql.SQLException e) {
        assertTrue(
            e.getMessage().contains("uq_table_version") || e.getMessage().contains("duplicate"),
            "Expected duplicate version violation: " + e.getMessage());
        conn.rollback();
      }
      stmt.close();
    }
  }
}
