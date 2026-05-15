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
package org.apache.gravitino.lance.common.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

/** Unit tests for LanceManifestStoreCommitHandler. */
class TestLanceManifestStoreCommitHandler {

  @TempDir Path tempDir;

  @Mock private ManifestStoreTableVersionService versionService;
  @Mock private ManifestStoreAuditLogService auditLogService;

  private LanceManifestStoreCommitHandler handler;
  private AutoCloseable mocks;

  @BeforeEach
  void setUp() {
    mocks = MockitoAnnotations.openMocks(this);
    handler = new LanceManifestStoreCommitHandler(versionService, auditLogService);
  }

  @AfterEach
  void tearDown() throws Exception {
    mocks.close();
  }

  @Test
  void testHandleCommit_Success() throws IOException {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = tempDir.toString();
    byte[] manifestContent = "test manifest content".getBytes();
    String requestId = "request-001";

    // Setup mocks
    when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(null); // First version

    ManifestStoreTableVersionPO expectedEntry = createMockEntry(1L, tableId);
    when(versionService.createTableVersion(
            eq(tableId),
            eq(1L),
            anyString(),
            eq((long) manifestContent.length),
            anyString(),
            eq("{version}.manifest"),
            isNull(),
            eq(requestId),
            eq("lance-commit-handler")))
        .thenReturn(expectedEntry);

    when(auditLogService.calculatePayloadDigest(eq(tableId), eq(1L), anyString()))
        .thenReturn("digest-001");

    // Execute
    LanceManifestStoreCommitHandler.CommitResult result =
        handler.handleCommit(tableId, tableLocation, manifestContent, requestId);

    // Verify
    assertNotNull(result);
    assertEquals(requestId, result.getRequestId());
    assertEquals(1L, result.getVersion());
    assertFalse(result.isIdempotent());
    assertNotNull(result.getManifestPath());
    assertEquals((long) manifestContent.length, result.getManifestSize());
    assertNotNull(result.getETag());

    // Verify manifest file was created
    Path expectedManifestPath = Path.of(tableLocation, "_versions", "1.manifest");
    assertTrue(Files.exists(expectedManifestPath));

    // Verify audit log was called
    verify(auditLogService)
        .logAudit(
            eq(requestId),
            eq(tableId),
            eq(1L),
            eq("lance-commit-handler"),
            isNull(),
            eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            eq(ManifestStoreAuditLogService.ResultType.SUCCESS),
            isNull(),
            eq("digest-001"),
            eq("Lance commit completed successfully"));
  }

