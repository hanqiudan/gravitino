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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.mapper.ManifestStoreAuditLogMapper;
import org.apache.gravitino.lance.common.po.ManifestStoreAuditLogPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;

/**
 * Implementation of ManifestStoreAuditLogService. This handles the persistence of audit records for
 * version operations and provides replay safety checks.
 */
public class ManifestStoreAuditLogServiceImpl implements ManifestStoreAuditLogService {

  private final ManifestStoreAuditLogMapper mapper;

  public ManifestStoreAuditLogServiceImpl(ManifestStoreAuditLogMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  public void logAudit(
      String requestId,
      String tableId,
      Long version,
      String operator,
      String jobId,
      OperationType operationType,
      ResultType result,
      String errorCode,
      String payloadDigest,
      String details) {

    ManifestStoreAuditLogPO po =
        ManifestStoreAuditLogPO.builder()
            .withRequestId(requestId)
            .withTableId(tableId)
            .withVersion(version)
            .withOperator(operator)
            .withJobId(jobId)
            .withOperationType(operationType.getValue())
            .withResult(result.getValue())
            .withErrorCode(errorCode)
            .withTimestamp(System.currentTimeMillis())
            .withPayloadDigest(payloadDigest)
            .withDetails(details)
            .build();

    mapper.insertAuditLog(po);
  }

  @Override
  public boolean isRequestProcessed(String requestId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(requestId), "Request ID is required");
    return mapper.existsByRequestId(requestId);
  }

  @Override
  public List<ManifestStoreAuditLogPO> getAuditLogsByRequestId(String requestId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(requestId), "Request ID is required");
    return mapper.selectByRequestId(requestId);
  }

  @Override
  public List<ManifestStoreAuditLogPO> listAuditLogs(String tableId, int limit, long offset) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(limit > 0, "Limit must be positive");
    return mapper.listAuditLogsByTableId(tableId, limit, offset);
  }

  @Override
  public List<ManifestStoreAuditLogPO> getVersionAuditLogs(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    return mapper.listAuditLogsByTableIdAndVersion(tableId, version);
  }

  @Override
  public ManifestStoreAuditLogPO getLatestAuditLog(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    return mapper.selectLatestAuditLogByTableId(tableId);
  }

  @Override
  public String calculatePayloadDigest(String tableId, Long version, String manifestPath) {
    // Create a combined string of the payload components
    String payload = tableId + ":" + version + ":" + manifestPath;

    // Calculate SHA-256 digest
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));

      // Convert to hex string
      StringBuilder hexString = new StringBuilder();
      for (byte b : hash) {
        String hex = Integer.toHexString(0xff & b);
        if (hex.length() == 1) {
          hexString.append('0');
        }
        hexString.append(hex);
      }
      return hexString.toString();
    } catch (Exception e) {
      // Fallback to simple hash if SHA-256 is not available
      return String.valueOf(payload.hashCode());
    }
  }

  @Override
  public String calculateBatchPayloadDigest(
      List<ManifestStoreTableVersionService.TableVersionEntry> entries) {
    Preconditions.checkArgument(entries != null && !entries.isEmpty(), "Entries cannot be empty");

    // Build combined payload string
    StringBuilder sb = new StringBuilder();
    for (ManifestStoreTableVersionService.TableVersionEntry entry : entries) {
      sb.append(entry.getTableId()).append(":");
      sb.append(entry.getVersion()).append(":");
      sb.append(entry.getManifestPath()).append(";");
    }
    String payload = sb.toString();

    // Calculate SHA-256 digest
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));

      StringBuilder hexString = new StringBuilder();
      for (byte b : hash) {
        String hex = Integer.toHexString(0xff & b);
        if (hex.length() == 1) {
          hexString.append('0');
        }
        hexString.append(hex);
      }
      return hexString.toString();
    } catch (Exception e) {
      return String.valueOf(payload.hashCode());
    }
  }
}
