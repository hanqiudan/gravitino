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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.apache.gravitino.lance.common.handler.ManifestRecoveryHandler.CleanupResult;
import org.apache.gravitino.lance.common.handler.ManifestRecoveryHandler.ConsistencyIssue;
import org.apache.gravitino.lance.common.handler.ManifestRecoveryHandler.IssueType;
import org.apache.gravitino.lance.common.handler.ManifestRecoveryHandler.RecoveryResult;
import org.apache.gravitino.lance.common.handler.ManifestRecoveryHandler.VerificationResult;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

/** Unit tests for ManifestRecoveryHandler. */
class TestManifestRecoveryHandler {

  @TempDir Path tempDir;

  @Mock private ManifestStoreTableVersionService versionService;
  @Mock private ManifestStoreAuditLogService auditLogService;

  private ManifestRecoveryHandler handler;
  private AutoCloseable mocks;

  @BeforeEach
  void setUp() {
    mocks = MockitoAnnotations.openMocks(this);
    handler = new ManifestRecoveryHandler(versionService, auditLogService);
  }

  @AfterEach
  void tearDown() throws Exception {
    mocks.close();
  }

  // ========== Cleanup Orphan Manifests Tests ==========

  @Test
  void testCleanupOrphanManifests_NoVersionsDir() {
    String tableId = "test.table";

    CleanupResult result = handler.cleanupOrphanManifests(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(0, result.getCleanedCount());
  }

  @Test
  void testCleanupOrphanManifests_NoOrphans() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create registered manifest files
    Files.write(versionsDir.resolve("1.manifest"), "content1".getBytes(StandardCharsets.UTF_8));
    Files.write(versionsDir.resolve("2.manifest"), "content2".getBytes(StandardCharsets.UTF_8));

    // All versions are registered
    when(versionService.versionExists(tableId, 1L)).thenReturn(true);
    when(versionService.versionExists(tableId, 2L)).thenReturn(true);

    CleanupResult result = handler.cleanupOrphanManifests(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(0, result.getCleanedCount());

    // Files should still exist
    assertTrue(Files.exists(versionsDir.resolve("1.manifest")));
    assertTrue(Files.exists(versionsDir.resolve("2.manifest")));
  }

  @Test
  void testCleanupOrphanManifests_WithOrphans() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create manifest files
    Files.write(versionsDir.resolve("1.manifest"), "content1".getBytes(StandardCharsets.UTF_8));
    Files.write(versionsDir.resolve("2.manifest"), "content2".getBytes(StandardCharsets.UTF_8));
    Files.write(
        versionsDir.resolve("3.manifest"), "content3".getBytes(StandardCharsets.UTF_8)); // Orphan

    // Only versions 1 and 2 are registered
    when(versionService.versionExists(tableId, 1L)).thenReturn(true);
    when(versionService.versionExists(tableId, 2L)).thenReturn(true);
    when(versionService.versionExists(tableId, 3L)).thenReturn(false);

    CleanupResult result = handler.cleanupOrphanManifests(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(1, result.getCleanedCount());

    // Registered files should still exist, orphan should be deleted
    assertTrue(Files.exists(versionsDir.resolve("1.manifest")));
    assertTrue(Files.exists(versionsDir.resolve("2.manifest")));
    assertFalse(Files.exists(versionsDir.resolve("3.manifest")));

    // Verify audit log was called for cleanup
    verify(auditLogService)
        .logAudit(
            anyString(),
            eq(tableId),
            eq(3L),
            eq("manifest-recovery-handler"),
            isNull(),
            eq(ManifestStoreAuditLogService.OperationType.DELETE_VERSION),
            eq(ManifestStoreAuditLogService.ResultType.SUCCESS),
            eq("ORPHAN_CLEANUP"),
            eq("N/A"),
            anyString());
  }

  @Test
  void testCleanupOrphanManifests_AllOrphans() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create manifest files (all unregistered)
    Files.write(versionsDir.resolve("1.manifest"), "content1".getBytes(StandardCharsets.UTF_8));
    Files.write(versionsDir.resolve("2.manifest"), "content2".getBytes(StandardCharsets.UTF_8));

    when(versionService.versionExists(tableId, 1L)).thenReturn(false);
    when(versionService.versionExists(tableId, 2L)).thenReturn(false);

    CleanupResult result = handler.cleanupOrphanManifests(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(2, result.getCleanedCount());

    // All files should be deleted
    assertFalse(Files.exists(versionsDir.resolve("1.manifest")));
    assertFalse(Files.exists(versionsDir.resolve("2.manifest")));
  }

  @Test
  void testCleanupOrphanManifests_InvalidArguments() {
    // Null tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests(null, tempDir.toString()));

    // Empty tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests("", tempDir.toString()));

    // Null tableLocation
    assertThrows(
        IllegalArgumentException.class, () -> handler.cleanupOrphanManifests("table", null));

    // Empty tableLocation
    assertThrows(IllegalArgumentException.class, () -> handler.cleanupOrphanManifests("table", ""));
  }

  // ========== Cleanup Staging Directory Tests ==========

  @Test
  void testCleanupStagingDirectory_NoStagingDir() {
    String tableId = "test.table";

    CleanupResult result = handler.cleanupStagingDirectory(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(0, result.getCleanedCount());
  }

  @Test
  void testCleanupStagingDirectory_WithStagedFiles() throws Exception {
    String tableId = "test.table";
    Path stagingDir = tempDir.resolve("_staging");
    Files.createDirectories(stagingDir);

    // Create staged files
    Files.write(
        stagingDir.resolve("staged1.manifest"), "staged content1".getBytes(StandardCharsets.UTF_8));
    Files.write(stagingDir.resolve("staged2.tmp"), "temp content".getBytes(StandardCharsets.UTF_8));
    Files.write(
        stagingDir.resolve("other.txt"),
        "other content".getBytes(StandardCharsets.UTF_8)); // Non-manifest file

    CleanupResult result = handler.cleanupStagingDirectory(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(2, result.getCleanedCount()); // Only .manifest and .tmp files

    // Manifest and tmp files should be deleted, other file should remain
    assertFalse(Files.exists(stagingDir.resolve("staged1.manifest")));
    assertFalse(Files.exists(stagingDir.resolve("staged2.tmp")));
    assertTrue(Files.exists(stagingDir.resolve("other.txt")));
  }

  @Test
  void testCleanupStagingDirectory_InvalidArguments() {
    // Null tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupStagingDirectory(null, tempDir.toString()));

    // Empty tableLocation
    assertThrows(
        IllegalArgumentException.class, () -> handler.cleanupStagingDirectory("table", ""));
  }

  // ========== Verify Consistency Tests ==========

  @Test
  void testVerifyConsistency_NoVersionsDir() {
    String tableId = "test.table";

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isConsistent());
    assertEquals(0, result.getVerifiedCount());
  }

  @Test
  void testVerifyConsistency_AllConsistent() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create manifest files
    Path manifest1 = versionsDir.resolve("1.manifest");
    Path manifest2 = versionsDir.resolve("2.manifest");
    byte[] content1 = "content1 with some size".getBytes(StandardCharsets.UTF_8);
    byte[] content2 = "content2 with different size".getBytes(StandardCharsets.UTF_8);
    Files.write(manifest1, content1);
    Files.write(manifest2, content2);

    // Setup registered versions
    ManifestStoreTableVersionPO entry1 =
        createMockEntry(1L, tableId, manifest1.toString(), (long) content1.length);
    ManifestStoreTableVersionPO entry2 =
        createMockEntry(2L, tableId, manifest2.toString(), (long) content2.length);

    when(versionService.listVersions(tableId, null, 1000))
        .thenReturn(Arrays.asList(entry1, entry2));
    when(versionService.versionExists(tableId, 1L)).thenReturn(true);
    when(versionService.versionExists(tableId, 2L)).thenReturn(true);

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertTrue(result.isConsistent());
    assertEquals(2, result.getVerifiedCount());
    assertTrue(result.getIssues().isEmpty());
  }

  @Test
  void testVerifyConsistency_MissingManifestFile() throws Exception {
    String tableId = "test.table";

    // Registered version but manifest file doesn't exist
    ManifestStoreTableVersionPO entry =
        createMockEntry(1L, tableId, "/nonexistent/path.manifest", 1024L);
    when(versionService.listVersions(tableId, null, 1000))
        .thenReturn(Collections.singletonList(entry));

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertFalse(result.isConsistent());
    assertEquals(1, result.getIssues().size());

    ConsistencyIssue issue = result.getIssues().get(0);
    assertEquals(IssueType.MISSING_MANIFEST_FILE, issue.getType());
    assertEquals(1L, issue.getVersion());
  }

  @Test
  void testVerifyConsistency_SizeMismatch() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create manifest file
    Path manifest1 = versionsDir.resolve("1.manifest");
    byte[] content = "actual content".getBytes(StandardCharsets.UTF_8);
    Files.write(manifest1, content);

    // Registered with different size
    ManifestStoreTableVersionPO entry =
        createMockEntry(1L, tableId, manifest1.toString(), 9999L); // Wrong size
    when(versionService.listVersions(tableId, null, 1000))
        .thenReturn(Collections.singletonList(entry));
    when(versionService.versionExists(tableId, 1L)).thenReturn(true);

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertFalse(result.isConsistent());
    assertEquals(1, result.getIssues().size());

    ConsistencyIssue issue = result.getIssues().get(0);
    assertEquals(IssueType.SIZE_MISMATCH, issue.getType());
    assertEquals(1L, issue.getVersion());
  }

