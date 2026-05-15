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
package org.apache.gravitino.lance.common.conflict;

import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Unit tests for ConflictHandlingAdapter. */
class TestConflictHandlingAdapter {

  private ManifestStoreTableVersionService versionService;
  private ConflictHandlingAdapter adapter;

  @BeforeEach
  void setUp() {
    versionService = Mockito.mock(ManifestStoreTableVersionService.class);
    adapter = new ConflictHandlingAdapter(versionService);
  }

  @Test
  void testCheckConflict_NoConflict() {
    String tableId = "namespace$table";
    Long proposedVersion = 2L;

    // No existing version at proposed version
    Mockito.when(versionService.getVersion(tableId, proposedVersion)).thenReturn(null);
    // Latest version is less than proposed
    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(1L)
            .withManifestPath("/path/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(latest);

    ConflictHandlingAdapter.ConflictInfo conflict = adapter.checkConflict(tableId, proposedVersion);

    Assertions.assertNull(conflict, "No conflict should be detected");
  }

  @Test
  void testCheckConflict_VersionExists() {
    String tableId = "namespace$table";
    Long proposedVersion = 1L;

    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(1L)
            .withManifestPath("/path/1.manifest")
            .withETag("etag123")
            .withRequestId("req-123")
            .withCreatedAt(123456789L)
            .withDeletedAt(0L)
            .build();

    Mockito.when(versionService.getVersion(tableId, proposedVersion)).thenReturn(existing);
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(existing);

    ConflictHandlingAdapter.ConflictInfo conflict = adapter.checkConflict(tableId, proposedVersion);

    Assertions.assertNotNull(conflict, "Conflict should be detected");
    Assertions.assertEquals(tableId, conflict.getTableId());
    Assertions.assertEquals(proposedVersion, conflict.getProposedVersion());
    Assertions.assertEquals(1L, conflict.getExistingVersion());
    Assertions.assertEquals("/path/1.manifest", conflict.getExistingManifestPath());
    Assertions.assertEquals("etag123", conflict.getExistingETag());
    Assertions.assertEquals("req-123", conflict.getExistingRequestId());
  }

  @Test
  void testCheckConflict_VersionLessThanLatest() {
    String tableId = "namespace$table";
    Long proposedVersion = 1L;

    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(2L)
            .withManifestPath("/path/2.manifest")
            .withETag("etag456")
            .withRequestId("req-456")
            .withCreatedAt(123456789L)
            .withDeletedAt(0L)
            .build();

    Mockito.when(versionService.getVersion(tableId, proposedVersion)).thenReturn(null);
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(latest);

    ConflictHandlingAdapter.ConflictInfo conflict = adapter.checkConflict(tableId, proposedVersion);

    Assertions.assertNotNull(conflict, "Conflict should be detected");
    Assertions.assertEquals(proposedVersion, conflict.getProposedVersion());
    Assertions.assertEquals(2L, conflict.getExistingVersion());
  }

  @Test
  void testResolveConflict_FailFast() {
    String tableId = "namespace$table";
    ConflictHandlingAdapter.ConflictInfo conflictInfo =
        new ConflictHandlingAdapter.ConflictInfo(
            tableId, 1L, 1L, 1L, "/path/1.manifest", "etag123", "req-123", 123456789L);

    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () ->
            adapter.resolveConflict(
                conflictInfo, ConflictHandlingAdapter.ConflictResolutionStrategy.FAIL_FAST));
  }

