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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.apache.gravitino.lance.common.exception.TableVersionAlreadyExistsException;
import org.apache.gravitino.lance.common.mapper.LanceTableVersionMapper;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.lance.common.po.LanceTableVersionPO;
import org.apache.gravitino.lance.common.service.LanceTableVersionService;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Unit tests for LanceTableVersionServiceImpl (Register Pattern). */
class TestLanceTableVersionServiceImpl {

  private SqlSessionFactory sqlSessionFactory;
  private SqlSession sqlSession;
  private LanceTableVersionMapper mapper;
  private LanceTableVersionServiceImpl service;

  @BeforeEach
  void setUp() {
    sqlSessionFactory = mock(SqlSessionFactory.class);
    sqlSession = mock(SqlSession.class);
    mapper = mock(LanceTableVersionMapper.class);

    when(sqlSessionFactory.openSession(any(Boolean.class))).thenReturn(sqlSession);
    when(sqlSession.getMapper(LanceTableVersionMapper.class)).thenReturn(mapper);
    when(sqlSessionFactory.openSession()).thenReturn(sqlSession);

    service = new LanceTableVersionServiceImpl(sqlSessionFactory);
  }

  @Test
  void testCreateTableVersion_Success() {
    // Setup: no idempotency match, no version conflict
    when(mapper.selectByIdempotencyKey(anyString())).thenReturn(null);
    when(mapper.selectVersionByTableIdAndVersion(anyString(), anyLong())).thenReturn(null);

    // Execute
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .manifestSize(1024L)
            .eTag("etag123")
            .namingScheme("{version}.manifest")
            .createdBy("test-user")
            .build();

    CreateTableVersionResponse response = service.createTableVersion("test.table", request);

    // Verify
    assertNotNull(response);
    assertEquals("test.table", response.getTableId());
    assertEquals(1L, response.getVersion());
    assertEquals("s3://bucket/path/1.manifest", response.getManifestPath());
    assertFalse(response.isIdempotent());

    verify(mapper).insertTableVersion(any(LanceTableVersionPO.class));
    verify(sqlSession).commit();
  }

  @Test
  void testCreateTableVersion_IdempotencyKeyMatch() {
    // Setup: existing record with same idempotency key
    LanceTableVersionPO existing =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("test.table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/path/1.manifest")
            .withManifestSize(1024L)
            .withETag("etag123")
            .withIdempotencyKey("idem-key-001")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withCommitTime(System.currentTimeMillis())
            .withCreatedBy("test-user")
            .withDeletedAt(0L)
            .build();

    when(mapper.selectByIdempotencyKey("idem-key-001")).thenReturn(existing);

    // Execute with same idempotency key
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .manifestSize(1024L)
            .eTag("etag123")
            .namingScheme("{version}.manifest")
            .idempotencyKey("idem-key-001")
            .createdBy("test-user")
            .build();

    CreateTableVersionResponse response = service.createTableVersion("test.table", request);

    // Verify idempotent response
    assertNotNull(response);
    assertTrue(response.isIdempotent());
    assertEquals("idem-key-001", response.getIdempotencyKey());

    // No new insert should happen
    verify(mapper, never()).insertTableVersion(any());
    verify(sqlSession, never()).commit();
  }

