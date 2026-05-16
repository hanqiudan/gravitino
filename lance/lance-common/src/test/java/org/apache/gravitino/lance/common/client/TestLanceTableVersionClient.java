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
package org.apache.gravitino.lance.common.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.junit.jupiter.api.Test;

/** Unit tests for LanceTableVersionClient (basic tests without HTTP server). */
class TestLanceTableVersionClient {

  @Test
  void testClientConstruction() {
    LanceTableVersionClient client = new LanceTableVersionClient("http://localhost:9101");
    assertNotNull(client);

    // Test with trailing slash
    LanceTableVersionClient client2 = new LanceTableVersionClient("http://localhost:9101/");
    assertNotNull(client2);
  }

  @Test
  void testClientConstructionWithTimeouts() {
    LanceTableVersionClient client = new LanceTableVersionClient("http://localhost:9101", 1000, 5000);
    assertNotNull(client);
  }

  @Test
  void testCreateTableVersionRequestBuilder() {
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .manifestSize(1024L)
            .eTag("etag123")
            .namingScheme("{version}.manifest")
            .idempotencyKey("job-123")
            .createdBy("test-user")
            .build();

    assertEquals(1L, request.getVersion());
    assertEquals("s3://bucket/path/1.manifest", request.getManifestPath());
    assertEquals(1024L, request.getManifestSize());
    assertEquals("etag123", request.getETag());
    assertEquals("{version}.manifest", request.getNamingScheme());
    assertEquals("job-123", request.getIdempotencyKey());
    assertEquals("test-user", request.getCreatedBy());
  }

  @Test
  void testCreateTableVersionRequestValidation() {
    // Missing manifestPath
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(1L).build());

    // Invalid version (null)
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().manifestPath("/path").build());

    // Invalid version (negative)
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(-1L).manifestPath("/path").build());
  }

  @Test
  void testCreateTableVersionResponseBuilder() {
    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .id(100L)
            .tableId("catalog.schema.table")
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .manifestSize(1024L)
            .eTag("etag123")
            .namingScheme("{version}.manifest")
            .status("created")
            .commitTime(1704067200000L)
            .idempotencyKey("job-123")
            .createdBy("test-user")
            .idempotent(false)
            .build();

    assertEquals(100L, response.getId());
    assertEquals("catalog.schema.table", response.getTableId());
    assertEquals(1L, response.getVersion());
    assertEquals("s3://bucket/path/1.manifest", response.getManifestPath());
    assertEquals(1024L, response.getManifestSize());
    assertEquals("etag123", response.getETag());
    assertEquals("{version}.manifest", response.getNamingScheme());
    assertEquals("created", response.getStatus());
    assertEquals(1704067200000L, response.getCommitTime());
    assertEquals("job-123", response.getIdempotencyKey());
    assertEquals("test-user", response.getCreatedBy());
    assertFalse(response.isIdempotent());
  }

  @Test
  void testCreateTableVersionResponseIdempotent() {
    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .tableId("catalog.schema.table")
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .idempotent(true)
            .build();

    assertTrue(response.isIdempotent());
  }

  @Test
  void testVersionConflictExceptionConstruction() {
    LanceTableVersionClient.VersionConflictException ex =
        new LanceTableVersionClient.VersionConflictException(
            "Table version 1 already exists", 409, "{\"error\":\"conflict\",\"retryable\":true}");

    assertEquals("Table version 1 already exists", ex.getMessage());
    assertEquals(409, ex.getStatusCode());
    assertTrue(ex.isRetryable());
  }

  @Test
  void testVersionConflictExceptionNotRetryable() {
    LanceTableVersionClient.VersionConflictException ex =
        new LanceTableVersionClient.VersionConflictException(
            "Table version 1 already exists", 409, "{\"error\":\"conflict\",\"retryable\":false}");

    assertFalse(ex.isRetryable());
  }

  @Test
  void testVersionConflictExceptionGetCurrentVersion() {
    LanceTableVersionClient.VersionConflictException ex =
        new LanceTableVersionClient.VersionConflictException(
            "Table version 1 already exists",
            409,
            "{\"error\":\"conflict\",\"currentLatestVersion\":10}");

    assertEquals(10L, ex.getCurrentLatestVersion());
  }

  @Test
  void testVersionConflictExceptionGetCurrentVersionNull() {
    LanceTableVersionClient.VersionConflictException ex =
        new LanceTableVersionClient.VersionConflictException(
            "Table version 1 already exists", 409, "{\"error\":\"conflict\"}");

    assertNull(ex.getCurrentLatestVersion());
  }

  @Test
  void testVersionConflictExceptionNullResponseBody() {
    LanceTableVersionClient.VersionConflictException ex =
        new LanceTableVersionClient.VersionConflictException("Conflict", 409, null);

    assertNull(ex.getResponseBody());
    assertFalse(ex.isRetryable());
    assertNull(ex.getCurrentLatestVersion());
  }

  // Note: HTTP integration tests require a running Lance REST Server
  // Those tests are covered by LanceTableVersionIT integration tests
}