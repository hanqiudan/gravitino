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
package org.apache.gravitino.lance.common.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.model.CommitTableRequest;
import org.apache.gravitino.lance.common.model.CommitTableRequest.OperationType;
import org.apache.gravitino.lance.common.model.CommitTableResult;
import org.apache.gravitino.lance.common.ops.LanceTableOperations;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lance.namespace.model.CreateTableResponse;

/** Unit tests for CommitTableServiceImpl. */
class TestCommitTableServiceImpl {

  private ManifestStoreTableVersionService versionService;
  private LanceTableOperations lanceTableOps;
  private CommitTableServiceImpl commitTableService;

  @BeforeEach
  void setUp() {
    versionService = mock(ManifestStoreTableVersionService.class);
    lanceTableOps = mock(LanceTableOperations.class);
    commitTableService = new CommitTableServiceImpl(versionService, lanceTableOps);
  }

  @Test
  void testCommitTable_Success() {
    // Setup request
    CommitTableRequest request = createTestRequest(OperationType.CREATE);

    // Mock version service behavior
    when(versionService.getLatestVersion(anyString())).thenReturn(null); // No existing version
    when(versionService.getNextVersionToReserve(anyString())).thenReturn(1L);

    ManifestStoreTableVersionPO reservedVersion = createPendingVersion(1L, request.getRequestId());
    when(versionService.reserveVersion(anyString(), anyLong(), anyString(), anyString()))
        .thenReturn(reservedVersion);

    // Mock Lance write
    CreateTableResponse lanceResponse = mock(CreateTableResponse.class);
    when(lanceResponse.getVersion()).thenReturn(100L);
    when(lanceTableOps.createTable(
            anyString(), anyString(), anyString(), anyString(), anyMap(), any(byte[].class)))
        .thenReturn(lanceResponse);

    // Mock confirm
    ManifestStoreTableVersionPO confirmedVersion = createActiveVersion(1L, 100L);
    when(versionService.confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull()))
        .thenReturn(confirmedVersion);

    // Execute
    CommitTableResult result = commitTableService.commitTable(request);

    // Verify
    assertNotNull(result);
    assertEquals(1L, result.getManifestStoreVersion());
    assertEquals(100L, result.getLanceInternalVersion());
    assertEquals(request.getTableId(), result.getTableId());
    assertFalse(result.isIdempotent());

