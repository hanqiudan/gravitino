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
import org.apache.gravitino.lance.common.po.LanceTableVersionPO;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.UpdateProvider;

/**
 * MyBatis Mapper interface for Lance Table Version operations.
 *
 * <p>This mapper handles the persistence of version registry. Key design: - No version mapping
 * (version == Lance SDK version) - No PENDING status (direct CREATED) - CAS via unique constraint
 * (table_id, version)
 */
public interface LanceTableVersionMapper {

  String TABLE_NAME = "lance_table_version";

  /**
   * Insert a new table version record with CAS semantics.
   *
   * <p>Uses INSERT with ON DUPLICATE KEY UPDATE for idempotency. If the (table_id, version)
   * combination already exists, throws duplicate key exception (CAS conflict).
   *
   * @param po the persistent object to insert
   */
  @InsertProvider(type = LanceTableVersionSQLProviderFactory.class, method = "insertTableVersion")
  void insertTableVersion(@Param("po") LanceTableVersionPO po);

  /**
   * Insert with idempotency check based on idempotencyKey.
   *
   * <p>If same idempotencyKey exists, update existing record. Otherwise, insert new record.
   *
   * @param po the persistent object to insert
   */
  @InsertProvider(
      type = LanceTableVersionSQLProviderFactory.class,
      method = "insertTableVersionOnIdempotencyKey")
  void insertTableVersionOnIdempotencyKey(@Param("po") LanceTableVersionPO po);

  /**
   * Get the latest version for a given table.
   *
   * @param tableId the table identifier
   * @return the latest version record (CREATED status only), or null if not found
   */
  @SelectProvider(
      type = LanceTableVersionSQLProviderFactory.class,
      method = "selectLatestVersionByTableId")
  LanceTableVersionPO selectLatestVersionByTableId(@Param("tableId") String tableId);

  /**
   * Get a specific version for a given table.
   *
   * @param tableId the table identifier
   * @param version the version number (Lance SDK generated)
   * @return the version record, or null if not found
   */
  @SelectProvider(
      type = LanceTableVersionSQLProviderFactory.class,
      method = "selectVersionByTableIdAndVersion")
  LanceTableVersionPO selectVersionByTableIdAndVersion(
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
      type = LanceTableVersionSQLProviderFactory.class,
      method = "listVersionsByTableId")
  List<LanceTableVersionPO> listVersionsByTableId(
      @Param("tableId") String tableId, @Param("limit") int limit, @Param("offset") long offset);

  /**
   * Check if a version exists for a given table.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return true if exists (CREATED status), false otherwise
   */
  @SelectProvider(
      type = LanceTableVersionSQLProviderFactory.class,
      method = "existsVersionByTableIdAndVersion")
  boolean existsVersionByTableIdAndVersion(
      @Param("tableId") String tableId, @Param("version") Long version);

  /**
   * Get a version record by idempotencyKey (for idempotency check).
   *
   * @param idempotencyKey the idempotency key
   * @return the version record, or null if not found
   */
  @SelectProvider(
      type = LanceTableVersionSQLProviderFactory.class,
      method = "selectByIdempotencyKey")
  LanceTableVersionPO selectByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

  /**
   * Soft delete a version record.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param deletedAt the deletion timestamp
   */
  @UpdateProvider(
      type = LanceTableVersionSQLProviderFactory.class,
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
      type = LanceTableVersionSQLProviderFactory.class,
      method = "batchInsertTableVersions")
  void batchInsertTableVersions(@Param("poList") List<LanceTableVersionPO> poList);
}
