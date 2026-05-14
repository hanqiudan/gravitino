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
package org.apache.gravitino.lance.common.service;

import java.util.Arrays;
import java.util.List;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.mapper.ManifestStoreTableVersionMapper;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.impl.ManifestStoreTableVersionServiceImpl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Unit tests for ManifestStoreTableVersionService. */
class TestManifestStoreTableVersionService {

  private ManifestStoreTableVersionMapper mapper;
  private ManifestStoreTableVersionServiceImpl service;

  @BeforeEach
  void setUp() {
    mapper = Mockito.mock(ManifestStoreTableVersionMapper.class);
    service = new ManifestStoreTableVersionServiceImpl(mapper);
  }

  @Test
  void testCreateTableVersion_Success() {
    // Setup: no existing version
    Mockito.when(mapper.selectLatestVersionByTableId(Mockito.anyString())).thenReturn(null);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    // Create version
    ManifestStoreTableVersionPO result =
        service.createTableVersion(
            "test_namespace/test_table",
            1L,
            "s3://bucket/path/1.manifest",
            1024L,
            "etag123",
            "{version}.manifest",
            null,
            "req-001",
            "test-user");

    Assertions.assertNotNull(result);
    Assertions.assertEquals("test_namespace/test_table", result.getTableId());
    Assertions.assertEquals(1L, result.getVersion());
    Assertions.assertEquals("s3://bucket/path/1.manifest", result.getManifestPath());
    Assertions.assertEquals("committed", result.getStatus());

    Mockito.verify(mapper).insertTableVersionOnDuplicateKeyUpdate(Mockito.any());
  }

  @Test
  void testCreateTableVersion_Idempotency() {
    // Setup: existing record with same request_id
    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId("test_namespace/test_table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/path/1.manifest")
            .withRequestId("req-001")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectByRequestId("req-001")).thenReturn(existing);

    // Create version with same request_id should return existing
    ManifestStoreTableVersionPO result =
        service.createTableVersion(
            "test_namespace/test_table",
            1L,
            "s3://bucket/path/1.manifest",
            1024L,
            "etag123",
            "{version}.manifest",
            null,
            "req-001",
            "test-user");

    Assertions.assertNotNull(result);
    Assertions.assertEquals(existing.getRequestId(), result.getRequestId());