    // Verify interactions
    verify(versionService).getNextVersionToReserve(request.getTableId());
    verify(versionService)
        .reserveVersion(request.getTableId(), 1L, request.getRequestId(), request.getCreatedBy());
    verify(lanceTableOps)
        .createTable(
            anyString(), anyString(), anyString(), anyString(), anyMap(), any(byte[].class));
    verify(versionService)
        .confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull());
  }

  @Test
  void testCommitTable_IdempotentRequest() {
    // Setup request
    CommitTableRequest request = createTestRequest(OperationType.CREATE);

    // Mock existing version with same requestId (idempotent case)
    ManifestStoreTableVersionPO existingVersion =
        createActiveVersionWithRequestId(1L, 100L, request.getRequestId());
    when(versionService.getLatestVersion(anyString())).thenReturn(existingVersion);

    // Execute
    CommitTableResult result = commitTableService.commitTable(request);

    // Verify
    assertNotNull(result);
    assertTrue(result.isIdempotent());
    assertEquals(request.getRequestId(), result.getRequestId());

    // Verify no new operations performed
    verify(versionService, never())
        .reserveVersion(anyString(), anyLong(), anyString(), anyString());
    verify(lanceTableOps, never())
        .createTable(
            anyString(), anyString(), anyString(), anyString(), anyMap(), any(byte[].class));
  }

  @Test
  void testCommitTable_VersionConflictWithRetry() {
    // Setup request
    CommitTableRequest request = createTestRequest(OperationType.CREATE);

    // Mock version service
    when(versionService.getLatestVersion(anyString())).thenReturn(null);
    when(versionService.getNextVersionToReserve(anyString())).thenReturn(1L, 2L, 3L);

    // First reservation attempt fails
    when(versionService.reserveVersion(anyString(), eq(1L), anyString(), anyString()))
        .thenThrow(
            new ManifestStoreVersionConflictException("Conflict", request.getTableId(), 1L, 0L));

    // Second reservation succeeds
    ManifestStoreTableVersionPO reservedVersion = createPendingVersion(2L, request.getRequestId());
    when(versionService.reserveVersion(anyString(), eq(2L), anyString(), anyString()))
        .thenReturn(reservedVersion);

    // Mock Lance write
    CreateTableResponse lanceResponse = mock(CreateTableResponse.class);
    when(lanceResponse.getVersion()).thenReturn(101L);
    when(lanceTableOps.createTable(
            anyString(), anyString(), anyString(), anyString(), anyMap(), any(byte[].class)))
        .thenReturn(lanceResponse);

    // Mock confirm
    ManifestStoreTableVersionPO confirmedVersion = createActiveVersion(2L, 101L);
    when(versionService.confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull()))
        .thenReturn(confirmedVersion);

    // Execute
    CommitTableResult result = commitTableService.commitTable(request);

    // Verify
    assertNotNull(result);
    assertEquals(2L, result.getManifestStoreVersion());
    assertEquals(101L, result.getLanceInternalVersion());

    // Verify retry happened
    verify(versionService, times(2))
        .reserveVersion(anyString(), anyLong(), anyString(), anyString());
  }

  @Test
  void testCommitTable_AppendOperation() {
    // Setup append request
    CommitTableRequest request = createTestRequest(OperationType.APPEND);

    // Mock version service
    when(versionService.getLatestVersion(anyString())).thenReturn(null);
    when(versionService.getNextVersionToReserve(anyString())).thenReturn(1L);

    ManifestStoreTableVersionPO reservedVersion = createPendingVersion(1L, request.getRequestId());
    when(versionService.reserveVersion(anyString(), anyLong(), anyString(), anyString()))
        .thenReturn(reservedVersion);

    // Mock Lance write
    CreateTableResponse lanceResponse = mock(CreateTableResponse.class);
    when(lanceResponse.getVersion()).thenReturn(102L);
    when(lanceTableOps.createTable(
            anyString(), eq("exist_ok"), anyString(), anyString(), anyMap(), any(byte[].class)))
        .thenReturn(lanceResponse);

    // Mock confirm
    ManifestStoreTableVersionPO confirmedVersion = createActiveVersion(1L, 102L);
    when(versionService.confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull()))
        .thenReturn(confirmedVersion);

    // Execute
    CommitTableResult result = commitTableService.commitTable(request);

    // Verify
    assertNotNull(result);
    assertEquals(102L, result.getLanceInternalVersion());

    // Verify Lance mode is "exist_ok" for APPEND
    verify(lanceTableOps)
        .createTable(
            anyString(), eq("exist_ok"), anyString(), anyString(), anyMap(), any(byte[].class));
  }

  @Test
  void testCommitTable_OverwriteOperation() {
    // Setup overwrite request
    CommitTableRequest request = createTestRequest(OperationType.OVERWRITE);

    // Mock version service
    when(versionService.getLatestVersion(anyString())).thenReturn(null);
    when(versionService.getNextVersionToReserve(anyString())).thenReturn(1L);

    ManifestStoreTableVersionPO reservedVersion = createPendingVersion(1L, request.getRequestId());
    when(versionService.reserveVersion(anyString(), anyLong(), anyString(), anyString()))
        .thenReturn(reservedVersion);

    // Mock Lance write
    CreateTableResponse lanceResponse = mock(CreateTableResponse.class);
    when(lanceResponse.getVersion()).thenReturn(103L);
    when(lanceTableOps.createTable(
            anyString(), eq("overwrite"), anyString(), anyString(), anyMap(), any(byte[].class)))
        .thenReturn(lanceResponse);

    // Mock confirm
    ManifestStoreTableVersionPO confirmedVersion = createActiveVersion(1L, 103L);
    when(versionService.confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull()))
        .thenReturn(confirmedVersion);

    // Execute
    CommitTableResult result = commitTableService.commitTable(request);

    // Verify
    assertNotNull(result);

    // Verify Lance mode is "overwrite" for OVERWRITE
    verify(lanceTableOps)
        .createTable(
            anyString(), eq("overwrite"), anyString(), anyString(), anyMap(), any(byte[].class));
  }

  @Test
  void testBatchCommitTables_Success() {
    // Setup requests
    CommitTableRequest request1 = createTestRequest(OperationType.CREATE, "table1", "req1");
    CommitTableRequest request2 = createTestRequest(OperationType.CREATE, "table2", "req2");
    List<CommitTableRequest> requests = List.of(request1, request2);

    // Mock for both tables
    when(versionService.getLatestVersion(anyString())).thenReturn(null);
    when(versionService.getNextVersionToReserve(anyString())).thenReturn(1L);

    ManifestStoreTableVersionPO reservedVersion1 = createPendingVersion(1L, "req1");
    ManifestStoreTableVersionPO reservedVersion2 = createPendingVersion(1L, "req2");
    when(versionService.reserveVersion(eq("table1"), anyLong(), eq("req1"), anyString()))
        .thenReturn(reservedVersion1);
    when(versionService.reserveVersion(eq("table2"), anyLong(), eq("req2"), anyString()))
        .thenReturn(reservedVersion2);

    // Mock Lance writes
    CreateTableResponse lanceResponse = mock(CreateTableResponse.class);
    when(lanceResponse.getVersion()).thenReturn(100L);
    when(lanceTableOps.createTable(
            anyString(), anyString(), anyString(), anyString(), anyMap(), any(byte[].class)))
        .thenReturn(lanceResponse);

    // Mock confirms
    ManifestStoreTableVersionPO confirmedVersion = createActiveVersion(1L, 100L);
    when(versionService.confirmVersion(
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            anyLong(),
            anyString(),
            isNull()))
        .thenReturn(confirmedVersion);

    // Execute
    List<CommitTableResult> results = commitTableService.batchCommitTables(requests);

    // Verify
    assertNotNull(results);
    assertEquals(2, results.size());
    for (CommitTableResult result : results) {
      assertNotNull(result);
      assertEquals(1L, result.getManifestStoreVersion());
      assertEquals(100L, result.getLanceInternalVersion());
    }
  }

  @Test
  void testBatchCommitTables_EmptyListThrows() {
    assertThrows(
        IllegalArgumentException.class,
        () -> {
          commitTableService.batchCommitTables(Collections.emptyList());
        });
  }

  @Test
  void testBatchCommitTables_NullListThrows() {
    assertThrows(
        IllegalArgumentException.class,
        () -> {
          commitTableService.batchCommitTables(null);
        });
  }

  @Test
  void testConstructor_NullVersionServiceThrows() {
    assertThrows(
        IllegalArgumentException.class,
        () -> {
          new CommitTableServiceImpl(null, lanceTableOps);
        });
  }

  @Test
  void testConstructor_NullLanceTableOpsThrows() {
    assertThrows(
        IllegalArgumentException.class,
        () -> {
          new CommitTableServiceImpl(versionService, null);
        });
  }

  // ========== Helper Methods ==========

  private CommitTableRequest createTestRequest(OperationType operationType) {
    return createTestRequest(operationType, "test.table", "test-request-id");
  }

  private CommitTableRequest createTestRequest(
      OperationType operationType, String tableId, String requestId) {
    Map<String, String> properties = new HashMap<>();
    properties.put("key1", "value1");

    return CommitTableRequest.builder()
        .tableId(tableId)
        .tableLocation("/tmp/lance/" + tableId)
        .operationType(operationType)
        .arrowStreamBody(new byte[] {1, 2, 3})
        .schemaJson("{\"fields\":[]}")
        .properties(properties)
        .requestId(requestId)
        .createdBy("test-user")
        .build();
  }

  private ManifestStoreTableVersionPO createPendingVersion(Long version, String requestId) {
    return ManifestStoreTableVersionPO.builder()
        .withTableId("test.table")
        .withVersion(version)
        .withStatus(ManifestStoreTableVersionPO.Status.PENDING.getValue())
        .withRequestId(requestId)
        .withCreatedBy("test-user")
        .withCreatedAt(System.currentTimeMillis())
        .withDeletedAt(0L)
        .build();
  }

  private ManifestStoreTableVersionPO createActiveVersion(
      Long manifestStoreVersion, Long lanceInternalVersion) {
    return ManifestStoreTableVersionPO.builder()
        .withTableId("test.table")
        .withVersion(manifestStoreVersion)
        .withLanceInternalVersion(lanceInternalVersion)
        .withManifestPath("/tmp/lance/_versions/" + lanceInternalVersion + ".manifest")
        .withManifestSize(1024L)
        .withETag("abc123")
        .withStatus(ManifestStoreTableVersionPO.Status.ACTIVE.getValue())
        .withRequestId("test-request-id")
        .withCreatedBy("test-user")
        .withCreatedAt(System.currentTimeMillis())
        .withDeletedAt(0L)
        .build();
  }

  private ManifestStoreTableVersionPO createActiveVersionWithRequestId(
      Long manifestStoreVersion, Long lanceInternalVersion, String requestId) {
    return ManifestStoreTableVersionPO.builder()
        .withTableId("test.table")
        .withVersion(manifestStoreVersion)
        .withLanceInternalVersion(lanceInternalVersion)
        .withManifestPath("/tmp/lance/_versions/" + lanceInternalVersion + ".manifest")
        .withManifestSize(1024L)
        .withETag("abc123")
        .withStatus(ManifestStoreTableVersionPO.Status.ACTIVE.getValue())
        .withRequestId(requestId)
        .withCreatedBy("test-user")
        .withCreatedAt(System.currentTimeMillis())
        .withDeletedAt(0L)
        .build();
  }
}
