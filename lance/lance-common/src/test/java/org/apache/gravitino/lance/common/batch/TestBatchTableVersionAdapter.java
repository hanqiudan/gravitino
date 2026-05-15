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
package org.apache.gravitino.lance.common.batch;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.apache.gravitino.lance.common.conflict.ConflictHandlingAdapter;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.gravitino.lance.common.staging.ManifestStagingAdapter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Unit tests for BatchTableVersionAdapter. */
class TestBatchTableVersionAdapter {

  private ManifestStagingAdapter stagingAdapter;
  private ManifestStoreTableVersionService versionService;
  private ManifestStoreAuditLogService auditLogService;
  private ConflictHandlingAdapter conflictAdapter;

  private BatchTableVersionAdapter batchAdapter;

  @BeforeEach
  void setUp() {
    stagingAdapter = Mockito.mock(ManifestStagingAdapter.class);
    versionService = Mockito.mock(ManifestStoreTableVersionService.class);
    auditLogService = Mockito.mock(ManifestStoreAuditLogService.class);
    conflictAdapter = Mockito.mock(ConflictHandlingAdapter.class);
    batchAdapter =
        new BatchTableVersionAdapter(
            stagingAdapter, versionService, auditLogService, conflictAdapter);
  }

  @Test
  void testRegisterBatchVersions_Success() {
    String requestId = "batch-request-id";

    List<BatchTableVersionAdapter.BatchEntry> entries =
        Arrays.asList(
            new BatchTableVersionAdapter.BatchEntry(
                "namespace$table1",
                1L,
                "content1".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest"),
            new BatchTableVersionAdapter.BatchEntry(
                "namespace$table2",
                1L,
                "content2".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest"));

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);

    // No conflicts
    Mockito.when(conflictAdapter.checkConflict("namespace$table1", 1L)).thenReturn(null);
    Mockito.when(conflictAdapter.checkConflict("namespace$table2", 1L)).thenReturn(null);

    // Staging
    Mockito.when(
            stagingAdapter.stageManifest(
                Mockito.eq("namespace$table1"),
                Mockito.eq(1L),
                Mockito.any(byte[].class),
                Mockito.eq("{version}.manifest")))
        .thenReturn("/staging/table1/1.manifest");
    Mockito.when(
            stagingAdapter.stageManifest(
                Mockito.eq("namespace$table2"),
                Mockito.eq(1L),
                Mockito.any(byte[].class),
                Mockito.eq("{version}.manifest")))
        .thenReturn("/staging/table2/1.manifest");

    // Validation
    Mockito.when(stagingAdapter.validateManifest(Mockito.anyString())).thenReturn(10L);
    Mockito.when(stagingAdapter.calculateETag(Mockito.anyString())).thenReturn("etag123");

    // Final paths
    Mockito.when(stagingAdapter.getFinalPath("namespace$table1", 1L, "{version}.manifest"))
        .thenReturn("/final/table1/1.manifest");
    Mockito.when(stagingAdapter.getFinalPath("namespace$table2", 1L, "{version}.manifest"))
        .thenReturn("/final/table2/1.manifest");

    // Version registration
    ManifestStoreTableVersionPO po1 =
        ManifestStoreTableVersionPO.builder()
            .withTableId("namespace$table1")
            .withVersion(1L)
            .withManifestPath("/final/table1/1.manifest")
            .withDeletedAt(0L)
            .build();
    ManifestStoreTableVersionPO po2 =
        ManifestStoreTableVersionPO.builder()
            .withTableId("namespace$table2")
            .withVersion(1L)
            .withManifestPath("/final/table2/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.batchCreateTableVersions(Mockito.anyList(), Mockito.eq(requestId)))
        .thenReturn(Arrays.asList(po1, po2));

    Mockito.when(auditLogService.calculateBatchPayloadDigest(Mockito.anyList()))
        .thenReturn("batchDigest");

    // Execute
    BatchTableVersionAdapter.BatchResult result =
        batchAdapter.registerBatchVersions(entries, requestId);

    // Verify
    Assertions.assertNotNull(result);
    Assertions.assertEquals(requestId, result.getRequestId());
    Assertions.assertFalse(result.isIdempotent());
    Assertions.assertEquals(2, result.getTotalCount());

    // Verify commits
    Mockito.verify(stagingAdapter, Mockito.times(2))
        .commitManifest(Mockito.anyString(), Mockito.anyString());
    Mockito.verify(auditLogService)
        .logAudit(
            Mockito.eq(requestId),
            Mockito.eq("batch"),
            Mockito.isNull(),
            Mockito.eq("system"),
            Mockito.isNull(),
            Mockito.eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            Mockito.eq(ManifestStoreAuditLogService.ResultType.SUCCESS),
            Mockito.isNull(),
            Mockito.eq("batchDigest"),
            Mockito.anyString());
  }

  @Test
  void testRegisterBatchVersions_Idempotent() {
    String requestId = "existing-batch-request";

    List<BatchTableVersionAdapter.BatchEntry> entries =
        Arrays.asList(
            new BatchTableVersionAdapter.BatchEntry(
                "namespace$table1",
                1L,
                "content1".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest"));

    // Setup mocks - request already processed
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(true);

    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId("namespace$table1")
            .withVersion(1L)
            .withManifestPath("/final/table1/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getVersion("namespace$table1", 1L)).thenReturn(existing);

    // Execute
    BatchTableVersionAdapter.BatchResult result =
        batchAdapter.registerBatchVersions(entries, requestId);

    // Verify
    Assertions.assertNotNull(result);
    Assertions.assertTrue(result.isIdempotent());
    Assertions.assertEquals(requestId, result.getRequestId());
    Assertions.assertEquals(1, result.getTotalCount());

    // No staging or commits should happen
    Mockito.verify(stagingAdapter, Mockito.never())
        .stageManifest(
            Mockito.anyString(), Mockito.anyLong(), Mockito.any(byte[].class), Mockito.anyString());
    Mockito.verify(stagingAdapter, Mockito.never())
        .commitManifest(Mockito.anyString(), Mockito.anyString());
  }

  @Test
  void testRegisterBatchVersions_Conflict() {
    String requestId = "batch-request-id";

    List<BatchTableVersionAdapter.BatchEntry> entries =
        Arrays.asList(
            new BatchTableVersionAdapter.BatchEntry(
                "namespace$table1",
                1L,
                "content1".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest"));

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);

    // Conflict exists
    ConflictHandlingAdapter.ConflictInfo conflict =
        new ConflictHandlingAdapter.ConflictInfo(
            "namespace$table1", 1L, 1L, 1L, "/existing/path", "etag", "req", 123L);
    Mockito.when(conflictAdapter.checkConflict("namespace$table1", 1L)).thenReturn(conflict);

    // Execute and expect exception
    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () -> batchAdapter.registerBatchVersions(entries, requestId));

    // Verify no staging happened
    Mockito.verify(stagingAdapter, Mockito.never())
        .stageManifest(
            Mockito.anyString(), Mockito.anyLong(), Mockito.any(byte[].class), Mockito.anyString());
    Mockito.verify(auditLogService)
        .logAudit(
            Mockito.eq(requestId),
            Mockito.eq("batch"),
            Mockito.isNull(),
            Mockito.eq("system"),
            Mockito.isNull(),
            Mockito.eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            Mockito.eq(ManifestStoreAuditLogService.ResultType.FAILURE),
            Mockito.eq("VERSION_CONFLICT"),
            Mockito.anyString(),
            Mockito.anyString());
  }

  @Test
  void testRegisterBatchVersions_ValidationError() {
    String requestId = "batch-request-id";

    List<BatchTableVersionAdapter.BatchEntry> entries =
        Arrays.asList(
            new BatchTableVersionAdapter.BatchEntry(
                "namespace$table1",
                1L,
                "content1".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest"));

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    Mockito.when(conflictAdapter.checkConflict("namespace$table1", 1L)).thenReturn(null);

    // Staging succeeds
    Mockito.when(
            stagingAdapter.stageManifest(
                Mockito.eq("namespace$table1"),
                Mockito.eq(1L),
                Mockito.any(byte[].class),
                Mockito.eq("{version}.manifest")))
        .thenReturn("/staging/table1/1.manifest");

    // Validation fails
    Mockito.when(stagingAdapter.validateManifest("/staging/table1/1.manifest"))
        .thenThrow(
            new org.apache.gravitino.lance.common.staging.ManifestStagingException(
                "Empty manifest",
                null,
                null,
                "/staging/table1/1.manifest",
                org.apache.gravitino.lance.common.staging.ManifestStagingException.OperationType
                    .VALIDATE));

    // Execute and expect exception
    Assertions.assertThrows(
        BatchException.class, () -> batchAdapter.registerBatchVersions(entries, requestId));

    // Verify abort was called
    Mockito.verify(stagingAdapter).abortManifest("/staging/table1/1.manifest");
    Mockito.verify(stagingAdapter, Mockito.never())
        .commitManifest(Mockito.anyString(), Mockito.anyString());
  }

  @Test
  void testRegisterBatchVersions_EmptyEntries() {
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> batchAdapter.registerBatchVersions(null, "request-id"));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> batchAdapter.registerBatchVersions(Arrays.asList(), "request-id"));
  }

  @Test
  void testRegisterBatchVersions_InvalidEntry() {
    List<BatchTableVersionAdapter.BatchEntry> entries =
        Arrays.asList(
            new BatchTableVersionAdapter.BatchEntry(
                null, 1L, "content".getBytes(StandardCharsets.UTF_8), "{version}.manifest"));

    Assertions.assertThrows(
        BatchException.class, () -> batchAdapter.registerBatchVersions(entries, "request-id"));
  }

  @Test
  void testBatchEntry_Construction() {
    BatchTableVersionAdapter.BatchEntry entry =
        new BatchTableVersionAdapter.BatchEntry(
            "table",
            1L,
            "content".getBytes(StandardCharsets.UTF_8),
            "{version}.manifest",
            "metadata",
            "user");

    Assertions.assertEquals("table", entry.getTableId());
    Assertions.assertEquals(1L, entry.getVersion());
    Assertions.assertNotNull(entry.getManifestContent());
    Assertions.assertEquals("{version}.manifest", entry.getNamingScheme());
    Assertions.assertEquals("metadata", entry.getMetadata());
    Assertions.assertEquals("user", entry.getCreatedBy());
  }

  @Test
  void testBatchResult_Success() {
    List<ManifestStoreTableVersionPO> versions =
        Arrays.asList(
            ManifestStoreTableVersionPO.builder()
                .withTableId("table")
                .withVersion(1L)
                .withManifestPath("/path")
                .withDeletedAt(0L)
                .build());

    BatchTableVersionAdapter.BatchResult result =
        BatchTableVersionAdapter.BatchResult.success("request-id", versions);

    Assertions.assertEquals("request-id", result.getRequestId());
    Assertions.assertFalse(result.isIdempotent());
    Assertions.assertEquals(1, result.getTotalCount());
    Assertions.assertEquals(versions, result.getRegisteredVersions());
  }

  @Test
  void testBatchResult_Idempotent() {
    List<ManifestStoreTableVersionPO> versions =
        Arrays.asList(
            ManifestStoreTableVersionPO.builder()
                .withTableId("table")
                .withVersion(1L)
                .withManifestPath("/path")
                .withDeletedAt(0L)
                .build());

    BatchTableVersionAdapter.BatchResult result =
        BatchTableVersionAdapter.BatchResult.idempotent("request-id", versions);

    Assertions.assertEquals("request-id", result.getRequestId());
    Assertions.assertTrue(result.isIdempotent());
    Assertions.assertEquals(1, result.getTotalCount());
  }

  @Test
  void testConstructor_InvalidArguments() {
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new BatchTableVersionAdapter(null, versionService, auditLogService, conflictAdapter));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new BatchTableVersionAdapter(stagingAdapter, null, auditLogService, conflictAdapter));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new BatchTableVersionAdapter(stagingAdapter, versionService, null, conflictAdapter));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new BatchTableVersionAdapter(stagingAdapter, versionService, auditLogService, null));
  }
}
