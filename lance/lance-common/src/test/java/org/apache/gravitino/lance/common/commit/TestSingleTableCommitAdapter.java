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
package org.apache.gravitino.lance.common.commit;

import java.nio.charset.StandardCharsets;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.gravitino.lance.common.staging.ManifestStagingAdapter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Unit tests for SingleTableCommitAdapter. */
class TestSingleTableCommitAdapter {

  private ManifestStagingAdapter stagingAdapter;
  private ManifestStoreTableVersionService versionService;
  private ManifestStoreAuditLogService auditLogService;

  private SingleTableCommitAdapter commitAdapter;

  @BeforeEach
  void setUp() {
    stagingAdapter = Mockito.mock(ManifestStagingAdapter.class);
    versionService = Mockito.mock(ManifestStoreTableVersionService.class);
    auditLogService = Mockito.mock(ManifestStoreAuditLogService.class);
    commitAdapter = new SingleTableCommitAdapter(stagingAdapter, versionService, auditLogService);
  }

  @Test
  void testCommitTableVersion_Success() {
    String tableId = "namespace$table";
    Long version = 1L;
    byte[] content = "manifest content".getBytes(StandardCharsets.UTF_8);
    String namingScheme = "{version}.manifest";
    String requestId = "test-request-id";

    String stagingPath = "/staging/namespace/table/1.manifest.staging123";
    String finalPath = "/final/namespace/table/1.manifest";

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    Mockito.when(stagingAdapter.stageManifest(tableId, version, content, namingScheme))
        .thenReturn(stagingPath);
    Mockito.when(stagingAdapter.validateManifest(stagingPath)).thenReturn(16L);
    Mockito.when(stagingAdapter.calculateETag(stagingPath)).thenReturn("abc123def456");
    Mockito.when(versionService.versionExists(tableId, version)).thenReturn(false);
    Mockito.when(stagingAdapter.getFinalPath(tableId, version, namingScheme)).thenReturn(finalPath);

    ManifestStoreTableVersionPO entry =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath(finalPath)
            .withManifestSize(16L)
            .withETag("abc123def456")
            .withNamingScheme(namingScheme)
            .withDeletedAt(0L)
            .build();
    Mockito.when(
            versionService.createTableVersion(
                tableId,
                version,
                finalPath,
                16L,
                "abc123def456",
                namingScheme,
                null,
                requestId,
                "system"))
        .thenReturn(entry);

    Mockito.when(auditLogService.calculatePayloadDigest(tableId, version, finalPath))
        .thenReturn("digest123");

    // Execute
    SingleTableCommitAdapter.CommitResult result =
        commitAdapter.commitTableVersion(tableId, version, content, namingScheme, requestId);

    // Verify
    Assertions.assertNotNull(result);
    Assertions.assertEquals(requestId, result.getRequestId());
    Assertions.assertFalse(result.isIdempotent());
    Assertions.assertEquals(finalPath, result.getManifestPath());
    Assertions.assertEquals(version, result.getVersion());
    Assertions.assertEquals(16L, result.getManifestSize());
    Assertions.assertEquals("abc123def456", result.getETag());

    // Verify interactions
    Mockito.verify(stagingAdapter).commitManifest(stagingPath, finalPath);
    Mockito.verify(auditLogService)
        .logAudit(
            Mockito.eq(requestId),
            Mockito.eq(tableId),
            Mockito.eq(version),
            Mockito.eq("system"),
            Mockito.isNull(),
            Mockito.eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            Mockito.eq(ManifestStoreAuditLogService.ResultType.SUCCESS),
            Mockito.isNull(),
            Mockito.eq("digest123"),
            Mockito.anyString());
  }

  @Test
  void testCommitTableVersion_Idempotent() {
    String tableId = "namespace$table";
    Long version = 1L;
    byte[] content = "manifest content".getBytes(StandardCharsets.UTF_8);
    String namingScheme = "{version}.manifest";
    String requestId = "existing-request-id";
    String manifestPath = "/final/namespace/table/1.manifest";

    // Setup mocks - request already processed
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(true);
    Mockito.when(versionService.versionExists(tableId, version)).thenReturn(true);

    ManifestStoreTableVersionPO entry =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath(manifestPath)
            .withManifestSize(16L)
            .withETag("etag123")
            .withNamingScheme(namingScheme)
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getVersion(tableId, version)).thenReturn(entry);

    // Execute
    SingleTableCommitAdapter.CommitResult result =
        commitAdapter.commitTableVersion(tableId, version, content, namingScheme, requestId);

    // Verify
    Assertions.assertNotNull(result);
    Assertions.assertTrue(result.isIdempotent());
    Assertions.assertEquals(requestId, result.getRequestId());
    Assertions.assertEquals(manifestPath, result.getManifestPath());

