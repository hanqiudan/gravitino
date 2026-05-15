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
import org.apache.gravitino.lance.common.po.ManifestStoreAuditLogPO;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.UpdateProvider;

/**
 * MyBatis Mapper interface for ManifestStore AuditLog operations. This mapper handles the
 * persistence of audit records for all version operations.
 */
public interface ManifestStoreAuditLogMapper {

  String TABLE_NAME = "manifest_store_audit_log";

  /**
   * Insert an audit log record.
   *
   * @param po the persistent object to insert
   */
  @InsertProvider(type = ManifestStoreAuditLogSQLProviderFactory.class, method = "insertAuditLog")
  void insertAuditLog(@Param("po") ManifestStoreAuditLogPO po);

  /**
   * Get audit logs by request ID (for replay safety check).
   *
   * @param requestId the request identifier
   * @return list of audit records for this request
   */
  @SelectProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "selectByRequestId")
  List<ManifestStoreAuditLogPO> selectByRequestId(@Param("requestId") String requestId);

  /**
   * Get audit logs for a table with pagination.
   *
   * @param tableId the table identifier
   * @param limit the maximum number of records to return
   * @param offset the offset for pagination
   * @return list of audit records
   */
  @SelectProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "listAuditLogsByTableId")
  List<ManifestStoreAuditLogPO> listAuditLogsByTableId(
      @Param("tableId") String tableId, @Param("limit") int limit, @Param("offset") long offset);

  /**
   * Get audit logs for a specific table version.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return list of audit records
   */
  @SelectProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "listAuditLogsByTableIdAndVersion")
  List<ManifestStoreAuditLogPO> listAuditLogsByTableIdAndVersion(
      @Param("tableId") String tableId, @Param("version") Long version);

  /**
   * Check if a request has already been processed (for replay safety).
   *
   * @param requestId the request identifier
   * @return true if request already processed, false otherwise
   */
  @SelectProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "existsByRequestId")
  boolean existsByRequestId(@Param("requestId") String requestId);

  /**
   * Get latest audit log for a table.
   *
   * @param tableId the table identifier
   * @return the latest audit record
   */
  @SelectProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "selectLatestAuditLogByTableId")
  ManifestStoreAuditLogPO selectLatestAuditLogByTableId(@Param("tableId") String tableId);

  /**
   * Hard delete audit logs older than a threshold (for cleanup).
   *
   * @param legacyTimeline the timestamp threshold
   * @param limit maximum number of records to delete
   * @return number of deleted records
   */
  @UpdateProvider(
      type = ManifestStoreAuditLogSQLProviderFactory.class,
      method = "deleteAuditLogsByLegacyTimeline")
  Integer deleteAuditLogsByLegacyTimeline(
      @Param("legacyTimeline") Long legacyTimeline, @Param("limit") int limit);
}
