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

/** SQL Provider Factory for LanceTableVersionMapper. */
public class LanceTableVersionSQLProviderFactory {

  public static String insertTableVersion() {
    return "INSERT INTO "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "(table_id, version, manifest_path, manifest_size, e_tag, naming_scheme, metadata, "
        + "status, commit_time, created_by, idempotency_key, deleted_at) "
        + "VALUES (#{po.tableId}, #{po.version}, #{po.manifestPath}, #{po.manifestSize}, "
        + "#{po.eTag}, #{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.commitTime}, "
        + "#{po.createdBy}, #{po.idempotencyKey}, #{po.deletedAt})";
  }

  public static String insertTableVersionOnIdempotencyKey() {
    return "INSERT INTO "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "(table_id, version, manifest_path, manifest_size, e_tag, naming_scheme, metadata, "
        + "status, commit_time, created_by, idempotency_key, deleted_at) "
        + "VALUES (#{po.tableId}, #{po.version}, #{po.manifestPath}, #{po.manifestSize}, "
        + "#{po.eTag}, #{po.namingScheme}, #{po.metadata}, #{po.status}, #{po.commitTime}, "
        + "#{po.createdBy}, #{po.idempotencyKey}, #{po.deletedAt}) "
        + "ON DUPLICATE KEY UPDATE "
        + "manifest_path = #{po.manifestPath}, "
        + "manifest_size = #{po.manifestSize}, "
        + "e_tag = #{po.eTag}, "
        + "naming_scheme = #{po.namingScheme}, "
        + "metadata = #{po.metadata}, "
        + "commit_time = #{po.commitTime}";
  }

  public static String selectLatestVersionByTableId() {
    return "SELECT id, table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, commit_time, created_by, idempotency_key, deleted_at "
        + "FROM "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND status = 'created' AND deleted_at = 0 "
        + "ORDER BY version DESC LIMIT 1";
  }

  public static String selectVersionByTableIdAndVersion() {
    return "SELECT id, table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, commit_time, created_by, idempotency_key, deleted_at "
        + "FROM "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND version = #{version} AND deleted_at = 0";
  }

  public static String listVersionsByTableId() {
    return "SELECT id, table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, commit_time, created_by, idempotency_key, deleted_at "
        + "FROM "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND status = 'created' AND deleted_at = 0 "
        + "ORDER BY version DESC LIMIT #{limit} OFFSET #{offset}";
  }

  public static String existsVersionByTableIdAndVersion() {
    return "SELECT COUNT(*) > 0 FROM "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "WHERE table_id = #{tableId} AND version = #{version} AND status = 'created' AND deleted_at = 0";
  }

  public static String selectByIdempotencyKey() {
    return "SELECT id, table_id, version, manifest_path, manifest_size, e_tag, "
        + "naming_scheme, metadata, status, commit_time, created_by, idempotency_key, deleted_at "
        + "FROM "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "WHERE idempotency_key = #{idempotencyKey} AND deleted_at = 0 LIMIT 1";
  }

  public static String softDeleteVersionByTableIdAndVersion() {
    return "UPDATE "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "SET status = 'deleted', deleted_at = #{deletedAt} "
        + "WHERE table_id = #{tableId} AND version = #{version}";
  }

  public static String batchInsertTableVersions() {
    // Note: This is a simplified version. For real batch insert, need to build dynamic SQL
    return "INSERT INTO "
        + LanceTableVersionMapper.TABLE_NAME
        + " "
        + "(table_id, version, manifest_path, manifest_size, e_tag, naming_scheme, metadata, "
        + "status, commit_time, created_by, idempotency_key, deleted_at) "
        + "VALUES ";
    // Actual values will be appended dynamically in service implementation
  }
}
