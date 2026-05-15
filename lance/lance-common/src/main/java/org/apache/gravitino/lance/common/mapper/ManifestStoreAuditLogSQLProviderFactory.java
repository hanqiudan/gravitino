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
 * SQL Provider Factory for ManifestStore AuditLog operations. This factory generates SQL statements
 * for the MyBatis mapper.
 */
public class ManifestStoreAuditLogSQLProviderFactory {

  private static final String TABLE_NAME = ManifestStoreAuditLogMapper.TABLE_NAME;

  /**
   * Generate SQL for inserting an audit log record.
   *
   * @return the SQL statement
   */
  public String insertAuditLog() {
    return "INSERT INTO "
        + TABLE_NAME
        + " ("
        + "request_id, table_id, version, operator, job_id, operation_type, "
        + "result, error_code, timestamp, payload_digest, details"
        + ") VALUES ("
        + "#{po.requestId}, #{po.tableId}, #{po.version}, #{po.operator}, #{po.jobId}, "
        + "#{po.operationType}, #{po.result}, #{po.errorCode}, #{po.timestamp}, "
        + "#{po.payloadDigest}, #{po.details}"
        + ")";
  }

  /**
   * Generate SQL for selecting audit logs by request ID.
   *
   * @return the SQL statement
   */
  public String selectByRequestId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE request_id = #{requestId} ORDER BY timestamp DESC";
  }

  /**
   * Generate SQL for listing audit logs by table ID.
   *
   * @return the SQL statement
   */
  public String listAuditLogsByTableId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} "
        + "ORDER BY timestamp DESC "
        + "LIMIT #{limit} OFFSET #{offset}";
  }

  /**
   * Generate SQL for listing audit logs by table ID and version.
   *
   * @return the SQL statement
   */
  public String listAuditLogsByTableIdAndVersion() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} AND version = #{version} "
        + "ORDER BY timestamp DESC";
  }

  /**
   * Generate SQL for checking if a request exists.
   *
   * @return the SQL statement
   */
  public String existsByRequestId() {
    return "SELECT COUNT(*) > 0 FROM " + TABLE_NAME + " WHERE request_id = #{requestId}";
  }

  /**
   * Generate SQL for selecting the latest audit log for a table.
   *
   * @return the SQL statement
   */
  public String selectLatestAuditLogByTableId() {
    return "SELECT * FROM "
        + TABLE_NAME
        + " WHERE table_id = #{tableId} ORDER BY timestamp DESC LIMIT 1";
  }

  /**
   * Generate SQL for deleting legacy audit logs.
   *
   * @return the SQL statement
   */
  public String deleteAuditLogsByLegacyTimeline() {
    return "DELETE FROM " + TABLE_NAME + " WHERE timestamp < #{legacyTimeline} " + "LIMIT #{limit}";
  }
}
