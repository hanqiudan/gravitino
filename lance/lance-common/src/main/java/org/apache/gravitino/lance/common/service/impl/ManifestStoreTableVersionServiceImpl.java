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

/**
 * Implementation of ManifestStoreTableVersionService. This service handles the business logic for
 * table version registration and lookup.
 */
public class ManifestStoreTableVersionServiceImpl implements ManifestStoreTableVersionService {

  private final ManifestStoreTableVersionMapper mapper;

  public ManifestStoreTableVersionServiceImpl(ManifestStoreTableVersionMapper mapper) {
    this.mapper = mapper;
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
    if (StringUtils.isBlank(requestId)) {
      requestId = UUID.randomUUID().toString();
    }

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
            .withRequestId(requestId)
            .withDeletedAt(0L)
            .build();

    mapper.insertTableVersionOnDuplicateKeyUpdate(po);
    return po;
  }

  @Override
  public ManifestStoreTableVersionPO getLatestVersion(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    return mapper.selectLatestVersionByTableId(tableId);
  }

  @Override
  public ManifestStoreTableVersionPO getVersion(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    return mapper.selectVersionByTableIdAndVersion(tableId, version);
  }

  @Override
  public List<ManifestStoreTableVersionPO> listVersions(
      String tableId, Long pageToken, int pageSize) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(pageSize > 0, "Page size must be positive");

    // Calculate offset based on page token
    // If pageToken is provided, we use it as an offset indicator
    // For simplicity, we treat pageToken as the starting version to exclude
    long offset = 0;
    if (pageToken != null && pageToken > 0) {
      // Find how many versions are greater than the token
      ManifestStoreTableVersionPO tokenVersion =
          mapper.selectVersionByTableIdAndVersion(tableId, pageToken);
      if (tokenVersion != null) {
        // This is a simplified pagination; in production, you'd use a proper offset mechanism
        offset = 0; // Reset and query by version range
      }
    }

    return mapper.listVersionsByTableId(tableId, pageSize, offset);
  }

  @Override
  public boolean versionExists(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    return mapper.existsVersionByTableIdAndVersion(tableId, version);
  }

  @Override
  public List<ManifestStoreTableVersionPO> batchCreateTableVersions(
      List<TableVersionEntry> entries, String requestId) {
    Preconditions.checkArgument(
        entries != null && !entries.isEmpty(), "Entries list cannot be empty");

    // Check for idempotency
    if (StringUtils.isNotBlank(requestId)) {
      ManifestStoreTableVersionPO existing = mapper.selectByRequestId(requestId);
      if (existing != null) {
        // If batch with same request_id exists, return all versions for that request
        // In production, you'd query by a batch_id field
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

    mapper.softDeleteVersionByTableIdAndVersion(tableId, version, System.currentTimeMillis());
  }
}
