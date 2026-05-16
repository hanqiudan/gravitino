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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.lance.common.service.LanceTableVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unit tests for LanceVersionRecoveryHandler. */
class TestLanceVersionRecoveryHandler {

  @TempDir Path tempDir;

  private LanceTableVersionService versionService;
  private LanceVersionRecoveryHandler handler;

  @BeforeEach
  void setUp() {
    versionService = mock(LanceTableVersionService.class);
    handler = new LanceVersionRecoveryHandler(versionService);
  }

  @Test
  void testHandlerConstruction() {
    assertNotNull(handler);
  }

  @Test
  void testHandlerConstructionNullService() {
    assertThrows(IllegalArgumentException.class, () -> new LanceVersionRecoveryHandler(null));
  }

  @Test
  void testCleanupOrphanManifestsNoDirectory() {
    // No _versions directory
    LanceVersionRecoveryHandler.CleanupResult result =
        handler.cleanupOrphanManifests("catalog.schema.table", tempDir.toString());

    assertTrue(result.isSuccess());
    assertEquals(0, result.getOrphanCount());
  }

  @Test
  void testCleanupOrphanManifestsNoOrphans() throws Exception {
    // Create _versions directory with registered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path manifestFile = versionsPath.resolve("1.manifest");
    Files.writeString(manifestFile, "test manifest");

    // Mock: version is registered
    when(versionService.versionExists(anyString(), anyLong())).thenReturn(true);

    LanceVersionRecoveryHandler.CleanupResult result =
        handler.cleanupOrphanManifests("catalog.schema.table", tempDir.toString());

    assertTrue(result.isSuccess());
    assertEquals(0, result.getOrphanCount());
    assertTrue(Files.exists(manifestFile)); // Not deleted
  }

  @Test
  void testCleanupOrphanManifestsWithOrphans() throws Exception {
    // Create _versions directory with unregistered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path orphanManifest = versionsPath.resolve("11.manifest");
    Files.writeString(orphanManifest, "orphan manifest");

    // Mock: version not registered
    when(versionService.versionExists("catalog.schema.table", 11L)).thenReturn(false);

    LanceVersionRecoveryHandler.CleanupResult result =
        handler.cleanupOrphanManifests("catalog.schema.table", tempDir.toString());

    assertTrue(result.isSuccess());
    assertEquals(1, result.getOrphanCount());
    assertFalse(Files.exists(orphanManifest)); // Deleted
  }

  @Test
  void testCleanupOrphanManifestsMultipleOrphans() throws Exception {
    // Create _versions directory with multiple manifests
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);

    Path manifest1 = versionsPath.resolve("1.manifest");
    Files.writeString(manifest1, "registered manifest");
    Path orphan1 = versionsPath.resolve("11.manifest");
    Files.writeString(orphan1, "orphan manifest 1");
    Path orphan2 = versionsPath.resolve("12.manifest");
    Files.writeString(orphan2, "orphan manifest 2");

    // Mock: version 1 registered, 11 and 12 not registered
    when(versionService.versionExists("catalog.schema.table", 1L)).thenReturn(true);
    when(versionService.versionExists("catalog.schema.table", 11L)).thenReturn(false);
    when(versionService.versionExists("catalog.schema.table", 12L)).thenReturn(false);

    LanceVersionRecoveryHandler.CleanupResult result =
        handler.cleanupOrphanManifests("catalog.schema.table", tempDir.toString());