  @Test
  void testHandleCommit_Idempotent() {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = tempDir.toString();
    byte[] manifestContent = "test manifest content".getBytes();
    String requestId = "request-001";

    // Setup mocks for idempotent case
    when(auditLogService.isRequestProcessed(requestId)).thenReturn(true);

    ManifestStoreTableVersionPO existingEntry = createMockEntry(1L, tableId);
    when(versionService.getLatestVersion(tableId)).thenReturn(existingEntry);
    when(versionService.versionExists(tableId, 1L)).thenReturn(true);

    // Execute
    LanceManifestStoreCommitHandler.CommitResult result =
        handler.handleCommit(tableId, tableLocation, manifestContent, requestId);

    // Verify idempotent result
    assertNotNull(result);
    assertEquals(requestId, result.getRequestId());
    assertTrue(result.isIdempotent());
    assertEquals(1L, result.getVersion());

    // Verify no new version was created
    verify(versionService, never()).createTableVersion(anyString(), anyLong(), anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void testHandleCommit_SequentialVersions() throws IOException {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = tempDir.toString();
    byte[] manifestContent = "test manifest content".getBytes();

    // First commit (version 1)
    String requestId1 = "request-001";
    when(auditLogService.isRequestProcessed(requestId1)).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(null);

    ManifestStoreTableVersionPO entry1 = createMockEntry(1L, tableId);
    when(versionService.createTableVersion(
            eq(tableId), eq(1L), anyString(), anyLong(), anyString(), anyString(), isNull(), eq(requestId1), eq("lance-commit-handler")))
        .thenReturn(entry1);

    LanceManifestStoreCommitHandler.CommitResult result1 =
        handler.handleCommit(tableId, tableLocation, manifestContent, requestId1);

    assertEquals(1L, result1.getVersion());

    // Second commit (version 2)
    resetMocks();
    String requestId2 = "request-002";
    when(auditLogService.isRequestProcessed(requestId2)).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(entry1);

    ManifestStoreTableVersionPO entry2 = createMockEntry(2L, tableId);
    when(versionService.createTableVersion(
            eq(tableId), eq(2L), anyString(), anyLong(), anyString(), anyString(), isNull(), eq(requestId2), eq("lance-commit-handler")))
        .thenReturn(entry2);

    LanceManifestStoreCommitHandler.CommitResult result2 =
        handler.handleCommit(tableId, tableLocation, manifestContent, requestId2);

    assertEquals(2L, result2.getVersion());

    // Verify manifest files exist
    assertTrue(Files.exists(Path.of(tableLocation, "_versions", "1.manifest")));
    assertTrue(Files.exists(Path.of(tableLocation, "_versions", "2.manifest")));
  }

  @Test
  void testHandleCommit_VersionConflict() {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = tempDir.toString();
    byte[] manifestContent = "test manifest content".getBytes();
    String requestId = "request-001";

    // Setup mocks for conflict
    when(auditLogService.isRequestProcessed(requestId)).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(null);

    when(versionService.createTableVersion(
            eq(tableId), eq(1L), anyString(), anyLong(), anyString(), anyString(), isNull(), eq(requestId), eq("lance-commit-handler")))
        .thenThrow(new ManifestStoreVersionConflictException(tableId, 1L, "Version conflict"));

    // Execute and expect exception
    assertThrows(
        ManifestStoreVersionConflictException.class,
        () -> handler.handleCommit(tableId, tableLocation, manifestContent, requestId));

    // Verify audit failure was logged
    verify(auditLogService)
        .logAudit(
            eq(requestId),
            eq(tableId),
            isNull(),
            eq("lance-commit-handler"),
            isNull(),
            eq(ManifestStoreAuditLogService.OperationType.CREATE_VERSION),
            eq(ManifestStoreAuditLogService.ResultType.FAILURE),
            eq("VERSION_CONFLICT"),
            eq("N/A"),
            anyString());
  }

  @Test
  void testHandleCommit_WithGeneratedRequestId() throws IOException {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = tempDir.toString();
    byte[] manifestContent = "test manifest content".getBytes();

    // Setup mocks
    when(auditLogService.isRequestProcessed(anyString())).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(null);

    ManifestStoreTableVersionPO entry = createMockEntry(1L, tableId);
    when(versionService.createTableVersion(
            eq(tableId), eq(1L), anyString(), anyLong(), anyString(), anyString(), isNull(), anyString(), eq("lance-commit-handler")))
        .thenReturn(entry);

    // Execute without requestId
    LanceManifestStoreCommitHandler.CommitResult result =
        handler.handleCommit(tableId, tableLocation, manifestContent, null);

    // Verify
    assertNotNull(result);
    assertNotNull(result.getRequestId());
    assertEquals(1L, result.getVersion());
  }

  @Test
  void testHandleCommit_InvalidArguments() {
    String tableId = "test_catalog.test_schema.test_table";
    String tableLocation = "/valid/path";
    byte[] manifestContent = "content".getBytes();

    // Null tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit(null, tableLocation, manifestContent, "request-001"));

    // Empty tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit("", tableLocation, manifestContent, "request-001"));

    // Null tableLocation
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit(tableId, null, manifestContent, "request-001"));

    // Empty tableLocation
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit(tableId, "", manifestContent, "request-001"));

    // Null manifestContent
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit(tableId, tableLocation, null, "request-001"));

