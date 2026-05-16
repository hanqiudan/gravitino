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
package org.apache.gravitino.lance.common.mapper;

import java.util.List;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.UpdateProvider;

/**
 * MyBatis Mapper interface for ManifestStore TableVersion operations. This mapper handles the
 * persistence of table_id -> version -> manifest_path bindings.
 */
public interface ManifestStoreTableVersionMapper {

  String TABLE_NAME = "manifest_store_table_version";

  /**
   * Insert a new table version record.
   *
   * @param po the persistent object to insert
   */
  @InsertProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "insertTableVersion")
  void insertTableVersion(@Param("po") ManifestStoreTableVersionPO po);

  /**
   * Insert a new table version record with ON DUPLICATE KEY UPDATE semantics. This is used for
   * idempotent inserts based on request_id.
   *
   * @param po the persistent object to insert
   */
  @InsertProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "insertTableVersionOnDuplicateKeyUpdate")
  void insertTableVersionOnDuplicateKeyUpdate(@Param("po") ManifestStoreTableVersionPO po);

  /**
   * Get the latest version for a given table.
   *
   * @param tableId the table identifier
   * @return the latest version record, or null if not found
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "selectLatestVersionByTableId")
  ManifestStoreTableVersionPO selectLatestVersionByTableId(@Param("tableId") String tableId);

  /**
   * Get a specific version for a given table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return the version record, or null if not found
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "selectVersionByTableIdAndVersion")
  ManifestStoreTableVersionPO selectVersionByTableIdAndVersion(
      @Param("tableId") String tableId, @Param("version") Long version);

  /**
   * List versions for a given table with pagination.
   *
   * @param tableId the table identifier
   * @param limit the maximum number of records to return
   * @param offset the offset for pagination
   * @return list of version records, ordered by version descending
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "listVersionsByTableId")
  List<ManifestStoreTableVersionPO> listVersionsByTableId(
      @Param("tableId") String tableId, @Param("limit") int limit, @Param("offset") long offset);

  /**
   * Check if a version exists for a given table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return true if exists, false otherwise
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "existsVersionByTableIdAndVersion")
  boolean existsVersionByTableIdAndVersion(
      @Param("tableId") String tableId, @Param("version") Long version);

  /**
   * Get a version record by request ID (for idempotency check).
   *
   * @param requestId the request identifier
   * @return the version record, or null if not found
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "selectByRequestId")
  ManifestStoreTableVersionPO selectByRequestId(@Param("requestId") String requestId);

  /**
   * Soft delete a version record.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param deletedAt the deletion timestamp
   */
  @UpdateProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "softDeleteVersionByTableIdAndVersion")
  void softDeleteVersionByTableIdAndVersion(
      @Param("tableId") String tableId,
      @Param("version") Long version,
      @Param("deletedAt") Long deletedAt);

  /**
   * Batch insert table version records.
   *
   * @param poList list of persistent objects to insert
   */
  @InsertProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "batchInsertTableVersions")
  void batchInsertTableVersions(@Param("poList") List<ManifestStoreTableVersionPO> poList);

  /**
   * Hard delete legacy table versions (for cleanup).
   *
   * @param legacyTimeline the timestamp threshold for deletion
   * @param limit maximum number of records to delete
   * @return number of deleted records
   */
  @UpdateProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "deleteTableVersionsByLegacyTimeline")
  Integer deleteTableVersionsByLegacyTimeline(
      @Param("legacyTimeline") Long legacyTimeline, @Param("limit") int limit);

  // ========== Version Reservation Flow Methods ==========

  /**
   * Get the latest ACTIVE version for a given table. This excludes PENDING versions, only returns
   * confirmed versions.
   *
   * @param tableId the table identifier
   * @return the latest ACTIVE version record, or null if not found
   */
  @SelectProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "selectLatestActiveVersionByTableId")
  ManifestStoreTableVersionPO selectLatestActiveVersionByTableId(@Param("tableId") String tableId);

  /**
   * Update version status and manifest path (for PENDING → ACTIVE transition).
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param status the new status
   * @param manifestPath the manifest file path
   * @param manifestSize the manifest file size
   * @param eTag the ETag for integrity verification
   * @param lanceInternalVersion the Lance SDK internal version (mapping field)
   * @param namingScheme the naming scheme
   * @param metadata additional metadata
   */
  @UpdateProvider(
      type = ManifestStoreTableVersionSQLProviderFactory.class,
      method = "updateVersionStatusAndPath")
  void updateVersionStatusAndPath(
      @Param("tableId") String tableId,
      @Param("version") Long version,
      @Param("status") String status,
      @Param("manifestPath") String manifestPath,
      @Param("manifestSize") Long manifestSize,
      @Param("eTag") String eTag,
      @Param("lanceInternalVersion") Long lanceInternalVersion,
      @Param("namingScheme") String namingScheme,
      @Param("metadata") String metadata);
}
