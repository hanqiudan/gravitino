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
package org.apache.gravitino.lance.common.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/**
 * Response model for CreateTableVersion - version registration result.
 *
 * <p>Returned after successful version registration or when idempotency key matches previous
 * request.
 */
public class CreateTableVersionResponse {

  @JsonProperty("id")
  private Long id;

  @JsonProperty("table_id")
  private String tableId;

  @JsonProperty("version")
  private Long version;

  @JsonProperty("manifest_path")
  private String manifestPath;

  @JsonProperty("manifest_size")
  private Long manifestSize;

  @JsonProperty("e_tag")
  private String eTag;

  @JsonProperty("naming_scheme")
  private String namingScheme;

  @JsonProperty("metadata")
  private Map<String, String> metadata;

  @JsonProperty("status")
  private String status;

  @JsonProperty("commit_time")
  private Long commitTime;

  @JsonProperty("created_by")
  private String createdBy;

  @JsonProperty("idempotency_key")
  private String idempotencyKey;

  @JsonProperty("idempotent")
  private boolean idempotent;

  // Getters
  public Long getId() {
    return id;
  }

  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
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

  public Map<String, String> getMetadata() {
    return metadata;
  }

  public String getStatus() {
    return status;
  }

  public Long getCommitTime() {
    return commitTime;
  }

  public String getCreatedBy() {
    return createdBy;
  }

  public String getIdempotencyKey() {
    return idempotencyKey;
  }

  public boolean isIdempotent() {
    return idempotent;
  }

  // Setters (for JSON serialization)
  public void setId(Long id) {
    this.id = id;
  }

  public void setTableId(String tableId) {
    this.tableId = tableId;
  }

  public void setVersion(Long version) {
    this.version = version;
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

  public void setNamingScheme(String namingScheme) {
    this.namingScheme = namingScheme;
  }

  public void setMetadata(Map<String, String> metadata) {
    this.metadata = metadata;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public void setCommitTime(Long commitTime) {
    this.commitTime = commitTime;
  }

  public void setCreatedBy(String createdBy) {
    this.createdBy = createdBy;
  }

  public void setIdempotencyKey(String idempotencyKey) {
    this.idempotencyKey = idempotencyKey;
  }

  public void setIdempotent(boolean idempotent) {
    this.idempotent = idempotent;
  }

  // Legacy compatibility methods
  public Long getCreatedAt() {
    return commitTime;
  }

  public void setCreatedAt(Long createdAt) {
    this.commitTime = createdAt;
  }

  public String getRequestId() {
    return idempotencyKey;
  }

  public void setRequestId(String requestId) {
    this.idempotencyKey = requestId;
  }

  /** Builder for CreateTableVersionResponse. */
  public static Builder builder() {
    return new Builder();
  }

  public static class Builder {
    private final CreateTableVersionResponse response = new CreateTableVersionResponse();

    public Builder id(Long id) {
      response.setId(id);
      return this;
    }

    public Builder tableId(String tableId) {
      response.setTableId(tableId);
      return this;
    }

    public Builder version(Long version) {
      response.setVersion(version);
      return this;
    }

    public Builder manifestPath(String manifestPath) {
      response.setManifestPath(manifestPath);
      return this;
    }

    public Builder manifestSize(Long manifestSize) {
      response.setManifestSize(manifestSize);
      return this;
    }

    public Builder eTag(String eTag) {
      response.setETag(eTag);
      return this;
    }

    public Builder namingScheme(String namingScheme) {
      response.setNamingScheme(namingScheme);
      return this;
    }

    public Builder metadata(Map<String, String> metadata) {
      response.setMetadata(metadata);
      return this;
    }

    public Builder status(String status) {
      response.setStatus(status);
      return this;
    }

    public Builder commitTime(Long commitTime) {
      response.setCommitTime(commitTime);
      return this;
    }

    public Builder createdBy(String createdBy) {
      response.setCreatedBy(createdBy);
      return this;
    }

    public Builder idempotencyKey(String idempotencyKey) {
      response.setIdempotencyKey(idempotencyKey);
      return this;
    }

    public Builder idempotent(boolean idempotent) {
      response.setIdempotent(idempotent);
      return this;
    }

    public CreateTableVersionResponse build() {
      return response;
    }
  }
}
