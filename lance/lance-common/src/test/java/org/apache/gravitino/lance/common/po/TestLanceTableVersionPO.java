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
package org.apache.gravitino.lance.common.po;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Unit tests for LanceTableVersionPO. */
class TestLanceTableVersionPO {

  @Test
  void testBuilderSuccess() {
    long now = System.currentTimeMillis();
    LanceTableVersionPO po =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("catalog.schema.table")
            .withVersion(11L)
            .withManifestPath("s3://bucket/table/_versions/11.manifest")
            .withManifestSize(1024L)
            .withETag("etag-abc123")
            .withNamingScheme("{version}.manifest")
            .withMetadata("{\"operation\":\"append\"}")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withCommitTime(now)
            .withCreatedBy("spark-job-001")
            .withIdempotencyKey("job-123-attempt-1")
            .withDeletedAt(0L)
            .build();

    assertNotNull(po);
    assertEquals(100L, po.getId());
    assertEquals("catalog.schema.table", po.getTableId());
    assertEquals(11L, po.getVersion());
    assertEquals("s3://bucket/table/_versions/11.manifest", po.getManifestPath());
    assertEquals(1024L, po.getManifestSize());
    assertEquals("etag-abc123", po.getETag());
    assertEquals("{version}.manifest", po.getNamingScheme());
    assertEquals("{\"operation\":\"append\"}", po.getMetadata());
    assertEquals("created", po.getStatus());
    assertEquals(now, po.getCommitTime());
    assertEquals("spark-job-001", po.getCreatedBy());
    assertEquals("job-123-attempt-1", po.getIdempotencyKey());
    assertEquals(0L, po.getDeletedAt());
  }

  @Test
  void testBuilderDefaults() {
    LanceTableVersionPO po =
        LanceTableVersionPO.builder()
            .withTableId("catalog.schema.table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/1.manifest")
            .withDeletedAt(0L)
            .build();

    assertNotNull(po);
    assertEquals("created", po.getStatus(), "Default status should be CREATED");
    assertNotNull(po.getCommitTime(), "Commit time should be auto-generated");
    assertEquals(0L, po.getDeletedAt());
  }

  @Test
  void testBuilderValidationMissingTableId() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LanceTableVersionPO.builder()
                .withVersion(1L)
                .withManifestPath("/path")
                .withDeletedAt(0L)
                .build());
  }

  @Test
  void testBuilderValidationMissingVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LanceTableVersionPO.builder()
                .withTableId("table")
                .withManifestPath("/path")
                .withDeletedAt(0L)
                .build());
  }

  @Test
  void testBuilderValidationMissingManifestPath() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LanceTableVersionPO.builder()
                .withTableId("table")
                .withVersion(1L)
                .withDeletedAt(0L)
                .build());
  }

  @Test
  void testBuilderValidationMissingDeletedAt() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LanceTableVersionPO.builder()
                .withTableId("table")
                .withVersion(1L)
                .withManifestPath("/path")
                .build());
  }

  @Test
  void testStatusEnum() {
    assertEquals("created", LanceTableVersionPO.Status.CREATED.getValue());
    assertEquals("deleted", LanceTableVersionPO.Status.DELETED.getValue());

    assertEquals(
        LanceTableVersionPO.Status.CREATED, LanceTableVersionPO.Status.fromValue("created"));
    assertEquals(
        LanceTableVersionPO.Status.DELETED, LanceTableVersionPO.Status.fromValue("deleted"));
    assertEquals(
        LanceTableVersionPO.Status.CREATED, LanceTableVersionPO.Status.fromValue("unknown"));
  }

  @Test
  void testLegacyCompatibilityCreatedAt() {
    long time = System.currentTimeMillis();
    LanceTableVersionPO po =
        LanceTableVersionPO.builder()
            .withTableId("table")
            .withVersion(1L)
            .withManifestPath("/path")
            .withCreatedAt(time)
            .withDeletedAt(0L)
            .build();

    assertEquals(time, po.getCommitTime());
    assertEquals(time, po.getCreatedAt()); // Legacy getter
  }

  @Test
  void testLegacyCompatibilityRequestId() {
    LanceTableVersionPO po =
        LanceTableVersionPO.builder()
            .withTableId("table")
            .withVersion(1L)
            .withManifestPath("/path")
            .withRequestId("request-123")
            .withDeletedAt(0L)
            .build();

    assertEquals("request-123", po.getIdempotencyKey());
    assertEquals("request-123", po.getRequestId()); // Legacy getter
  }

  @Test
  void testSetters() {
    LanceTableVersionPO po = new LanceTableVersionPO();

    po.setId(1L);
    po.setTableId("table");
    po.setVersion(1L);
    po.setManifestPath("/path");
    po.setManifestSize(100L);
    po.setETag("etag");
    po.setNamingScheme("scheme");
    po.setMetadata("meta");
    po.setStatus("created");
    po.setCommitTime(System.currentTimeMillis());
    po.setCreatedBy("user");
    po.setIdempotencyKey("key");
    po.setDeletedAt(0L);

    assertEquals(1L, po.getId());
    assertEquals("table", po.getTableId());
    assertEquals(1L, po.getVersion());
  }

  @Test
  void testEqualsAndHashCode() {
    long time = System.currentTimeMillis();
    LanceTableVersionPO po1 =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("table")
            .withVersion(1L)
            .withManifestPath("/path")
            .withManifestSize(100L)
            .withETag("etag")
            .withNamingScheme("scheme")
            .withMetadata("meta")
            .withStatus("created")
            .withCommitTime(time)
            .withCreatedBy("user")
            .withIdempotencyKey("key")
            .withDeletedAt(0L)
            .build();

    LanceTableVersionPO po2 =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("table")
            .withVersion(1L)
            .withManifestPath("/path")
            .withManifestSize(100L)
            .withETag("etag")
            .withNamingScheme("scheme")
            .withMetadata("meta")
            .withStatus("created")
            .withCommitTime(time)
            .withCreatedBy("user")
            .withIdempotencyKey("key")
            .withDeletedAt(0L)
            .build();

    assertEquals(po1, po2);
    assertEquals(po1.hashCode(), po2.hashCode());
  }

  @Test
  void testNotEquals() {
    LanceTableVersionPO po1 =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("table1")
            .withVersion(1L)
            .withManifestPath("/path")
            .withDeletedAt(0L)
            .build();

    LanceTableVersionPO po2 =
        LanceTableVersionPO.builder()
            .withId(200L)
            .withTableId("table2")
            .withVersion(2L)
            .withManifestPath("/path")
            .withDeletedAt(0L)
            .build();

    assertFalse(po1.equals(po2));
  }
}
