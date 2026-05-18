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
package org.apache.gravitino.lance.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Unit tests for CreateTableVersionRequest and CreateTableVersionResponse. */
class TestCreateTableVersionModels {

  // ==================== CreateTableVersionRequest Tests ====================

  @Test
  void testRequestBuilderSuccess() {
    Map<String, String> metadata = new HashMap<>();
    metadata.put("operation", "append");
    metadata.put("job_id", "spark-001");

    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(11L)
            .manifestPath("s3://bucket/table/_versions/11.manifest")
            .manifestSize(1024L)
            .eTag("etag-abc123")
            .namingScheme("{version}.manifest")
            .metadata(metadata)
            .idempotencyKey("job-123-attempt-1")
            .createdBy("spark-job-001")
            .build();

    assertNotNull(request);
    assertEquals(11L, request.getVersion());
    assertEquals("s3://bucket/table/_versions/11.manifest", request.getManifestPath());
    assertEquals(1024L, request.getManifestSize());
    assertEquals("etag-abc123", request.getETag());
    assertEquals("{version}.manifest", request.getNamingScheme());
    assertEquals(metadata, request.getMetadata());
    assertEquals("job-123-attempt-1", request.getIdempotencyKey());
    assertEquals("spark-job-001", request.getCreatedBy());
  }

  @Test
  void testRequestBuilderMinimal() {
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder().version(1L).manifestPath("/path/to/1.manifest").build();

    assertNotNull(request);
    assertEquals(1L, request.getVersion());
    assertEquals("/path/to/1.manifest", request.getManifestPath());
  }

  @Test
  void testRequestValidationMissingVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().manifestPath("/path").build());
  }

  @Test
  void testRequestValidationNullVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(null).manifestPath("/path").build());
  }

  @Test
  void testRequestValidationNegativeVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(-1L).manifestPath("/path").build());
  }

  @Test
  void testRequestValidationZeroVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(0L).manifestPath("/path").build());
  }

  @Test
  void testRequestValidationMissingManifestPath() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(1L).build());
  }

  @Test
  void testRequestValidationBlankManifestPath() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(1L).manifestPath("").build());
  }

  @Test
  void testRequestSetters() {
    CreateTableVersionRequest request = new CreateTableVersionRequest();

    request.setVersion(1L);
    request.setManifestPath("/path");
    request.setManifestSize(100L);
    request.setETag("etag");
    request.setNamingScheme("scheme");
    request.setMetadata(new HashMap<>());
    request.setIdempotencyKey("key");
    request.setCreatedBy("user");

    assertEquals(1L, request.getVersion());
    assertEquals("/path", request.getManifestPath());
    assertEquals(100L, request.getManifestSize());
    assertEquals("etag", request.getETag());
    assertEquals("scheme", request.getNamingScheme());
    assertEquals("key", request.getIdempotencyKey());
    assertEquals("user", request.getCreatedBy());
  }

  @Test
  void testRequestValidateMethod() {
    CreateTableVersionRequest request = new CreateTableVersionRequest();
    request.setVersion(1L);
    request.setManifestPath("/path");

    // Should not throw
    request.validate();

    // Invalid cases
    CreateTableVersionRequest invalid = new CreateTableVersionRequest();
    assertThrows(IllegalArgumentException.class, invalid::validate);
  }

  // ==================== CreateTableVersionResponse Tests ====================

  @Test
  void testResponseBuilderSuccess() {
    Map<String, String> metadata = new HashMap<>();
    metadata.put("operation", "append");

    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .id(100L)
            .tableId("catalog.schema.table")
            .version(11L)
            .manifestPath("s3://bucket/table/_versions/11.manifest")
            .manifestSize(1024L)
            .eTag("etag-abc123")
            .namingScheme("{version}.manifest")
            .metadata(metadata)
            .status("created")
            .commitTime(1704067200000L)
            .createdBy("spark-job-001")
            .idempotencyKey("job-123-attempt-1")
            .idempotent(false)
            .build();

    assertNotNull(response);
    assertEquals(100L, response.getId());
    assertEquals("catalog.schema.table", response.getTableId());
    assertEquals(11L, response.getVersion());
    assertEquals("s3://bucket/table/_versions/11.manifest", response.getManifestPath());
    assertEquals(1024L, response.getManifestSize());
    assertEquals("etag-abc123", response.getETag());
    assertEquals("{version}.manifest", response.getNamingScheme());
    assertEquals(metadata, response.getMetadata());
    assertEquals("created", response.getStatus());
    assertEquals(1704067200000L, response.getCommitTime());
    assertEquals("spark-job-001", response.getCreatedBy());
    assertEquals("job-123-attempt-1", response.getIdempotencyKey());
    assertFalse(response.isIdempotent());
  }

  @Test
  void testResponseBuilderIdempotent() {
    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .tableId("table")
            .version(1L)
            .manifestPath("/path")
            .idempotent(true)
            .build();

    assertTrue(response.isIdempotent());
  }

  @Test
  void testResponseBuilderNotIdempotent() {
    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .tableId("table")
            .version(1L)
            .manifestPath("/path")
            .idempotent(false)
            .build();

    assertFalse(response.isIdempotent());
  }

  @Test
  void testResponseSetters() {
    CreateTableVersionResponse response = new CreateTableVersionResponse();

    response.setId(1L);
    response.setTableId("table");
    response.setVersion(1L);
    response.setManifestPath("/path");
    response.setManifestSize(100L);
    response.setETag("etag");
    response.setNamingScheme("scheme");
    response.setMetadata(new HashMap<>());
    response.setStatus("created");
    response.setCommitTime(System.currentTimeMillis());
    response.setCreatedBy("user");
    response.setIdempotencyKey("key");
    response.setIdempotent(true);

    assertEquals(1L, response.getId());
    assertEquals("table", response.getTableId());
    assertEquals(1L, response.getVersion());
    assertTrue(response.isIdempotent());
  }

  @Test
  void testResponseLegacyCompatibilityCreatedAt() {
    long time = 1704067200000L;
    CreateTableVersionResponse response = new CreateTableVersionResponse();

    response.setCreatedAt(time);
    assertEquals(time, response.getCommitTime());
    assertEquals(time, response.getCreatedAt());

    response.setCommitTime(time + 1000);
    assertEquals(time + 1000, response.getCreatedAt());
  }

  @Test
  void testResponseLegacyCompatibilityRequestId() {
    CreateTableVersionResponse response = new CreateTableVersionResponse();

    response.setRequestId("request-123");
    assertEquals("request-123", response.getIdempotencyKey());
    assertEquals("request-123", response.getRequestId());

    response.setIdempotencyKey("new-key");
    assertEquals("new-key", response.getRequestId());
  }

  @Test
  void testResponseMinimalBuild() {
    CreateTableVersionResponse response =
        CreateTableVersionResponse.builder()
            .tableId("table")
            .version(1L)
            .manifestPath("/path")
            .build();

    assertNotNull(response);
    assertEquals("table", response.getTableId());
    assertEquals(1L, response.getVersion());
    assertEquals("/path", response.getManifestPath());
  }
}