  @Test
  void testResolveConflict_Retry() {
    String tableId = "namespace$table";
    ConflictHandlingAdapter.ConflictInfo conflictInfo =
        new ConflictHandlingAdapter.ConflictInfo(
            tableId, 1L, 1L, 1L, "/path/1.manifest", "etag123", "req-123", 123456789L);

    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(1L)
            .withManifestPath("/path/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(latest);

    ConflictHandlingAdapter.ResolvedVersion resolved =
        adapter.resolveConflict(
            conflictInfo, ConflictHandlingAdapter.ConflictResolutionStrategy.RETRY);

    Assertions.assertEquals(tableId, resolved.getTableId());
    Assertions.assertEquals(2L, resolved.getVersion()); // 1 + 1 = 2
    Assertions.assertEquals(
        ConflictHandlingAdapter.ConflictResolutionStrategy.RETRY, resolved.getStrategyUsed());
  }

  @Test
  void testResolveConflict_Overwrite() {
    String tableId = "namespace$table";
    ConflictHandlingAdapter.ConflictInfo conflictInfo =
        new ConflictHandlingAdapter.ConflictInfo(
            tableId, 1L, 1L, 1L, "/path/1.manifest", "etag123", "req-123", 123456789L);

    ConflictHandlingAdapter.ResolvedVersion resolved =
        adapter.resolveConflict(
            conflictInfo, ConflictHandlingAdapter.ConflictResolutionStrategy.OVERWRITE);

    Assertions.assertEquals(tableId, resolved.getTableId());
    Assertions.assertEquals(1L, resolved.getVersion()); // Same version for overwrite
    Assertions.assertEquals(
        ConflictHandlingAdapter.ConflictResolutionStrategy.OVERWRITE, resolved.getStrategyUsed());
  }

  @Test
  void testGetNextSafeVersion_NoExistingVersions() {
    String tableId = "namespace$table";
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(null);

    Long nextSafe = adapter.getNextSafeVersion(tableId);

    Assertions.assertEquals(1L, nextSafe);
  }

  @Test
  void testGetNextSafeVersion_WithExistingVersions() {
    String tableId = "namespace$table";
    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(5L)
            .withManifestPath("/path/5.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(latest);

    Long nextSafe = adapter.getNextSafeVersion(tableId);

    Assertions.assertEquals(6L, nextSafe);
  }

  @Test
  void testIsVersionSafe_True() {
    String tableId = "namespace$table";
    Long version = 3L;

    Mockito.when(versionService.getVersion(tableId, version)).thenReturn(null);
    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(2L)
            .withManifestPath("/path/2.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(latest);

    Assertions.assertTrue(adapter.isVersionSafe(tableId, version));
  }

  @Test
  void testIsVersionSafe_False() {
    String tableId = "namespace$table";
    Long version = 1L;

    ManifestStoreTableVersionPO existing =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(1L)
            .withManifestPath("/path/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getVersion(tableId, version)).thenReturn(existing);
    Mockito.when(versionService.getLatestVersion(tableId)).thenReturn(existing);

    Assertions.assertFalse(adapter.isVersionSafe(tableId, version));
  }

  @Test
  void testConstructor_DefaultValues() {
    ConflictHandlingAdapter defaultAdapter = new ConflictHandlingAdapter(versionService);

    // Verify default strategy is FAIL_FAST by checking conflict resolution throws
    ConflictHandlingAdapter.ConflictInfo conflictInfo =
        new ConflictHandlingAdapter.ConflictInfo("table", 1L, 1L, 1L, "/path", "etag", "req", 123L);

    Assertions.assertThrows(
        ManifestStoreVersionConflictException.class,
        () -> defaultAdapter.resolveConflict(conflictInfo));
  }

  @Test
  void testConstructor_CustomValues() {
    ConflictHandlingAdapter customAdapter =
        new ConflictHandlingAdapter(
            versionService, ConflictHandlingAdapter.ConflictResolutionStrategy.RETRY, 5, 500);

    ManifestStoreTableVersionPO latest =
        ManifestStoreTableVersionPO.builder()
            .withTableId("table")
            .withVersion(1L)
            .withManifestPath("/path/1.manifest")
            .withDeletedAt(0L)
            .build();
    Mockito.when(versionService.getLatestVersion("table")).thenReturn(latest);

    ConflictHandlingAdapter.ConflictInfo conflictInfo =
        new ConflictHandlingAdapter.ConflictInfo("table", 1L, 1L, 1L, "/path", "etag", "req", 123L);

    ConflictHandlingAdapter.ResolvedVersion resolved = customAdapter.resolveConflict(conflictInfo);
    Assertions.assertEquals(2L, resolved.getVersion());
  }

  @Test
  void testConstructor_InvalidArguments() {
    Assertions.assertThrows(
        IllegalArgumentException.class, () -> new ConflictHandlingAdapter(null));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            new ConflictHandlingAdapter(
                versionService,
                ConflictHandlingAdapter.ConflictResolutionStrategy.FAIL_FAST,
                -1,
                1000));

    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            new ConflictHandlingAdapter(
                versionService,
                ConflictHandlingAdapter.ConflictResolutionStrategy.FAIL_FAST,
                3,
                -1));
  }

  @Test
  void testCheckConflict_InvalidArguments() {
    Assertions.assertThrows(IllegalArgumentException.class, () -> adapter.checkConflict(null, 1L));

    Assertions.assertThrows(
        IllegalArgumentException.class, () -> adapter.checkConflict("table", null));

    Assertions.assertThrows(
        IllegalArgumentException.class, () -> adapter.checkConflict("table", 0L));

    Assertions.assertThrows(
        IllegalArgumentException.class, () -> adapter.checkConflict("table", -1L));
  }

  @Test
  void testResolveConflict_NullConflictInfo() {
    Assertions.assertThrows(IllegalArgumentException.class, () -> adapter.resolveConflict(null));
  }
}
