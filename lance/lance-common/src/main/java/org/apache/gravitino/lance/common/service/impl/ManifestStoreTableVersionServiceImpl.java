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

import com.google.common.base.Preconditions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.mapper.ManifestStoreTableVersionMapper;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;

/**
 * Implementation of ManifestStoreTableVersionService. This service handles the business logic for
 * table version registration and lookup.
 */
public class ManifestStoreTableVersionServiceImpl implements ManifestStoreTableVersionService {

  private final ManifestStoreTableVersionMapper mapper;
  private final SqlSessionFactory sqlSessionFactory;

  /** Constructor for unit tests with mocked mapper. */
  public ManifestStoreTableVersionServiceImpl(ManifestStoreTableVersionMapper mapper) {
    Preconditions.checkArgument(mapper != null, "Mapper is required");
    this.mapper = mapper;
    this.sqlSessionFactory = null;
  }

  /** Constructor for integration tests with SqlSessionFactory. */
  public ManifestStoreTableVersionServiceImpl(SqlSessionFactory sqlSessionFactory) {
    Preconditions.checkArgument(sqlSessionFactory != null, "SqlSessionFactory is required");
    this.sqlSessionFactory = sqlSessionFactory;
    this.mapper = null;
  }

  private ManifestStoreTableVersionMapper getMapper(SqlSession session) {
    if (mapper != null) {
      return mapper;
    }
    return session.getMapper(ManifestStoreTableVersionMapper.class);
  }

  private boolean useDirectMapper() {
    return mapper != null;
  }

  @Override
  public ManifestStoreTableVersionPO createTableVersion(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      String namingScheme,
      String metadata,
      String requestId,
      String createdBy) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    Preconditions.checkArgument(StringUtils.isNotBlank(manifestPath), "Manifest path is required");

    if (useDirectMapper()) {
      return createTableVersionWithMapper(
          tableId,
          version,
          manifestPath,
          manifestSize,
          eTag,
          namingScheme,
          metadata,
          requestId,
          createdBy);
    }