    // Empty manifestContent
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommit(tableId, tableLocation, new byte[0], "request-001"));
  }

  @Test
  void testHandleCommitFromExistingManifest_Success() throws IOException {
    String tableId = "test_catalog.test_schema.test_table";

    // Create existing manifest file
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);
    Path manifestPath = versionsDir.resolve("existing.manifest");
    byte[] manifestContent = "existing manifest content".getBytes();
    Files.write(manifestPath, manifestContent);

    // Setup mocks
    when(auditLogService.isRequestProcessed(anyString())).thenReturn(false);
    when(versionService.getLatestVersion(tableId)).thenReturn(null);

    ManifestStoreTableVersionPO entry = createMockEntry(1L, tableId);
    when(versionService.createTableVersion(
            eq(tableId), eq(1L), anyString(), anyLong(), anyString(), anyString(), isNull(), anyString(), eq("lance-commit-handler")))
        .thenReturn(entry);

    // Execute
    LanceManifestStoreCommitHandler.CommitResult result =
        handler.handleCommitFromExistingManifest(tableId, manifestPath.toString(), "request-001");

    // Verify
    assertNotNull(result);
    assertEquals(1L, result.getVersion());
  }

  @Test
  void testHandleCommitFromExistingManifest_NonExistingFile() {
    String tableId = "test_catalog.test_schema.test_table";
    String nonExistingPath = "/non/existing/path.manifest";

    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommitFromExistingManifest(tableId, nonExistingPath, "request-001"));
  }

  @Test
  void testHandleCommitFromExistingManifest_InvalidArguments() {
    String validPath = tempDir.toString();

    // Null manifestPath
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommitFromExistingManifest("table", null, "request-001"));

    // Empty manifestPath
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.handleCommitFromExistingManifest("table", "", "request-001"));
  }

  @Test
  void testConstructor_NullVersionService() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new LanceManifestStoreCommitHandler(null, auditLogService));
  }

  @Test
  void testConstructor_NullAuditLogService() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new LanceManifestStoreCommitHandler(versionService, null));
  }

  @Test
  void testCommitResult_SuccessFactory() {
    ManifestStoreTableVersionPO entry = createMockEntry(1L, "test_table");

    LanceManifestStoreCommitHandler.CommitResult result =
        LanceManifestStoreCommitHandler.CommitResult.success(entry, "/path/to/manifest");

    assertNotNull(result);
    assertFalse(result.isIdempotent());
    assertEquals(1L, result.getVersion());
    assertEquals("/path/to/manifest", result.getManifestPath());
    assertEquals(1024L, result.getManifestSize());
    assertEquals("etag-001", result.getETag());
  }

  @Test
  void testCommitResult_IdempotentFactory() {
    ManifestStoreTableVersionPO entry = createMockEntry(1L, "test_table");

    LanceManifestStoreCommitHandler.CommitResult result =
        LanceManifestStoreCommitHandler.CommitResult.idempotent("request-001", entry);

    assertNotNull(result);
    assertTrue(result.isIdempotent());
    assertEquals("request-001", result.getRequestId());
    assertEquals(1L, result.getVersion());
  }

  @Test
  void testCommitResult_ToString() {
    ManifestStoreTableVersionPO entry = createMockEntry(1L, "test_table");

    LanceManifestStoreCommitHandler.CommitResult result =
        LanceManifestStoreCommitHandler.CommitResult.success(entry, "/path/to/manifest");

    String str = result.toString();
    assertTrue(str.contains("request-001"));
    assertTrue(str.contains("version=1"));
    assertTrue(str.contains("idempotent=false"));
  }

  // Helper methods

  private void resetMocks() {
    reset(versionService, auditLogService);
  }

  private ManifestStoreTableVersionPO createMockEntry(Long version, String tableId) {
    ManifestStoreTableVersionPO entry = new ManifestStoreTableVersionPO();
    entry.setId(1L);
    entry.setTableId(tableId);
    entry.setVersion(version);
    entry.setManifestPath("/path/to/manifest/" + version + ".manifest");
    entry.setManifestSize(1024L);
    entry.setETag("etag-001");
    entry.setRequestId("request-001");
    entry.setCreatedAt(System.currentTimeMillis());
    entry.setCreatedBy("lance-commit-handler");
    return entry;
  }
}