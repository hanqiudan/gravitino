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

import java.util.List;
import org.apache.gravitino.lance.common.po.ManifestStoreAuditLogPO;

/**
 * Service interface for ManifestStore AuditLog operations. This handles the persistence of audit
 * records for version operations.
 */
public interface ManifestStoreAuditLogService {

  /** Operation types for audit logging */
  enum OperationType {
    CREATE_VERSION("CREATE_VERSION"),
    GET_VERSION("GET_VERSION"),
    GET_LATEST_VERSION("GET_LATEST_VERSION"),
    LIST_VERSIONS("LIST_VERSIONS"),
    EXISTS_VERSION("EXISTS_VERSION"),
    BATCH_CREATE("BATCH_CREATE"),
    DELETE_VERSION("DELETE_VERSION"),
    RECOVERY("RECOVERY");

    private final String value;

    OperationType(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }
  }

  /** Result types for audit logging */
  enum ResultType {
    SUCCESS("SUCCESS"),
    FAILURE("FAILURE");

    private final String value;

    ResultType(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }
  }

  /**
   * Log an audit record for an operation.
   *
   * @param requestId the request ID for correlation
   * @param tableId the table identifier
   * @param version the version number (may be null for some operations)
   * @param operator the user or service performing the operation
   * @param jobId the job ID for batch operations
   * @param operationType the type of operation
   * @param result the result of the operation
   * @param errorCode the error code if failed
   * @param payloadDigest digest of the request payload
   * @param details additional details
   */
  void logAudit(
      String requestId,
      String tableId,
      Long version,
      String operator,
      String jobId,
      OperationType operationType,
      ResultType result,
      String errorCode,
      String payloadDigest,
      String details);

  /**
   * Check if a request has already been processed (for replay safety).
   *
   * @param requestId the request identifier
   * @return true if already processed, false otherwise
   */
  boolean isRequestProcessed(String requestId);

  /**
   * Get audit logs by request ID.
   *
   * @param requestId the request identifier
   * @return list of audit records
   */
  List<ManifestStoreAuditLogPO> getAuditLogsByRequestId(String requestId);

  /**
   * Get audit logs for a table with pagination.
   *
   * @param tableId the table identifier
   * @param limit the limit
   * @param offset the offset
   * @return list of audit records
   */
  List<ManifestStoreAuditLogPO> listAuditLogs(String tableId, int limit, long offset);

  /**
   * Get audit logs for a specific table version.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return list of audit records
   */
  List<ManifestStoreAuditLogPO> getVersionAuditLogs(String tableId, Long version);

  /**
   * Get the latest audit log for a table.
   *
   * @param tableId the table identifier
   * @return the latest audit record
   */
  ManifestStoreAuditLogPO getLatestAuditLog(String tableId);

  /**
   * Calculate a digest for the request payload.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param manifestPath the manifest path
   * @return the digest string
   */
  String calculatePayloadDigest(String tableId, Long version, String manifestPath);

  /**
   * Calculate a digest for batch request payload.
   *
   * @param entries the list of entries
   * @return the digest string
   */
  String calculateBatchPayloadDigest(
      List<ManifestStoreTableVersionService.TableVersionEntry> entries);
}