    SqlSession session = sqlSessionFactory.openSession(false);
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      ManifestStoreTableVersionPO result =
          createTableVersionInternal(
              mapper,
              tableId,
              version,
              manifestPath,
              manifestSize,
              eTag,
              namingScheme,
              metadata,
              requestId,
              createdBy);
      session.commit();
      return result;
    } catch (ManifestStoreVersionConflictException e) {
      session.rollback();
      throw e;
    } catch (Exception e) {
      session.rollback();
      throw new RuntimeException("Failed to create table version", e);
    } finally {
      session.close();
    }
  }

  private ManifestStoreTableVersionPO createTableVersionWithMapper(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      String namingScheme,
      String metadata,
      String requestId,
      String createdBy) {
    // Check for idempotency: if same request_id exists, return existing record
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        return existing;
      }
    }

    // Check for version conflict
    ManifestStoreTableVersionPO latest = mapper.selectLatestVersionByTableId(tableId);
    if (latest != null && latest.getVersion() >= version) {
      throw new ManifestStoreVersionConflictException(
          "Version conflict", tableId, version, latest.getVersion());
    }

    // Generate request_id if not provided
    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Build and insert the new version record
    ManifestStoreTableVersionPO po =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath(manifestPath)
            .withManifestSize(manifestSize)
            .withETag(eTag)
            .withNamingScheme(namingScheme)
            .withMetadata(metadata)
            .withStatus("committed")
            .withCreatedAt(System.currentTimeMillis())
            .withCreatedBy(createdBy)
            .withRequestId(effectiveRequestId)
            .withDeletedAt(0L)
            .build();

    mapper.insertTableVersionOnDuplicateKeyUpdate(po);
    return po;
  }

  private ManifestStoreTableVersionPO createTableVersionInternal(
      ManifestStoreTableVersionMapper mapper,
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      String namingScheme,
      String metadata,
      String requestId,
      String createdBy) {
    // Check for idempotency: if same request_id exists, return existing record
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        return existing;
      }
    }

    // Check for version conflict
    ManifestStoreTableVersionPO latest = mapper.selectLatestVersionByTableId(tableId);
    if (latest != null && latest.getVersion() >= version) {
      throw new ManifestStoreVersionConflictException(
          "Version conflict", tableId, version, latest.getVersion());
    }

    // Generate request_id if not provided
    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Build and insert the new version record
    ManifestStoreTableVersionPO po =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath(manifestPath)
            .withManifestSize(manifestSize)
            .withETag(eTag)
            .withNamingScheme(namingScheme)
            .withMetadata(metadata)
            .withStatus("committed")
            .withCreatedAt(System.currentTimeMillis())
            .withCreatedBy(createdBy)
            .withRequestId(effectiveRequestId)
            .withDeletedAt(0L)
            .build();

    mapper.insertTableVersionOnDuplicateKeyUpdate(po);
    return po;
  }

  @Override
  public ManifestStoreTableVersionPO getLatestVersion(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");

    if (useDirectMapper()) {
      return mapper.selectLatestVersionByTableId(tableId);
    }

    SqlSession session = sqlSessionFactory.openSession();
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      return mapper.selectLatestVersionByTableId(tableId);
    } finally {
      session.close();
    }
  }

  @Override
  public ManifestStoreTableVersionPO getVersion(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    if (useDirectMapper()) {
      return mapper.selectVersionByTableIdAndVersion(tableId, version);
    }

    SqlSession session = sqlSessionFactory.openSession();
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      return mapper.selectVersionByTableIdAndVersion(tableId, version);
    } finally {
      session.close();
    }
  }

  @Override
  public List<ManifestStoreTableVersionPO> listVersions(
      String tableId, Long pageToken, int pageSize) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(pageSize > 0, "Page size must be positive");

    if (useDirectMapper()) {
      return mapper.listVersionsByTableId(tableId, pageSize, 0L);
    }

    SqlSession session = sqlSessionFactory.openSession();
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      return mapper.listVersionsByTableId(tableId, pageSize, 0L);
    } finally {
      session.close();
    }
  }

  @Override
  public boolean versionExists(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    if (useDirectMapper()) {
      return mapper.existsVersionByTableIdAndVersion(tableId, version);
    }

    SqlSession session = sqlSessionFactory.openSession();
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      return mapper.existsVersionByTableIdAndVersion(tableId, version);
    } finally {
      session.close();
    }
  }

  @Override
  public List<ManifestStoreTableVersionPO> batchCreateTableVersions(
      List<TableVersionEntry> entries, String requestId) {
    Preconditions.checkArgument(
        entries != null && !entries.isEmpty(), "Entries list cannot be empty");

    if (useDirectMapper()) {
      return batchCreateTableVersionsWithMapper(entries, requestId);
    }

    SqlSession session = sqlSessionFactory.openSession(false);
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      List<ManifestStoreTableVersionPO> result =
          batchCreateTableVersionsInternal(mapper, entries, requestId);
      session.commit();
      return result;
    } catch (ManifestStoreVersionConflictException e) {
      session.rollback();
      throw e;
    } catch (Exception e) {
      session.rollback();
      throw new RuntimeException("Failed to batch create table versions", e);
    } finally {
      session.close();
    }
  }

  private List<ManifestStoreTableVersionPO> batchCreateTableVersionsWithMapper(
      List<TableVersionEntry> entries, String requestId) {
    // Check for idempotency
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        List<ManifestStoreTableVersionPO> result = new ArrayList<>();
        result.add(existing);
        return result;
      }
    }

    // Validate all entries and check for conflicts
    for (TableVersionEntry entry : entries) {
      ManifestStoreTableVersionPO latest = mapper.selectLatestVersionByTableId(entry.getTableId());
      if (latest != null && latest.getVersion() >= entry.getVersion()) {
        throw new ManifestStoreVersionConflictException(
            "Version conflict in batch",
            entry.getTableId(),
            entry.getVersion(),
            latest.getVersion());
      }
    }

    // Build PO list
    List<ManifestStoreTableVersionPO> poList = new ArrayList<>();
    String batchRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();
    long createdAt = System.currentTimeMillis();

    for (TableVersionEntry entry : entries) {
      ManifestStoreTableVersionPO po =
          ManifestStoreTableVersionPO.builder()
              .withTableId(entry.getTableId())
              .withVersion(entry.getVersion())
              .withManifestPath(entry.getManifestPath())
              .withManifestSize(entry.getManifestSize())
              .withETag(entry.getETag())
              .withNamingScheme(entry.getNamingScheme())
              .withMetadata(entry.getMetadata())
              .withStatus("committed")
              .withCreatedAt(createdAt)
              .withCreatedBy(entry.getCreatedBy())
              .withRequestId(batchRequestId)
              .withDeletedAt(0L)
              .build();
      poList.add(po);
    }

    // Batch insert
    mapper.batchInsertTableVersions(poList);
    return poList;
  }

  private List<ManifestStoreTableVersionPO> batchCreateTableVersionsInternal(
      ManifestStoreTableVersionMapper mapper, List<TableVersionEntry> entries, String requestId) {
    // Check for idempotency
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        List<ManifestStoreTableVersionPO> result = new ArrayList<>();
        result.add(existing);
        return result;
      }
    }

    // Validate all entries and check for conflicts
    for (TableVersionEntry entry : entries) {
      ManifestStoreTableVersionPO latest = mapper.selectLatestVersionByTableId(entry.getTableId());
      if (latest != null && latest.getVersion() >= entry.getVersion()) {
        throw new ManifestStoreVersionConflictException(
            "Version conflict in batch",
            entry.getTableId(),
            entry.getVersion(),
            latest.getVersion());
      }
    }

    // Build PO list
    List<ManifestStoreTableVersionPO> poList = new ArrayList<>();
    String batchRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();
    long createdAt = System.currentTimeMillis();

    for (TableVersionEntry entry : entries) {
      ManifestStoreTableVersionPO po =
          ManifestStoreTableVersionPO.builder()
              .withTableId(entry.getTableId())
              .withVersion(entry.getVersion())
              .withManifestPath(entry.getManifestPath())
              .withManifestSize(entry.getManifestSize())
              .withETag(entry.getETag())
              .withNamingScheme(entry.getNamingScheme())
              .withMetadata(entry.getMetadata())
              .withStatus("committed")
              .withCreatedAt(createdAt)
              .withCreatedBy(entry.getCreatedBy())
              .withRequestId(batchRequestId)
              .withDeletedAt(0L)
              .build();
      poList.add(po);
    }

    // Batch insert
    mapper.batchInsertTableVersions(poList);
    return poList;
  }

  @Override
  public void deleteVersion(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    if (useDirectMapper()) {
      mapper.softDeleteVersionByTableIdAndVersion(tableId, version, System.currentTimeMillis());
      return;
    }

    SqlSession session = sqlSessionFactory.openSession(false);
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      mapper.softDeleteVersionByTableIdAndVersion(tableId, version, System.currentTimeMillis());
      session.commit();
    } finally {
      session.close();
    }
  }

  // ========== Version Reservation Flow Implementation ==========

  @Override
  public ManifestStoreTableVersionPO reserveVersion(
      String tableId, Long version, String requestId, String createdBy) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    if (useDirectMapper()) {
      return reserveVersionWithMapper(tableId, version, requestId, createdBy);
    }

    SqlSession session = sqlSessionFactory.openSession(false);
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      ManifestStoreTableVersionPO result =
          reserveVersionInternal(mapper, tableId, version, requestId, createdBy);
      session.commit();
      return result;
    } catch (ManifestStoreVersionConflictException e) {
      session.rollback();
      throw e;
    } catch (Exception e) {
      session.rollback();
      throw new RuntimeException("Failed to reserve version", e);
    } finally {
      session.close();
    }
  }

  private ManifestStoreTableVersionPO reserveVersionWithMapper(
      String tableId, Long version, String requestId, String createdBy) {
    // Check for idempotency: if same request_id exists, return existing record
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        return existing;
      }
    }

    // Check for version conflict (version already exists)
    ManifestStoreTableVersionPO existingVersion =
        mapper.selectVersionByTableIdAndVersion(tableId, version);
    if (existingVersion != null) {
      throw new ManifestStoreVersionConflictException(
          "Version already reserved or active", tableId, version, existingVersion.getVersion());
    }

    // Generate request_id if not provided
    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Build and insert the PENDING version record
    ManifestStoreTableVersionPO po =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath("") // Empty for PENDING status
            .withManifestSize(null)
            .withETag(null)
            .withNamingScheme(null)
            .withMetadata(null)
            .withStatus(ManifestStoreTableVersionPO.Status.PENDING.getValue())
            .withCreatedAt(System.currentTimeMillis())
            .withCreatedBy(createdBy)
            .withRequestId(effectiveRequestId)
            .withDeletedAt(0L)
            .build();

    mapper.insertTableVersionOnDuplicateKeyUpdate(po);
    return po;
  }

  private ManifestStoreTableVersionPO reserveVersionInternal(
      ManifestStoreTableVersionMapper mapper,
      String tableId,
      Long version,
      String requestId,
      String createdBy) {
    // Check for idempotency: if same request_id exists, return existing record
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        return existing;
      }
    }

    // Check for version conflict (version already exists)
    ManifestStoreTableVersionPO existingVersion =
        mapper.selectVersionByTableIdAndVersion(tableId, version);
    if (existingVersion != null) {
      throw new ManifestStoreVersionConflictException(
          "Version already reserved or active", tableId, version, existingVersion.getVersion());
    }

    // Generate request_id if not provided
    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Build and insert the PENDING version record
    ManifestStoreTableVersionPO po =
        ManifestStoreTableVersionPO.builder()
            .withTableId(tableId)
            .withVersion(version)
            .withManifestPath("") // Empty for PENDING status
            .withManifestSize(null)
            .withETag(null)
            .withNamingScheme(null)
            .withMetadata(null)
            .withStatus(ManifestStoreTableVersionPO.Status.PENDING.getValue())
            .withCreatedAt(System.currentTimeMillis())
            .withCreatedBy(createdBy)
            .withRequestId(effectiveRequestId)
            .withDeletedAt(0L)
            .build();

    mapper.insertTableVersionOnDuplicateKeyUpdate(po);
    return po;
  }

  @Override
  public ManifestStoreTableVersionPO confirmVersion(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      Long lanceInternalVersion,
      String namingScheme,
      String metadata) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    Preconditions.checkArgument(StringUtils.isNotBlank(manifestPath), "Manifest path is required");
    Preconditions.checkArgument(
        lanceInternalVersion != null && lanceInternalVersion > 0,
        "Lance internal version must be positive");

    if (useDirectMapper()) {
      return confirmVersionWithMapper(
          tableId,
          version,
          manifestPath,
          manifestSize,
          eTag,
          lanceInternalVersion,
          namingScheme,
          metadata);
    }

    SqlSession session = sqlSessionFactory.openSession(false);
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      ManifestStoreTableVersionPO result =
          confirmVersionInternal(
              mapper,
              tableId,
              version,
              manifestPath,
              manifestSize,
              eTag,
              lanceInternalVersion,
              namingScheme,
              metadata);
      session.commit();
      return result;
    } catch (Exception e) {
      session.rollback();
      throw new RuntimeException("Failed to confirm version", e);
    } finally {
      session.close();
    }
  }

  private ManifestStoreTableVersionPO confirmVersionWithMapper(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      Long lanceInternalVersion,
      String namingScheme,
      String metadata) {
    // Get the PENDING version
    ManifestStoreTableVersionPO po = mapper.selectVersionByTableIdAndVersion(tableId, version);
    if (po == null) {
      throw new IllegalArgumentException("Version " + version + " not found for table " + tableId);
    }

    // Check if it's in PENDING status
    if (!ManifestStoreTableVersionPO.Status.PENDING.getValue().equalsIgnoreCase(po.getStatus())) {
      throw new IllegalArgumentException(
          "Version " + version + " is not in PENDING status. Current status: " + po.getStatus());
    }

    // Update to ACTIVE status with manifest path and Lance internal version
    po.setStatus(ManifestStoreTableVersionPO.Status.ACTIVE.getValue());
    po.setManifestPath(manifestPath);
    po.setManifestSize(manifestSize);
    po.setETag(eTag);
    po.setLanceInternalVersion(lanceInternalVersion);
    po.setCreatedAt(System.currentTimeMillis()); // Update timestamp on confirmation

    // Update the record
    mapper.updateVersionStatusAndPath(
        tableId,
        version,
        ManifestStoreTableVersionPO.Status.ACTIVE.getValue(),
        manifestPath,
        manifestSize,
        eTag,
        lanceInternalVersion,
        namingScheme,
        metadata);

    return po;
  }

  private ManifestStoreTableVersionPO confirmVersionInternal(
      ManifestStoreTableVersionMapper mapper,
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      Long lanceInternalVersion,
      String namingScheme,
      String metadata) {
    // Get the PENDING version
    ManifestStoreTableVersionPO po = mapper.selectVersionByTableIdAndVersion(tableId, version);
    if (po == null) {
      throw new IllegalArgumentException("Version " + version + " not found for table " + tableId);
    }

    // Check if it's in PENDING status
    if (!ManifestStoreTableVersionPO.Status.PENDING.getValue().equalsIgnoreCase(po.getStatus())) {
      throw new IllegalArgumentException(
          "Version " + version + " is not in PENDING status. Current status: " + po.getStatus());
    }

    // Update to ACTIVE status with manifest path and Lance internal version
    po.setStatus(ManifestStoreTableVersionPO.Status.ACTIVE.getValue());
    po.setManifestPath(manifestPath);
    po.setManifestSize(manifestSize);
    po.setETag(eTag);
    po.setLanceInternalVersion(lanceInternalVersion);
    po.setCreatedAt(System.currentTimeMillis()); // Update timestamp on confirmation

    // Update the record
    mapper.updateVersionStatusAndPath(
        tableId,
        version,
        ManifestStoreTableVersionPO.Status.ACTIVE.getValue(),
        manifestPath,
        manifestSize,
        eTag,
        lanceInternalVersion,
        namingScheme,
        metadata);

    return po;
  }

  @Override
  public ManifestStoreTableVersionPO getLatestActiveVersion(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");

    if (useDirectMapper()) {
      return mapper.selectLatestActiveVersionByTableId(tableId);
    }

    SqlSession session = sqlSessionFactory.openSession();
    try {
      ManifestStoreTableVersionMapper mapper = getMapper(session);
      return mapper.selectLatestActiveVersionByTableId(tableId);
    } finally {
      session.close();
    }
  }

  @Override
  public Long getNextVersionToReserve(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");

    // Get the latest version (either PENDING or ACTIVE)
    ManifestStoreTableVersionPO latest = getLatestVersion(tableId);
    if (latest == null) {
      return 1L; // First version
    }
    return latest.getVersion() + 1;
  }
}
