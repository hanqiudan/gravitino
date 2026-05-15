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
package org.apache.gravitino.lance.common.po;

import com.google.common.base.Objects;

/**
 * Persistent Object for ManifestStore AuditLog. This records all operations on table versions for
 * audit trail and replay safety.
 */
public class ManifestStoreAuditLogPO {

  /** Unique identifier for this audit record */
  private Long id;

  /** Request ID for idempotency and correlation */
  private String requestId;

  /** The table identifier (namespace/table_name format) */
  private String tableId;

  /** The version number involved in the operation */
  private Long version;

  /** User or service that performed the operation */
  private String operator;

  /** Job ID for batch operations correlation */
  private String jobId;

  /** Operation type: CREATE_VERSION, GET_VERSION, LIST_VERSIONS, DELETE_VERSION, BATCH_CREATE */
  private String operationType;

  /** Result of the operation: SUCCESS, FAILURE */
  private String result;

  /** Error code if result is FAILURE */
  private String errorCode;

  /** Timestamp when the operation occurred */
  private Long timestamp;

  /** Digest of the request payload for verification */
  private String payloadDigest;

  /** Additional details as JSON string */
  private String details;

  public Long getId() {
    return id;
  }

  public String getRequestId() {
    return requestId;
  }

  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
  }

  public String getOperator() {
    return operator;
  }

  public String getJobId() {
    return jobId;
  }

  public String getOperationType() {
    return operationType;
  }

  public String getResult() {
    return result;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public Long getTimestamp() {
    return timestamp;
  }

  public String getPayloadDigest() {
    return payloadDigest;
  }

  public String getDetails() {
    return details;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ManifestStoreAuditLogPO)) {
      return false;
    }
    ManifestStoreAuditLogPO that = (ManifestStoreAuditLogPO) o;
    return Objects.equal(getId(), that.getId())
        && Objects.equal(getRequestId(), that.getRequestId())
        && Objects.equal(getTableId(), that.getTableId())
        && Objects.equal(getVersion(), that.getVersion())
        && Objects.equal(getOperator(), that.getOperator())
        && Objects.equal(getJobId(), that.getJobId())
        && Objects.equal(getOperationType(), that.getOperationType())
        && Objects.equal(getResult(), that.getResult())
        && Objects.equal(getErrorCode(), that.getErrorCode())
        && Objects.equal(getTimestamp(), that.getTimestamp())
        && Objects.equal(getPayloadDigest(), that.getPayloadDigest())
        && Objects.equal(getDetails(), that.getDetails());
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(
        getId(),
        getRequestId(),
        getTableId(),
        getVersion(),
        getOperator(),
        getJobId(),
        getOperationType(),
        getResult(),
        getErrorCode(),
        getTimestamp(),
        getPayloadDigest(),
        getDetails());
  }

  /** Builder for ManifestStoreAuditLogPO */
  public static class Builder {
    private final ManifestStoreAuditLogPO po;

    private Builder() {
      po = new ManifestStoreAuditLogPO();
    }

    public Builder withId(Long id) {
      po.id = id;
      return this;
    }

    public Builder withRequestId(String requestId) {
      po.requestId = requestId;
      return this;
    }

    public Builder withTableId(String tableId) {
      po.tableId = tableId;
      return this;
    }

    public Builder withVersion(Long version) {
      po.version = version;
      return this;
    }

    public Builder withOperator(String operator) {
      po.operator = operator;
      return this;
    }

    public Builder withJobId(String jobId) {
      po.jobId = jobId;
      return this;
    }

    public Builder withOperationType(String operationType) {
      po.operationType = operationType;
      return this;
    }

    public Builder withResult(String result) {
      po.result = result;
      return this;
    }

    public Builder withErrorCode(String errorCode) {
      po.errorCode = errorCode;
      return this;
    }

    public Builder withTimestamp(Long timestamp) {
      po.timestamp = timestamp;
      return this;
    }

    public Builder withPayloadDigest(String payloadDigest) {
      po.payloadDigest = payloadDigest;
      return this;
    }

    public Builder withDetails(String details) {
      po.details = details;
      return this;
    }

    public ManifestStoreAuditLogPO build() {
      if (po.timestamp == null) {
        po.timestamp = System.currentTimeMillis();
      }
      return po;
    }
  }

  public static Builder builder() {
    return new Builder();
  }
}