    assertTrue(result.isSuccess());
    assertEquals(2, result.getOrphanCount());
    assertTrue(Files.exists(manifest1)); // Not deleted (registered)
    assertFalse(Files.exists(orphan1)); // Deleted (orphan)
    assertFalse(Files.exists(orphan2)); // Deleted (orphan)
  }

  @Test
  void testCleanupOrphanManifestsInvalidFileName() throws Exception {
    // Create _versions directory with invalid manifest file name
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path invalidManifest = versionsPath.resolve("invalid.manifest");
    Files.writeString(invalidManifest, "invalid file");

    LanceVersionRecoveryHandler.CleanupResult result =
        handler.cleanupOrphanManifests("catalog.schema.table", tempDir.toString());

    assertTrue(result.isSuccess());
    assertEquals(0, result.getOrphanCount()); // Invalid file skipped
    assertTrue(Files.exists(invalidManifest)); // Not deleted (skipped)
  }

  @Test
  void testCleanupOrphanManifestsValidation() {
    // Null table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests(null, "/path"));

    // Empty table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests("", "/path"));

    // Null table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests("table", null));

    // Empty table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.cleanupOrphanManifests("table", ""));
  }

  @Test
  void testVerifyConsistencyNoDirectory() {
    // No _versions directory
    when(versionService.listVersions(anyString(), any(), any(int.class)))
        .thenReturn(Collections.emptyList());

    LanceVersionRecoveryHandler.VerificationResult result =
        handler.verifyConsistency("catalog.schema.table", tempDir.toString());

    assertTrue(result.isConsistent());
    assertEquals(0, result.getIssueCount());
  }

  @Test
  void testVerifyConsistencyConsistentState() throws Exception {
    // Create _versions directory with registered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path manifestFile = versionsPath.resolve("1.manifest");
    Files.writeString(manifestFile, "test manifest");

    // Mock: version registered with correct path
    CreateTableVersionResponse versionInfo =
        CreateTableVersionResponse.builder()
            .tableId("catalog.schema.table")
            .version(1L)
            .manifestPath(manifestFile.toString())
            .build();

    when(versionService.listVersions(anyString(), any(), any(int.class)))
        .thenReturn(Collections.singletonList(versionInfo));
    when(versionService.versionExists(anyString(), anyLong())).thenReturn(true);

    LanceVersionRecoveryHandler.VerificationResult result =
        handler.verifyConsistency("catalog.schema.table", tempDir.toString());

    assertTrue(result.isConsistent());
    assertEquals(0, result.getIssueCount());
  }

  @Test
  void testVerifyConsistencyMissingManifestFile() throws Exception {
    // Mock: version registered but manifest file missing
    CreateTableVersionResponse versionInfo =
        CreateTableVersionResponse.builder()
            .tableId("catalog.schema.table")
            .version(1L)
            .manifestPath("/nonexistent/path/1.manifest")
            .build();

    when(versionService.listVersions(anyString(), any(), any(int.class)))
        .thenReturn(Collections.singletonList(versionInfo));

    LanceVersionRecoveryHandler.VerificationResult result =
        handler.verifyConsistency("catalog.schema.table", tempDir.toString());

    assertFalse(result.isConsistent());
    assertEquals(1, result.getIssueCount());
    assertEquals(
        LanceVersionRecoveryHandler.ConsistencyIssue.Type.MISSING_MANIFEST_FILE,
        result.getIssues().get(0).getType());
  }

  @Test
  void testVerifyConsistencyUnregisteredManifest() throws Exception {
    // Create _versions directory with unregistered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path orphanManifest = versionsPath.resolve("11.manifest");
    Files.writeString(orphanManifest, "orphan manifest");

    // Mock: no versions registered
    when(versionService.listVersions(anyString(), any(), any(int.class)))
        .thenReturn(Collections.emptyList());
    when(versionService.versionExists(anyString(), anyLong())).thenReturn(false);

    LanceVersionRecoveryHandler.VerificationResult result =
        handler.verifyConsistency("catalog.schema.table", tempDir.toString());

    assertFalse(result.isConsistent());
    assertEquals(1, result.getIssueCount());
    assertEquals(
        LanceVersionRecoveryHandler.ConsistencyIssue.Type.UNREGISTERED_MANIFEST,
        result.getIssues().get(0).getType());
  }

  @Test
  void testVerifyConsistencyValidation() {
    // Null table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.verifyConsistency(null, "/path"));

    // Empty table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.verifyConsistency("", "/path"));

    // Null table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.verifyConsistency("table", null));

    // Empty table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.verifyConsistency("table", ""));
  }

  @Test
  void testFindUnregisteredVersionsNoDirectory() {
    List<LanceVersionRecoveryHandler.UnregisteredVersion> result =
        handler.findUnregisteredVersions("catalog.schema.table", tempDir.toString());

    assertTrue(result.isEmpty());
  }

  @Test
  void testFindUnregisteredVersionsNoUnregistered() throws Exception {
    // Create _versions directory with registered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path manifestFile = versionsPath.resolve("1.manifest");
    Files.writeString(manifestFile, "test manifest");

    // Mock: version registered
    when(versionService.versionExists(anyString(), anyLong())).thenReturn(true);

    List<LanceVersionRecoveryHandler.UnregisteredVersion> result =
        handler.findUnregisteredVersions("catalog.schema.table", tempDir.toString());

    assertTrue(result.isEmpty());
  }

  @Test
  void testFindUnregisteredVersionsWithUnregistered() throws Exception {
    // Create _versions directory with unregistered manifest
    Path versionsPath = tempDir.resolve("_versions");
    Files.createDirectories(versionsPath);
    Path orphanManifest = versionsPath.resolve("11.manifest");
    Files.writeString(orphanManifest, "orphan manifest content");

    // Mock: version not registered
    when(versionService.versionExists("catalog.schema.table", 11L)).thenReturn(false);

    List<LanceVersionRecoveryHandler.UnregisteredVersion> result =
        handler.findUnregisteredVersions("catalog.schema.table", tempDir.toString());

    assertEquals(1, result.size());
    assertEquals("catalog.schema.table", result.get(0).getTableId());
    assertEquals(11L, result.get(0).getVersion());
    assertEquals(orphanManifest.toString(), result.get(0).getManifestPath());
    assertTrue(result.get(0).getManifestSize() > 0);
  }

  @Test
  void testFindUnregisteredVersionsValidation() {
    // Null table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.findUnregisteredVersions(null, "/path"));

    // Empty table ID
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.findUnregisteredVersions("", "/path"));

    // Null table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.findUnregisteredVersions("table", null));

    // Empty table location
    assertThrows(
        IllegalArgumentException.class,
        () -> handler.findUnregisteredVersions("table", ""));
  }

  @Test
  void testCleanupResultFactories() {
    LanceVersionRecoveryHandler.CleanupResult noOrphans =
        LanceVersionRecoveryHandler.CleanupResult.noOrphans("table");
    assertTrue(noOrphans.isSuccess());
    assertEquals(0, noOrphans.getOrphanCount());

    LanceVersionRecoveryHandler.CleanupResult success =
        LanceVersionRecoveryHandler.CleanupResult.success("table", 2, List.of("/path1", "/path2"));
    assertTrue(success.isSuccess());
    assertEquals(2, success.getOrphanCount());

    LanceVersionRecoveryHandler.CleanupResult error =
        LanceVersionRecoveryHandler.CleanupResult.error("table", "error message");
    assertFalse(error.isSuccess());
    assertNotNull(error.getErrorMessage());
  }

  @Test
  void testCleanupResultToString() {
    LanceVersionRecoveryHandler.CleanupResult result =
        LanceVersionRecoveryHandler.CleanupResult.success("table", 1, List.of("/path"));

    String str = result.toString();
    assertTrue(str.contains("table"));
    assertTrue(str.contains("success"));
    assertTrue(str.contains("1"));
  }

  @Test
  void testConsistencyIssueConstruction() {
    LanceVersionRecoveryHandler.ConsistencyIssue issue =
        new LanceVersionRecoveryHandler.ConsistencyIssue(
            LanceVersionRecoveryHandler.ConsistencyIssue.Type.MISSING_MANIFEST_FILE,
            "table",
            11L,
            "message");

    assertEquals(
        LanceVersionRecoveryHandler.ConsistencyIssue.Type.MISSING_MANIFEST_FILE,
        issue.getType());
    assertEquals("table", issue.getTableId());
    assertEquals(11L, issue.getVersion());
    assertEquals("message", issue.getMessage());
  }

  @Test
  void testConsistencyIssueToString() {
    LanceVersionRecoveryHandler.ConsistencyIssue issue =
        new LanceVersionRecoveryHandler.ConsistencyIssue(
            LanceVersionRecoveryHandler.ConsistencyIssue.Type.UNREGISTERED_MANIFEST,
            "table",
            11L,
            "message");

    String str = issue.toString();
    assertTrue(str.contains("UNREGISTERED_MANIFEST"));
    assertTrue(str.contains("table"));
    assertTrue(str.contains("11"));
  }

  @Test
  void testUnregisteredVersionConstruction() {
    LanceVersionRecoveryHandler.UnregisteredVersion uv =
        new LanceVersionRecoveryHandler.UnregisteredVersion("table", 11L, "/path", 1234L);

    assertEquals("table", uv.getTableId());
    assertEquals(11L, uv.getVersion());
    assertEquals("/path", uv.getManifestPath());
    assertEquals(1234L, uv.getManifestSize());
  }

  @Test
  void testUnregisteredVersionToString() {
    LanceVersionRecoveryHandler.UnregisteredVersion uv =
        new LanceVersionRecoveryHandler.UnregisteredVersion("table", 11L, "/path", 1234L);

    String str = uv.toString();
    assertTrue(str.contains("table"));
    assertTrue(str.contains("11"));
    assertTrue(str.contains("/path"));
    assertTrue(str.contains("1234"));
  }
}