    // No staging or commit should happen
    Mockito.verify(stagingAdapter, Mockito.never())
        .stageManifest(
            Mockito.anyString(), Mockito.anyLong(), Mockito.any(byte[].class), Mockito.anyString());
    Mockito.verify(stagingAdapter, Mockito.never())
        .commitManifest(Mockito.anyString(), Mockito.anyString());
  }

  @Test
  void testCommitTableVersion_VersionConflict() {
    String tableId = "namespace$table";
    Long version = 1L;
    byte[] content = "manifest content".getBytes(StandardCharsets.UTF_8);
    String namingScheme = "{version}.manifest";
    String requestId = "test-request-id";
    String stagingPath = "/staging/namespace/table/1.manifest.staging123";

    ManifestStoreTableVersionPO existingEntry =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(1L)
            .withManifestPath("/existing/path")
            .withDeletedAt(0L)
            .build();

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    Mockito.when(stagingAdapter.stageManifest(tableId, version, content, namingScheme))
        .thenReturn(stagingPath);
    Mockito.when(stagingAdapter.validateManifest(stagingPath)).thenReturn(16L);
    Mockito.when(stagingAdapter.calculateETag(stagingPath)).thenReturn("etag123");
    Mockito.when(versionService.versionExists(tableId, version)).thenReturn(true);
    Mockito.when(versionService.getVersion(tableId, version)).thenReturn(existingEntry);

    // Execute and expect exception
    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () -> commitAdapter.commitTableVersion(tableId, version, content, namingScheme, requestId));

    // Verify abort was called
    Mockito.verify(stagingAdapter).abortManifest(stagingPath);
    Mockito.verify(stagingAdapter, Mockito.never())
        .commitManifest(Mockito.anyString(), Mockito.anyString());
    Mockito.verify(auditLogService)
        .logAudit(
            Mockito.eq(requestId),
            Mockito.eq(tableId),
            Mockito.eq(version),
            Mockito.eq("system"),
            Mockito.isNull(),
            Mockito.eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            Mockito.eq(ManifestStoreAuditLogService.ResultType.FAILURE),
            Mockito.eq("VERSION_CONFLICT"),
            Mockito.eq("N/A"),
            Mockito.anyString());
  }

  @Test
  void testCommitTableVersion_ValidationError() {
    String tableId = "namespace$table";
    Long version = 1L;
    byte[] content = "manifest content".getBytes(StandardCharsets.UTF_8);
    String namingScheme = "{version}.manifest";
    String requestId = "test-request-id";
    String stagingPath = "/staging/namespace/table/1.manifest.staging123";

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    Mockito.when(stagingAdapter.stageManifest(tableId, version, content, namingScheme))
        .thenReturn(stagingPath);
    Mockito.when(stagingAdapter.validateManifest(stagingPath))
        .thenThrow(
            new org.apache.gravitino.lance.common.staging.ManifestStagingException(
                "Empty manifest",
                null,
                null,
                stagingPath,
                org.apache.gravitino.lance.common.staging.ManifestStagingException.OperationType
                    .VALIDATE));

    // Execute and expect exception
    Assertions.assertThrows(
        CommitException.class,
        () -> commitAdapter.commitTableVersion(tableId, version, content, namingScheme, requestId));

    // Verify abort was called
    Mockito.verify(stagingAdapter).abortManifest(stagingPath);
    Mockito.verify(stagingAdapter, Mockito.never())
        .commitManifest(Mockito.anyString(), Mockito.anyString());
  }

  @Test
  void testCommitTableVersionFromFile_Success() {
    String tableId = "namespace$table";
    Long version = 2L;
    String sourcePath = "/source/manifest.bin";
    String namingScheme = "{version}.manifest";
    String requestId = "test-request-id";

    String stagingPath = "/staging/namespace/table/2.manifest.staging123";
    String finalPath = "/final/namespace/table/2.manifest";

    // Setup mocks
    Mockito.when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    Mockito.when(stagingAdapter.stageManifestFromFile(tableId, version, sourcePath, namingScheme))
        .thenReturn(stagingPath);
    Mockito.when(stagingAdapter.validateManifest(stagingPath)).thenReturn(32L);
    Mockito.when(stagingAdapter.calculateETag(stagingPath)).thenReturn("etag456");
    Mockito.when(versionService.versionExists(tableId, version)).thenReturn(false);
    Mockito.when(stagingAdapter.getFinalPath(tableId, version, namingScheme)).thenReturn(finalPath);

    ManifestStoreTableVersionPO entry =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath(finalPath)
            .withManifestSize(32L)
            .withETag("etag456")
            .withNamingScheme(namingScheme)
            .withDeletedAt(0L)
            .build();
    Mockito.when(
            versionService.createTableVersion(
                tableId,
                version,
                finalPath,
                32L,
                "etag456",
                namingScheme,
                null,
                requestId,
                "system"))
        .thenReturn(entry);

    Mockito.when(auditLogService.calculatePayloadDigest(tableId, version, finalPath))
        .thenReturn("digest456");

    // Execute
    SingleTableCommitAdapter.CommitResult result =
        commitAdapter.commitTableVersionFromFile(
            tableId, version, sourcePath, namingScheme, requestId);

    // Verify
    Assertions.assertNotNull(result);
    Assertions.assertEquals(requestId, result.getRequestId());
    Assertions.assertFalse(result.isIdempotent());
    Assertions.assertEquals(finalPath, result.getManifestPath());

    Mockito.verify(stagingAdapter).commitManifest(stagingPath, finalPath);
  }

  @Test
  void testCommitTableVersion_InvalidArguments() {
    // Null tableId
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            commitAdapter.commitTableVersion(
                null,
                1L,
                "content".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest",
                "req-id"));

    // Null version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            commitAdapter.commitTableVersion(
                "table",
                null,
                "content".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest",
                "req-id"));

    // Zero version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            commitAdapter.commitTableVersion(
                "table",
                0L,
                "content".getBytes(StandardCharsets.UTF_8),
                "{version}.manifest",
                "req-id"));

    // Null content
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> commitAdapter.commitTableVersion("table", 1L, null, "{version}.manifest", "req-id"));

    // Empty content
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            commitAdapter.commitTableVersion(
                "table", 1L, new byte[0], "{version}.manifest", "req-id"));
  }

  @Test
  void testCommitTableVersionFromFile_InvalidArguments() {
    // Null source path
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            commitAdapter.commitTableVersionFromFile(
                "table", 1L, null, "{version}.manifest", "req-id"));
  }
}
