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

/**
 * SQL Provider Factory for ManifestStore TableVersion operations. This factory generates SQL
 * statements for the MyBatis mapper.
 */
public class ManifestStoreTableVersionSQLProviderFactory {

  private static final String TABLE_NAME = ManifestStoreTableVersionMapper.TABLE_NAME;

  /**
   * Generate SQL for inserting a table version record.
   *
   * @return the SQL statement
   */
  public String insertTableVersion() {
    return "INSERT INTO "
        + TABLE_NAME
        + " ("
        + "table_id, version, lance_internal_version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at"
        + ") VALUES ("
        + "#{po.tableId}, #{po.version}, #{po.lanceInternalVersion}, #{po.manifestPath}, #{po.manifestSize}, #{po.eTag}, "
        + "#{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.createdAt}, "
        + "#{po.createdBy}, #{po.requestId}, #{po.deletedAt}"
        + ")";
  }

  /**
   * Generate SQL for inserting with ON DUPLICATE KEY UPDATE. This enables idempotent inserts based
   * on request_id.
   *
   * @return the SQL statement
   */
  public String insertTableVersionOnDuplicateKeyUpdate() {
    return "INSERT INTO "
        + TABLE_NAME
        + " ("
        + "table_id, version, lance_internal_version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at"
        + ") VALUES ("
        + "#{po.tableId}, #{po.version}, #{po.lanceInternalVersion}, #{po.manifestPath}, #{po.manifestSize}, #{po.eTag}, "
        + "#{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.createdAt}, "
        + "#{po.createdBy}, #{po.requestId}, #{po.deletedAt}"
        + ") ON DUPLICATE KEY UPDATE "
        + "manifest_path = #{po.manifestPath}, "
        + "manifest_size = #{po.manifestSize}, "
        + "e_tag = #{po.eTag}, "
        + "lance_internal_version = #{po.lanceInternalVersion}, "
        + "status = #{po.status}";
  }

  /**
   * Generate SQL for selecting the latest version by table ID.
   *
   * @return the SQL statement
   */
  public String selectLatestVersionByTableId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND deleted_at = 0 "
        + "ORDER BY version DESC LIMIT 1";
  }

  /**
   * Generate SQL for selecting a specific version by table ID and version.
   *
   * @return the SQL statement
   */
  public String selectVersionByTableIdAndVersion() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for listing versions with pagination.
   *
   * @return the SQL statement
   */
  public String listVersionsByTableId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND deleted_at = 0 "
        + "ORDER BY version DESC "
        + "LIMIT #{limit} OFFSET #{offset}";
  }

  /**
   * Generate SQL for checking if a version exists.
   *
   * @return the SQL statement
   */
  public String existsVersionByTableIdAndVersion() {
    return "SELECT COUNT(*) > 0 FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for selecting by request ID.
   *
   * @return the SQL statement
   */
  public String selectByRequestId() {
    return "SELECT * FROM " + TABLE_NAME + " WHERE request_id = #{requestId} AND deleted_at = 0";
  }

  /**
   * Generate SQL for soft deleting a version.
   *
   * @return the SQL statement
   */
  public String softDeleteVersionByTableIdAndVersion() {
    return "UPDATE "
        + TABLE_NAME
        + " SET deleted_at = #{deletedAt} "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for batch inserting table versions.
   *
   * @return the SQL statement
   */
  public String batchInsertTableVersions() {
    StringBuilder sql = new StringBuilder();
    sql.append("INSERT INTO ")
        .append(TABLE_NAME)
        .append(" (")
        .append("table_id, version, lance_internal_version, manifest_path, manifest_size, e_tag, ")
        .append("naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at")
        .append(") VALUES ");

    // MyBatis will handle the foreach iteration, so we use placeholder syntax
    sql.append("<foreach collection='poList' item='po' separator=','>")
        .append(
            "(#{po.tableId}, #{po.version}, #{po.lanceInternalVersion}, #{po.manifestPath}, #{po.manifestSize}, ")
        .append("#{po.eTag}, #{po.namingScheme}, #{po.metadata}, #{po.status}, ")
        .append("#{po.createdAt}, #{po.createdBy}, #{po.requestId}, #{po.deletedAt})")
        .append("</foreach>");

    return sql.toString();
  }

  /**
   * Generate SQL for deleting legacy table versions.
   *
   * @return the SQL statement
   */
  public String deleteTableVersionsByLegacyTimeline() {
    return "DELETE FROM "
        + TABLE_NAME
        + " WHERE deleted_at > 0 AND deleted_at < #{legacyTimeline} "
        + "LIMIT #{limit}";
  }

  // ========== Version Reservation Flow SQL Providers ==========

  /**
   * Generate SQL for selecting the latest ACTIVE version by table ID. This excludes PENDING
   * versions, only returns confirmed ACTIVE versions.
   *
   * @return the SQL statement
   */
  public String selectLatestActiveVersionByTableId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND deleted_at = 0 AND status = 'active'"
        + "ORDER BY version DESC LIMIT 1";
  }

  /**
   * Generate SQL for updating version status and manifest path. This is used for PENDING → ACTIVE
   * transition during confirm operation.
   *
   * @return the SQL statement
   */
  public String updateVersionStatusAndPath() {
    return "UPDATE "
        + TABLE_NAME
        + " SET "
        + "status = #{status}, "
        + "manifest_path = #{manifestPath}, "
        + "manifest_size = #{manifestSize}, "
        + "e_tag = #{eTag}, "
        + "lance_internal_version = #{lanceInternalVersion}, "
        + "naming_scheme = #{namingScheme}, "
        + "metadata = #{metadata}, "
        + "created_at = "
        + System.currentTimeMillis()
        + " "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }
}