    // Should NOT call insert since idempotent
    Mockito.verify(mapper, Mockito.never()).insertTableVersionOnDuplicateKeyUpdate(Mockito.any());
  }

  @Test
  void testCreateTableVersion_Conflict() {
    // Setup: existing version 1
    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId("test_namespace/test_table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/path/1.manifest")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectLatestVersionByTableId("test_namespace/test_table"))
        .thenReturn(existing);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    // Try to create version 1 again (conflict)
    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () ->
            service.createTableVersion(
                "test_namespace/test_table",
                1L,
                "s3://bucket/path/1.manifest",
                1024L,
                "etag123",
                "{version}.manifest",
                null,
                "req-002",
                "test-user"));
  }

  @Test
  void testCreateTableVersion_VersionTooLow() {
    // Setup: existing version 5
    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId("test_namespace/test_table")
            .withVersion(5L)
            .withManifestPath("s3://bucket/path/5.manifest")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectLatestVersionByTableId("test_namespace/test_table"))
        .thenReturn(existing);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    // Try to create version 3 (lower than current latest)
    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () ->
            service.createTableVersion(
                "test_namespace/test_table",
                3L,
                "s3://bucket/path/3.manifest",
                1024L,
                "etag123",
                "{version}.manifest",
                null,
                "req-002",
                "test-user"));
  }

  @Test
  void testGetLatestVersion() {
    ManifestStoreTableVersionPO expected =
        ManifestStoreTableVersionPO.builder()
            .withTableId("test_namespace/test_table")
            .withVersion(3L)
            .withManifestPath("s3://bucket/path/3.manifest")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectLatestVersionByTableId("test_namespace/test_table"))
        .thenReturn(expected);

    ManifestStoreTableVersionPO result = service.getLatestVersion("test_namespace/test_table");

    Assertions.assertNotNull(result);
    Assertions.assertEquals(3L, result.getVersion());
  }

  @Test
  void testGetLatestVersion_NotFound() {
    Mockito.when(mapper.selectLatestVersionByTableId(Mockito.anyString())).thenReturn(null);

    ManifestStoreTableVersionPO result = service.getLatestVersion("nonexistent_table");

    Assertions.assertNull(result);
  }

  @Test
  void testGetVersion() {
    ManifestStoreTableVersionPO expected =
        ManifestStoreTableVersionPO.builder()
            .withTableId("test_namespace/test_table")
            .withVersion(2L)
            .withManifestPath("s3://bucket/path/2.manifest")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectVersionByTableIdAndVersion("test_namespace/test_table", 2L))
        .thenReturn(expected);

    ManifestStoreTableVersionPO result = service.getVersion("test_namespace/test_table", 2L);

    Assertions.assertNotNull(result);
    Assertions.assertEquals(2L, result.getVersion());
  }

  @Test
  void testVersionExists_True() {
    Mockito.when(mapper.existsVersionByTableIdAndVersion("test_namespace/test_table", 1L))
        .thenReturn(true);

    boolean exists = service.versionExists("test_namespace/test_table", 1L);

    Assertions.assertTrue(exists);
  }

  @Test
  void testVersionExists_False() {
    Mockito.when(mapper.existsVersionByTableIdAndVersion(Mockito.anyString(), Mockito.anyLong()))
        .thenReturn(false);

    boolean exists = service.versionExists("nonexistent_table", 999L);

    Assertions.assertFalse(exists);
  }

  @Test
  void testListVersions() {
    List<ManifestStoreTableVersionPO> expected =
        Arrays.asList(
            ManifestStoreTableVersionPO.builder()
                .withTableId("test_namespace/test_table")
                .withVersion(3L)
                .withManifestPath("s3://bucket/path/3.manifest")
                .withDeletedAt(0L)
                .build(),
            ManifestStoreTableVersionPO.builder()
                .withTableId("test_namespace/test_table")
                .withVersion(2L)
                .withManifestPath("s3://bucket/path/2.manifest")
                .withDeletedAt(0L)
                .build(),
            ManifestStoreTableVersionPO.builder()
                .withTableId("test_namespace/test_table")
                .withVersion(1L)
                .withManifestPath("s3://bucket/path/1.manifest")
                .withDeletedAt(0L)
                .build());

    Mockito.when(mapper.listVersionsByTableId("test_namespace/test_table", 10, 0L))
        .thenReturn(expected);

    List<ManifestStoreTableVersionPO> result =
        service.listVersions("test_namespace/test_table", null, 10);

    Assertions.assertEquals(3, result.size());
    Assertions.assertEquals(3L, result.get(0).getVersion());
  }

  @Test
  void testBatchCreateTableVersions_Success() {
    // Setup: no existing versions for all tables
    Mockito.when(mapper.selectLatestVersionByTableId(Mockito.anyString())).thenReturn(null);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    List<ManifestStoreTableVersionService.TableVersionEntry> entries =
        Arrays.asList(
            new ManifestStoreTableVersionService.TableVersionEntry(
                "ns/table1",
                1L,
                "s3://path/1.manifest",
                1024L,
                "etag1",
                "{v}.manifest",
                null,
                "user"),
            new ManifestStoreTableVersionService.TableVersionEntry(
                "ns/table2",
                1L,
                "s3://path/1.manifest",
                1024L,
                "etag2",
                "{v}.manifest",
                null,
                "user"));

    List<ManifestStoreTableVersionPO> result =
        service.batchCreateTableVersions(entries, "batch-req-001");

    Assertions.assertEquals(2, result.size());
    Mockito.verify(mapper).batchInsertTableVersions(Mockito.any());
  }

  @Test
  void testBatchCreateTableVersions_Conflict() {
    // Setup: one table has existing version
    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId("ns/table1")
            .withVersion(1L)
            .withManifestPath("s3://path/1.manifest")
            .withDeletedAt(0L)
            .build();

    Mockito.when(mapper.selectLatestVersionByTableId("ns/table1")).thenReturn(existing);
    Mockito.when(mapper.selectLatestVersionByTableId("ns/table2")).thenReturn(null);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    List<ManifestStoreTableVersionService.TableVersionEntry> entries =
        Arrays.asList(
            new ManifestStoreTableVersionService.TableVersionEntry(
                "ns/table1",
                1L,
                "s3://path/1.manifest",
                1024L,
                "etag1",
                "{v}.manifest",
                null,
                "user"),
            new ManifestStoreTableVersionService.TableVersionEntry(
                "ns/table2",
                1L,
                "s3://path/1.manifest",
                1024L,
                "etag2",
                "{v}.manifest",
                null,
                "user"));

    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () -> service.batchCreateTableVersions(entries, "batch-req-002"));
  }

  @Test
  void testDeleteVersion() {
    service.deleteVersion("test_namespace/test_table", 1L);

    Mockito.verify(mapper)
        .softDeleteVersionByTableIdAndVersion(
            Mockito.eq("test_namespace/test_table"), Mockito.eq(1L), Mockito.anyLong());
  }

  @Test
  void testCreateTableVersion_NullRequestId() {
    // Setup: no existing version
    Mockito.when(mapper.selectLatestVersionByTableId(Mockito.anyString())).thenReturn(null);
    Mockito.when(mapper.selectByRequestId(Mockito.anyString())).thenReturn(null);

    // Create version without request_id - should auto-generate
    ManifestStoreTableVersionPO result =
        service.createTableVersion(
            "test_namespace/test_table",
            1L,
            "s3://bucket/path/1.manifest",
            1024L,
            "etag123",
            "{version}.manifest",
            null,
            null, // null request_id
            "test-user");

    Assertions.assertNotNull(result);
    Assertions.assertNotNull(result.getRequestId()); // should have auto-generated UUID
  }

  @Test
  void testCreateTableVersion_InvalidArguments() {
    // Null tableId
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            service.createTableVersion(
                null, 1L, "path", 1024L, "etag", "scheme", null, "req", "user"));

    // Blank tableId
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            service.createTableVersion(
                "", 1L, "path", 1024L, "etag", "scheme", null, "req", "user"));

    // Null version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            service.createTableVersion(
                "table", null, "path", 1024L, "etag", "scheme", null, "req", "user"));

    // Zero version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            service.createTableVersion(
                "table", 0L, "path", 1024L, "etag", "scheme", null, "req", "user"));

    // Null manifestPath
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            service.createTableVersion(
                "table", 1L, null, 1024L, "etag", "scheme", null, "req", "user"));
  }
}