  @Test
  void testCreateTableVersion_VersionConflict() {
    // Setup: no idempotency match, but version already exists
    when(mapper.selectByIdempotencyKey(anyString())).thenReturn(null);

    LanceTableVersionPO existingVersion =
        LanceTableVersionPO.builder()
            .withTableId("test.table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/path/1.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withDeletedAt(0L)
            .build();

    when(mapper.selectVersionByTableIdAndVersion("test.table", 1L)).thenReturn(existingVersion);

    LanceTableVersionPO latestVersion =
        LanceTableVersionPO.builder()
            .withTableId("test.table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/path/1.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withDeletedAt(0L)
            .build();

    when(mapper.selectLatestVersionByTableId("test.table")).thenReturn(latestVersion);

    // Execute - should throw conflict exception
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .manifestSize(1024L)
            .eTag("etag123")
            .namingScheme("{version}.manifest")
            .createdBy("test-user")
            .build();

    assertThrows(
        TableVersionAlreadyExistsException.class,
        () -> service.createTableVersion("test.table", request));

    // Verify session was closed (may be called multiple times in error handling)
    verify(sqlSession, times(2)).close();
  }

  @Test
  void testGetLatestVersion_Success() {
    LanceTableVersionPO latest =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("test.table")
            .withVersion(5L)
            .withManifestPath("s3://bucket/path/5.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withCommitTime(System.currentTimeMillis())
            .withDeletedAt(0L)
            .build();

    when(mapper.selectLatestVersionByTableId("test.table")).thenReturn(latest);

    CreateTableVersionResponse response = service.getLatestVersion("test.table");

    assertNotNull(response);
    assertEquals(5L, response.getVersion());
  }

  @Test
  void testGetLatestVersion_NoVersions() {
    when(mapper.selectLatestVersionByTableId("test.table")).thenReturn(null);

    CreateTableVersionResponse response = service.getLatestVersion("test.table");

    assertNull(response);
  }

  @Test
  void testGetVersion_Success() {
    LanceTableVersionPO version =
        LanceTableVersionPO.builder()
            .withId(100L)
            .withTableId("test.table")
            .withVersion(3L)
            .withManifestPath("s3://bucket/path/3.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withDeletedAt(0L)
            .build();

    when(mapper.selectVersionByTableIdAndVersion("test.table", 3L)).thenReturn(version);

    CreateTableVersionResponse response = service.getVersion("test.table", 3L);

    assertNotNull(response);
    assertEquals(3L, response.getVersion());
  }

  @Test
  void testGetVersion_NotFound() {
    when(mapper.selectVersionByTableIdAndVersion("test.table", 999L)).thenReturn(null);

    CreateTableVersionResponse response = service.getVersion("test.table", 999L);

    assertNull(response);
  }

  @Test
  void testVersionExists_True() {
    when(mapper.existsVersionByTableIdAndVersion("test.table", 1L)).thenReturn(true);

    boolean exists = service.versionExists("test.table", 1L);

    assertTrue(exists);
  }

  @Test
  void testVersionExists_False() {
    when(mapper.existsVersionByTableIdAndVersion("test.table", 999L)).thenReturn(false);

    boolean exists = service.versionExists("test.table", 999L);

    assertFalse(exists);
  }

  @Test
  void testListVersions_Success() {
    LanceTableVersionPO v1 =
        LanceTableVersionPO.builder()
            .withTableId("test.table")
            .withVersion(1L)
            .withManifestPath("s3://bucket/1.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withDeletedAt(0L)
            .build();

    LanceTableVersionPO v2 =
        LanceTableVersionPO.builder()
            .withTableId("test.table")
            .withVersion(2L)
            .withManifestPath("s3://bucket/2.manifest")
            .withStatus(LanceTableVersionPO.Status.CREATED.getValue())
            .withDeletedAt(0L)
            .build();

    when(mapper.listVersionsByTableId("test.table", 10, 0L)).thenReturn(Arrays.asList(v2, v1));

    List<CreateTableVersionResponse> responses = service.listVersions("test.table", null, 10);

    assertNotNull(responses);
    assertEquals(2, responses.size());
    assertEquals(2L, responses.get(0).getVersion()); // Latest first
    assertEquals(1L, responses.get(1).getVersion());
  }

  @Test
  void testCreateTableVersion_ValidationFailure() {
    // Request with null manifestPath should fail validation
    // Note: version validation happens in builder.build()
    assertThrows(
        IllegalArgumentException.class,
        () -> CreateTableVersionRequest.builder().version(1L).build());
  }

  @Test
  void testCreateTableVersion_InvalidTableId() {
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/path/1.manifest")
            .build();

    assertThrows(IllegalArgumentException.class, () -> service.createTableVersion("", request));
    assertThrows(IllegalArgumentException.class, () -> service.createTableVersion(null, request));
  }

  @Test
  void testBatchCreateTableVersions_Success() {
    // Setup: no conflicts
    when(mapper.selectByIdempotencyKey(anyString())).thenReturn(null);
    when(mapper.selectVersionByTableIdAndVersion(anyString(), anyLong())).thenReturn(null);

    CreateTableVersionRequest request1 =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/t1/1.manifest")
            .createdBy("test-user")
            .build();

    CreateTableVersionRequest request2 =
        CreateTableVersionRequest.builder()
            .version(1L)
            .manifestPath("s3://bucket/t2/1.manifest")
            .createdBy("test-user")
            .build();

    List<LanceTableVersionService.BatchOperation> operations =
        Arrays.asList(
            new LanceTableVersionService.BatchOperation("table1", request1),
            new LanceTableVersionService.BatchOperation("table2", request2));

    List<CreateTableVersionResponse> responses = service.batchCreateTableVersions(operations, null);

    assertNotNull(responses);
    assertEquals(2, responses.size());

    verify(mapper, times(2)).insertTableVersion(any());
    verify(sqlSession).commit();
  }

  @Test
  void testBatchCreateTableVersions_EmptyOperationsThrows() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.batchCreateTableVersions(Collections.emptyList(), "batch-key"));
  }

  @Test
  void testDeleteVersion_Success() {
    // Execute delete
    service.deleteVersion("test.table", 1L);

    // Verify soft delete was called
    verify(mapper).softDeleteVersionByTableIdAndVersion(anyString(), anyLong(), anyLong());
    verify(sqlSession).commit();
  }
}
