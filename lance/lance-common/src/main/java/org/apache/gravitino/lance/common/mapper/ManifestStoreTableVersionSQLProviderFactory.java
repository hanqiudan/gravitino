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

/**
 * SQL Provider Factory for ManifestStore TableVersion operations. This factory generates SQL
 * statements for the MyBatis mapper.
 */
public class ManifestStoreTableVersionSQLProviderFactory {

  private static final String TABLE_NAME = ManifestStoreTableVersionMapper.TABLE_NAME;

  /**
   * Generate SQL for inserting a table version record.
   *
   * @param po the persistent object (unused in signature, accessed via MyBatis)
   * @return the SQL statement
   */
  public static String insertTableVersion(Object po) {
    return "INSERT INTO "
        + TABLE_NAME
        + " ("
        + "table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at"
        + ") VALUES ("
        + "#{po.tableId}, #{po.version}, #{po.manifestPath}, #{po.manifestSize}, #{po.eTag}, "
        + "#{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.createdAt}, "
        + "#{po.createdBy}, #{po.requestId}, #{po.deletedAt}"
        + ")";
  }

  /**
   * Generate SQL for inserting with ON DUPLICATE KEY UPDATE. This enables idempotent inserts based
   * on request_id.
   *
   * @param po the persistent object (unused in signature, accessed via MyBatis)
   * @return the SQL statement
   */
  public static String insertTableVersionOnDuplicateKeyUpdate(Object po) {
    return "INSERT INTO "
        + TABLE_NAME
        + " ("
        + "table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at"
        + ") VALUES ("
        + "#{po.tableId}, #{po.version}, #{po.manifestPath}, #{po.manifestSize}, #{po.eTag}, "
        + "#{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.createdAt}, "
        + "#{po.createdBy}, #{po.requestId}, #{po.deletedAt}"
        + ") ON DUPLICATE KEY UPDATE "
        + "manifest_path = #{po.manifestPath}, "
        + "manifest_size = #{po.manifestSize}, "
        + "e_tag = #{po.eTag}, "
        + "status = #{po.status}";
  }

  /**
   * Generate SQL for selecting the latest version by table ID.
   *
   * @param tableId the table identifier (unused in signature, accessed via MyBatis)
   * @return the SQL statement
   */
  public static String selectLatestVersionByTableId(String tableId) {
    return "SELECT * FROM "
        + TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND deleted_at = 0 "
        + "ORDER BY version DESC LIMIT 1";
  }

  /**
   * Generate SQL for selecting a specific version by table ID and version.
   *
   * @param tableId the table identifier (unused in signature)
   * @param version the version number (unused in signature)
   * @return the SQL statement
   */
  public static String selectVersionByTableIdAndVersion(String tableId, Long version) {
    return "SELECT * FROM "
        + TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for listing versions with pagination.
   *
   * @param tableId the table identifier (unused in signature)
   * @param limit the limit (unused in signature)
   * @param offset the offset (unused in signature)
   * @return the SQL statement
   */
  public static String listVersionsByTableId(String tableId, int limit, long offset) {
    return "SELECT * FROM "
        + TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND deleted_at = 0 "
        + "ORDER BY version DESC "
        + "LIMIT #{limit} OFFSET #{offset}";
  }

  /**
   * Generate SQL for checking if a version exists.
   *
   * @param tableId the table identifier (unused in signature)
   * @param version the version number (unused in signature)
   * @return the SQL statement
   */
  public static String existsVersionByTableIdAndVersion(String tableId, Long version) {
    return "SELECT COUNT(*) > 0 FROM "
        + TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for selecting by request ID.
   *
   * @param requestId the request identifier (unused in signature)
   * @return the SQL statement
   */
  public static String selectByRequestId(String requestId) {
    return "SELECT * FROM "
        + TABLE_NAME
        + " "
        + "WHERE request_id = #{requestId} AND deleted_at = 0";
  }

  /**
   * Generate SQL for soft deleting a version.
   *
   * @param tableId the table identifier (unused in signature)
   * @param version the version number (unused in signature)
   * @param deletedAt the deletion timestamp (unused in signature)
   * @return the SQL statement
   */
  public static String softDeleteVersionByTableIdAndVersion(
      String tableId, Long version, Long deletedAt) {
    return "UPDATE "
        + TABLE_NAME
        + " "
        + "SET deleted_at = #{deletedAt} "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  /**
   * Generate SQL for batch inserting table versions.
   *
   * @param poList the list of persistent objects (unused in signature)
   * @return the SQL statement
   */
  public static String batchInsertTableVersions(List<ManifestStoreTableVersionPO> poList) {
    StringBuilder sql = new StringBuilder();
    sql.append("INSERT INTO ")
        .append(TABLE_NAME)
        .append(" (")
        .append("table_id, version, manifest_path, manifest_size, e_tag, ")
        .append("naming_scheme, metadata, status, created_at, created_by, request_id, deleted_at")
        .append(") VALUES ");

    // MyBatis will handle the foreach iteration, so we use placeholder syntax
    sql.append("<foreach collection='poList' item='po' separator=','>")
        .append("(#{po.tableId}, #{po.version}, #{po.manifestPath}, #{po.manifestSize}, ")
        .append("#{po.eTag}, #{po.namingScheme}, #{po.metadata}, #{po.status}, ")
        .append("#{po.createdAt}, #{po.createdBy}, #{po.requestId}, #{po.deletedAt})")
        .append("</foreach>");

    return sql.toString();
  }

  /**
   * Generate SQL for deleting legacy table versions.
   *
   * @param legacyTimeline the timestamp threshold (unused in signature)
   * @param limit the limit (unused in signature)
   * @return the SQL statement
   */
  public static String deleteTableVersionsByLegacyTimeline(Long legacyTimeline, int limit) {
    return "DELETE FROM "
        + TABLE_NAME
        + " "
        + "WHERE deleted_at > 0 AND deleted_at < #{legacyTimeline} "
        + "LIMIT #{limit}";
  }
}
