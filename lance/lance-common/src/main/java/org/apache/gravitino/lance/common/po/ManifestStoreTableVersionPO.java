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
import com.google.common.base.Preconditions;
import org.apache.commons.lang3.StringUtils;

/**
 * Persistent Object for ManifestStore TableVersion. This represents the binding of table_id ->
 * version -> manifest_path for Lance table version coordination via Gravitino.
 *
 * <p>Version Status Flow: PENDING (预占) → ACTIVE (生效) → DELETED (删除)
 *
 * <p>Version Mapping: - version: ManifestStore 协调版本号（外部版本） - lanceInternalVersion: Lance SDK
 * 生成的内部版本号
 */
public class ManifestStoreTableVersionPO {

  /** Version status enum */
  public enum Status {
    /** Version is reserved but not yet confirmed (预占状态) */
    PENDING("pending"),
    /** Version is active and readable (生效状态) */
    ACTIVE("active"),
    /** Version is deleted (删除状态) */
    DELETED("deleted");

    private final String value;

    Status(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }

    public static Status fromValue(String value) {
      for (Status status : Status.values()) {
        if (status.value.equalsIgnoreCase(value)) {
          return status;
        }
      }
      return ACTIVE; // Default
    }
  }

  /** Unique identifier for this version record */
  private Long id;

  /** The table identifier (namespace/table_name format) */
  private String tableId;

  /** The version number (ManifestStore external version) */
  private Long version;

  /** The Lance SDK internal version number (mapping field) */
  private Long lanceInternalVersion;

  /** Path to the manifest file in object storage */
  private String manifestPath;

  /** Size of the manifest file in bytes */
  private Long manifestSize;

  /** ETag for the manifest file (for integrity verification) */
  private String eTag;

  /** Naming scheme used for the manifest (e.g., "{version}.manifest") */
  private String namingScheme;

  /** Additional metadata as JSON string */
  private String metadata;

  /** Status of this version (PENDING, ACTIVE, DELETED) */
  private String status;

  /** Timestamp when this version was created */
  private Long createdAt;

  /** User or service that created this version */
  private String createdBy;

  /** Request ID for idempotency and audit correlation */
  private String requestId;

  /** Soft delete timestamp (0 means not deleted) */
  private Long deletedAt;

  public Long getId() {
    return id;
  }

  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
  }

  public Long getLanceInternalVersion() {
    return lanceInternalVersion;
  }

  public String getManifestPath() {
    return manifestPath;
  }

  public Long getManifestSize() {
    return manifestSize;
  }

  public String getETag() {
    return eTag;
  }

  public String getNamingScheme() {
    return namingScheme;
  }

  public String getMetadata() {
    return metadata;
  }

  public String getStatus() {
    return status;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public String getCreatedBy() {
    return createdBy;
  }

  public String getRequestId() {
    return requestId;
  }

  public Long getDeletedAt() {
    return deletedAt;
  }

  // Setter methods for status updates (used by confirm operation)

  public void setLanceInternalVersion(Long lanceInternalVersion) {
    this.lanceInternalVersion = lanceInternalVersion;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public void setManifestPath(String manifestPath) {
    this.manifestPath = manifestPath;
  }

  public void setManifestSize(Long manifestSize) {
    this.manifestSize = manifestSize;
  }

  public void setETag(String eTag) {
    this.eTag = eTag;
  }

  public void setCreatedAt(Long createdAt) {
    this.createdAt = createdAt;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ManifestStoreTableVersionPO)) {
      return false;
    }
    ManifestStoreTableVersionPO that = (ManifestStoreTableVersionPO) o;
    return Objects.equal(getId(), that.getId())
        && Objects.equal(getTableId(), that.getTableId())
        && Objects.equal(getVersion(), that.getVersion())
        && Objects.equal(getLanceInternalVersion(), that.getLanceInternalVersion())
        && Objects.equal(getManifestPath(), that.getManifestPath())
        && Objects.equal(getManifestSize(), that.getManifestSize())
        && Objects.equal(getETag(), that.getETag())
        && Objects.equal(getNamingScheme(), that.getNamingScheme())
        && Objects.equal(getMetadata(), that.getMetadata())
        && Objects.equal(getStatus(), that.getStatus())
        && Objects.equal(getCreatedAt(), that.getCreatedAt())
        && Objects.equal(getCreatedBy(), that.getCreatedBy())
        && Objects.equal(getRequestId(), that.getRequestId())
        && Objects.equal(getDeletedAt(), that.getDeletedAt());
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(
        getId(),
        getTableId(),
        getVersion(),
        getLanceInternalVersion(),
        getManifestPath(),
        getManifestSize(),
        getETag(),
        getNamingScheme(),
        getMetadata(),
        getStatus(),
        getCreatedAt(),
        getCreatedBy(),
        getRequestId(),
        getDeletedAt());
  }

  /** Builder for ManifestStoreTableVersionPO */
  public static class Builder {
    private final ManifestStoreTableVersionPO po;

    private Builder() {
      po = new ManifestStoreTableVersionPO();
    }

    public Builder withId(Long id) {
      po.id = id;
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

    public Builder withLanceInternalVersion(Long lanceInternalVersion) {
      po.lanceInternalVersion = lanceInternalVersion;
      return this;
    }

    public Builder withManifestPath(String manifestPath) {
      po.manifestPath = manifestPath;
      return this;
    }

    public Builder withManifestSize(Long manifestSize) {
      po.manifestSize = manifestSize;
      return this;
    }

    public Builder withETag(String eTag) {
      po.eTag = eTag;
      return this;
    }

    public Builder withNamingScheme(String namingScheme) {
      po.namingScheme = namingScheme;
      return this;
    }

    public Builder withMetadata(String metadata) {
      po.metadata = metadata;
      return this;
    }

    public Builder withStatus(String status) {
      po.status = status;
      return this;
    }

    public Builder withCreatedAt(Long createdAt) {
      po.createdAt = createdAt;
      return this;
    }

    public Builder withCreatedBy(String createdBy) {
      po.createdBy = createdBy;
      return this;
    }

    public Builder withRequestId(String requestId) {
      po.requestId = requestId;
      return this;
    }

    public Builder withDeletedAt(Long deletedAt) {
      po.deletedAt = deletedAt;
      return this;
    }

    private void validate() {
      Preconditions.checkArgument(StringUtils.isNotBlank(po.tableId), "Table ID is required");
      Preconditions.checkArgument(po.version != null, "Version is required");
      // Manifest path is required for ACTIVE status, optional for PENDING
      if (po.status != null && Status.PENDING.getValue().equalsIgnoreCase(po.status)) {
        // PENDING status - manifest path can be null
      } else {
        Preconditions.checkArgument(
            StringUtils.isNotBlank(po.manifestPath), "Manifest path is required for ACTIVE status");
      }
      Preconditions.checkArgument(po.deletedAt != null, "Deleted at is required");
    }

    public ManifestStoreTableVersionPO build() {
      validate();
      // Set defaults
      if (po.status == null) {
        po.status = Status.ACTIVE.getValue();
      }
      if (po.createdAt == null) {
        po.createdAt = System.currentTimeMillis();
      }
      if (po.deletedAt == null) {
        po.deletedAt = 0L;
      }
      return po;
    }
  }

  public static Builder builder() {
    return new Builder();
  }
}
