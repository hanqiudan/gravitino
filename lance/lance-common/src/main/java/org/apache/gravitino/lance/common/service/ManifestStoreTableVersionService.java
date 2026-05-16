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
package org.apache.gravitino.lance.common.service;

import com.google.common.base.Preconditions;
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;

/**
 * Service interface for ManifestStore TableVersion operations. This service handles the business
 * logic for table_id -> version -> manifest_path binding.
 */
public interface ManifestStoreTableVersionService {

  /**
   * Create a new table version record.
   *
   * @param tableId the table identifier (namespace/table_name format)
   * @param version the version number (Lance version)
   * @param manifestPath the path to the manifest file
   * @param manifestSize the size of the manifest file in bytes
   * @param eTag the ETag for the manifest file
   * @param namingScheme the naming scheme for the manifest
   * @param metadata additional metadata as JSON string
   * @param requestId the request ID for idempotency
   * @param createdBy the user or service creating this version
   * @return the created table version record
   * @throws ManifestStoreVersionConflictException if a version with the same table_id and version
   *     already exists
   */
  ManifestStoreTableVersionPO createTableVersion(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      String namingScheme,
      String metadata,
      String requestId,
      String createdBy);

  /**
   * Get the latest version for a table.
   *
   * @param tableId the table identifier
   * @return the latest version record, or null if no versions exist
   */
  ManifestStoreTableVersionPO getLatestVersion(String tableId);

  /**
   * Get a specific version for a table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return the version record, or null if not found
   */
  ManifestStoreTableVersionPO getVersion(String tableId, Long version);

  /**
   * List versions for a table with pagination.
   *
   * @param tableId the table identifier
   * @param pageToken the page token for pagination (version number as token)
   * @param pageSize the number of records per page
   * @return list of version records
   */
  List<ManifestStoreTableVersionPO> listVersions(String tableId, Long pageToken, int pageSize);

  /**
   * Check if a version exists for a table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return true if exists, false otherwise
   */
  boolean versionExists(String tableId, Long version);

  /**
   * Batch create table version records (atomic operation).
   *
   * @param entries list of table version entries to create
   * @param requestId the request ID for idempotency
   * @return list of created table version records
   * @throws ManifestStoreVersionConflictException if any version conflicts
   */
  List<ManifestStoreTableVersionPO> batchCreateTableVersions(
      List<TableVersionEntry> entries, String requestId);

  /**
   * Delete a version (soft delete).
   *
   * @param tableId the table identifier
   * @param version the version number
   */
  void deleteVersion(String tableId, Long version);

  // ========== Version Reservation Flow (方案五核心接口) ==========

  /**
   * Reserve a version (PENDING status).
   *
   * <p>This is the first step in the version reservation flow: Writer reserves a version number
   * before Lance SDK write. Only one writer can successfully reserve a given version number.
   *
   * @param tableId the table identifier
   * @param version the version number to reserve
   * @param requestId the request ID for idempotency
   * @param createdBy the user or service reserving this version
   * @return the reserved version record (PENDING status)
   * @throws ManifestStoreVersionConflictException if the version is already reserved or active
   */
  ManifestStoreTableVersionPO reserveVersion(
      String tableId, Long version, String requestId, String createdBy);

  /**
   * Confirm a version (PENDING → ACTIVE status).
   *
   * <p>This is the final step in the version reservation flow: Writer confirms the version is ready
   * after Lance SDK write. The Lance internal version is mapped to the ManifestStore version.
   *
   * @param tableId the table identifier
   * @param version the version number (ManifestStore external version)
   * @param manifestPath the path to the manifest file
   * @param manifestSize the size of the manifest file in bytes
   * @param eTag the ETag for the manifest file
   * @param lanceInternalVersion the Lance SDK internal version number (mapping field)
   * @param namingScheme the naming scheme for the manifest
   * @param metadata additional metadata as JSON string
   * @return the confirmed version record (ACTIVE status)
   * @throws IllegalArgumentException if the version is not in PENDING status
   */
  ManifestStoreTableVersionPO confirmVersion(
      String tableId,
      Long version,
      String manifestPath,
      Long manifestSize,
      String eTag,
      Long lanceInternalVersion,
      String namingScheme,
      String metadata);

  /**
   * Get the latest ACTIVE version for a table.
   *
   * <p>This returns only ACTIVE versions, not PENDING versions. Used for readers to find the
   * current readable version.
   *
   * @param tableId the table identifier
   * @return the latest ACTIVE version record, or null if no active versions exist
   */
  ManifestStoreTableVersionPO getLatestActiveVersion(String tableId);

  /**
   * Get the next version number to reserve.
   *
   * <p>This calculates the next version number based on the latest version (either PENDING or
   * ACTIVE).
   *
   * @param tableId the table identifier
   * @return the next version number (latest + 1, or 1 if no versions exist)
   */
  Long getNextVersionToReserve(String tableId);

  /** Entry for batch creation. */
  class TableVersionEntry {
    private final String tableId;
    private final Long version;
    private final String manifestPath;
    private final Long manifestSize;
    private final String eTag;
    private final String namingScheme;
    private final String metadata;
    private final String createdBy;

    public TableVersionEntry(
        String tableId,
        Long version,
        String manifestPath,
        Long manifestSize,
        String eTag,
        String namingScheme,
        String metadata) {
      this(tableId, version, manifestPath, manifestSize, eTag, namingScheme, metadata, null);
    }

    public TableVersionEntry(
        String tableId,
        Long version,
        String manifestPath,
        Long manifestSize,
        String eTag,
        String namingScheme,
        String metadata,
        String createdBy) {
      Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
      Preconditions.checkArgument(version != null, "Version is required");
      Preconditions.checkArgument(
          StringUtils.isNotBlank(manifestPath), "Manifest path is required");
      this.tableId = tableId;
      this.version = version;
      this.manifestPath = manifestPath;
      this.manifestSize = manifestSize;
      this.eTag = eTag;
      this.namingScheme = namingScheme;
      this.metadata = metadata;
      this.createdBy = createdBy;
    }

    public String getTableId() {
      return tableId;
    }

    public Long getVersion() {
      return version;
    }

    public String getManifestPath() {
      return manifestPath;
    }

    public Long getManifestSize() {
      return manifestSize;
    }

    public String getETag() {
      return eTag;
    }

    public String getNamingScheme() {
      return namingScheme;
    }

    public String getMetadata() {
      return metadata;
    }

    public String getCreatedBy() {
      return createdBy;
    }
  }
}