  @Test
  void testVerifyConsistency_UnregisteredManifest() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create manifest file that's not registered
    Files.write(
        versionsDir.resolve("5.manifest"), "orphan content".getBytes(StandardCharsets.UTF_8));

    when(versionService.listVersions(tableId, null, 1000)).thenReturn(Collections.emptyList());
    when(versionService.versionExists(tableId, 5L)).thenReturn(false);

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertFalse(result.isConsistent());
    assertEquals(1, result.getIssues().size());

    ConsistencyIssue issue = result.getIssues().get(0);
    assertEquals(IssueType.UNREGISTERED_MANIFEST, issue.getType());
    assertEquals(5L, issue.getVersion());
  }

  @Test
  void testVerifyConsistency_MultipleIssues() throws Exception {
    String tableId = "test.table";
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(versionsDir);

    // Create some manifest files
    byte[] v2Content = "v2 content".getBytes(StandardCharsets.UTF_8);
    Files.write(versionsDir.resolve("2.manifest"), v2Content);
    Files.write(
        versionsDir.resolve("3.manifest"),
        "orphan content".getBytes(StandardCharsets.UTF_8)); // Unregistered

    // v1 is registered but file missing
    // v2 is registered and exists
    // v3 is unregistered orphan

    ManifestStoreTableVersionPO entry1 = createMockEntry(1L, tableId, "/missing/1.manifest", 100L);
    ManifestStoreTableVersionPO entry2 =
        createMockEntry(
            2L, tableId, versionsDir.resolve("2.manifest").toString(), (long) v2Content.length);

    when(versionService.listVersions(tableId, null, 1000))
        .thenReturn(Arrays.asList(entry1, entry2));
    when(versionService.versionExists(tableId, 1L)).thenReturn(false);
    when(versionService.versionExists(tableId, 2L)).thenReturn(true);
    when(versionService.versionExists(tableId, 3L)).thenReturn(false);

    VerificationResult result = handler.verifyConsistency(tableId, tempDir.toString());

    assertNotNull(result);
    assertFalse(result.isConsistent());
    assertEquals(2, result.getIssues().size()); // Missing v1 and unregistered v3
  }

  @Test
  void testVerifyConsistency_InvalidArguments() {
    // Null tableId
    assertThrows(
        IllegalArgumentException.class, () -> handler.verifyConsistency(null, tempDir.toString()));

    // Empty tableLocation
    assertThrows(IllegalArgumentException.class, () -> handler.verifyConsistency("table", ""));
  }

  // ========== Recover Failed Commit Tests ==========

  @Test
  void testRecoverFailedCommit_Success() throws Exception {
    String tableId = "test.table";
    String requestId = "failed-request-001";

    // Create staging and orphan files
    Path stagingDir = tempDir.resolve("_staging");
    Path versionsDir = tempDir.resolve("_versions");
    Files.createDirectories(stagingDir);
    Files.createDirectories(versionsDir);

    Files.write(
        stagingDir.resolve("staged.manifest"), "staged content".getBytes(StandardCharsets.UTF_8));
    Files.write(
        versionsDir.resolve("999.manifest"), "orphan content".getBytes(StandardCharsets.UTF_8));

    when(versionService.versionExists(tableId, 999L)).thenReturn(false);

    RecoveryResult result = handler.recoverFailedCommit(tableId, tempDir.toString(), requestId);

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(requestId, result.getRequestId());
    assertNotNull(result.getStagingCleanup());
    assertNotNull(result.getOrphanCleanup());

    // Verify staging file cleaned
    assertFalse(Files.exists(stagingDir.resolve("staged.manifest")));

    // Verify audit log was called for recovery
    verify(auditLogService)
        .logAudit(
            anyString(),
            eq(tableId),
            isNull(),
            eq("manifest-recovery-handler"),
            isNull(),
            eq(ManifestStoreAuditLogService.OperationType.RECOVERY),
            eq(ManifestStoreAuditLogService.ResultType.SUCCESS),
            eq("COMMIT_FAILURE"),
            eq("N/A"),
            anyString());
  }

  @Test
  void testRecoverFailedCommit_NoFilesToClean() {
    String tableId = "test.table";
    String requestId = "failed-request-002";

    RecoveryResult result = handler.recoverFailedCommit(tableId, tempDir.toString(), requestId);

    assertNotNull(result);
    assertTrue(result.isSuccess());
    assertEquals(0, result.getStagingCleanup().getCleanedCount());
    assertEquals(0, result.getOrphanCleanup().getCleanedCount());
  }

  @Test
  void testRecoverFailedCommit_InvalidArguments() {
    // Null tableId
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.recoverFailedCommit(null, tempDir.toString(), "request"));

    // Empty tableLocation
    assertThrows(
        IllegalArgumentException.class, () -> handler.recoverFailedCommit("table", "", "request"));
  }

  // ========== Constructor Tests ==========

  @Test
  void testConstructor_NullVersionService() {
    assertThrows(
        IllegalArgumentException.class, () -> new ManifestRecoveryHandler(null, auditLogService));
  }

  @Test
  void testConstructor_NullAuditLogService() {
    assertThrows(
        IllegalArgumentException.class, () -> new ManifestRecoveryHandler(versionService, null));
  }

  // ========== Result Classes Tests ==========

  @Test
  void testCleanupResult_Factories() {
    CleanupResult noOrphans = CleanupResult.noOrphans("table");
    assertTrue(noOrphans.isSuccess());
    assertEquals(0, noOrphans.getCleanedCount());

    CleanupResult success = CleanupResult.success("table", 5, Arrays.asList("path1", "path2"));
    assertTrue(success.isSuccess());
    assertEquals(5, success.getCleanedCount());
    assertEquals(2, success.getCleanedPaths().size());

    CleanupResult failed = CleanupResult.failed("table", "error message");
    assertFalse(failed.isSuccess());
    assertEquals("error message", failed.getErrorMessage());
  }

  @Test
  void testVerificationResult_Factories() {
    VerificationResult noManifests = VerificationResult.noManifests("table");
    assertTrue(noManifests.isConsistent());

    VerificationResult consistent = VerificationResult.consistent("table", 10);
    assertTrue(consistent.isConsistent());
    assertEquals(10, consistent.getVerifiedCount());

    List<ConsistencyIssue> issues =
        Arrays.asList(ConsistencyIssue.missingManifestFile("table", 1L, "/path"));
    VerificationResult inconsistent = VerificationResult.inconsistent("table", 0, issues);
    assertFalse(inconsistent.isConsistent());
    assertEquals(1, inconsistent.getIssues().size());

    VerificationResult failed = VerificationResult.failed("table", "error");
    assertFalse(failed.isConsistent());
    assertEquals("error", failed.getErrorMessage());
  }

  @Test
  void testConsistencyIssue_Factories() {
    ConsistencyIssue missing = ConsistencyIssue.missingManifestFile("table", 1L, "/missing/path");
    assertEquals(IssueType.MISSING_MANIFEST_FILE, missing.getType());
    assertEquals(1L, missing.getVersion());

    ConsistencyIssue unregistered =
        ConsistencyIssue.unregisteredManifest("table", 2L, "/unregistered/path");
    assertEquals(IssueType.UNREGISTERED_MANIFEST, unregistered.getType());

    ConsistencyIssue sizeMismatch = ConsistencyIssue.sizeMismatch("table", 3L, 100L, 200L);
    assertEquals(IssueType.SIZE_MISMATCH, sizeMismatch.getType());
    assertTrue(sizeMismatch.getDetails().contains("100"));
    assertTrue(sizeMismatch.getDetails().contains("200"));

    ConsistencyIssue verifyError = ConsistencyIssue.verifyError("table", 4L, "some error");
    assertEquals(IssueType.VERIFY_ERROR, verifyError.getType());
  }

  @Test
  void testRecoveryResult_Factories() {
    CleanupResult staging = CleanupResult.success("table", 2, Arrays.asList("s1", "s2"));
    CleanupResult orphan = CleanupResult.success("table", 1, Arrays.asList("o1"));

    RecoveryResult success = RecoveryResult.success("table", "request", staging, orphan);
    assertTrue(success.isSuccess());
    assertEquals("request", success.getRequestId());
    assertEquals(2, success.getStagingCleanup().getCleanedCount());
    assertEquals(1, success.getOrphanCleanup().getCleanedCount());

    RecoveryResult failed = RecoveryResult.failed("table", "request", "error");
    assertFalse(failed.isSuccess());
    assertEquals("error", failed.getErrorMessage());
  }

  @Test
  void testToStringMethods() {
    CleanupResult cleanup = CleanupResult.success("table", 5, Collections.emptyList());
    assertTrue(cleanup.toString().contains("table"));
    assertTrue(cleanup.toString().contains("cleanedCount=5"));

    VerificationResult verify = VerificationResult.consistent("table", 10);
    assertTrue(verify.toString().contains("verifiedCount=10"));

    RecoveryResult recovery =
        RecoveryResult.success(
            "table", "req", CleanupResult.noOrphans("t"), CleanupResult.noOrphans("t"));
    assertTrue(recovery.toString().contains("requestId=req"));

    ConsistencyIssue issue = ConsistencyIssue.missingManifestFile("table", 1L, "/path");
    assertTrue(issue.toString().contains("version=1"));
  }

  // ========== Helper Methods ==========

  private ManifestStoreTableVersionPO createMockEntry(
      Long version, String tableId, String manifestPath, Long size) {
    return ManifestStoreTableVersionPO.builder()
        .withId(version)
        .withTableId(tableId)
        .withVersion(version)
        .withManifestPath(manifestPath)
        .withManifestSize(size)
        .withETag("etag-" + version)
        .withRequestId("request-" + version)
        .withCreatedAt(System.currentTimeMillis())
        .withCreatedBy("lance-commit-handler")
        .withStatus(ManifestStoreTableVersionPO.Status.ACTIVE.getValue())
        .withDeletedAt(0L)
        .build();
  }
}
