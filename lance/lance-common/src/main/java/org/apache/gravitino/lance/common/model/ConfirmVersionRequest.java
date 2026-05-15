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
import org.apache.commons.lang3.StringUtils;

/**
 * Request model for confirming a version (PENDING → ACTIVE status).
 *
 * This is the final step in the version reservation flow:
 * 1. Reserve version (PENDING) - Writer obtained the right to commit
 * 2. Execute Lance SDK write - Lance SDK generates internal version
 * 3. Confirm version (ACTIVE) - Writer confirms with manifest path and Lance internal version
 */
public class ConfirmVersionRequest {

  @JsonProperty("version")
  private Long version;

  @JsonProperty("manifest_path")
  private String manifestPath;

  @JsonProperty("manifest_size")
  private Long manifestSize;

  @JsonProperty("e_tag")
  private String eTag;

  @JsonProperty("lance_internal_version")
  private Long lanceInternalVersion;

  @JsonProperty("naming_scheme")
  private String namingScheme;

  @JsonProperty("metadata")
  private String metadata;

  // Getters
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

  public Long getLanceInternalVersion() {
    return lanceInternalVersion;
  }

  public String getNamingScheme() {
    return namingScheme;
  }

  public String getMetadata() {
    return metadata;
  }

  // Setters (for JSON deserialization)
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

  public void setLanceInternalVersion(Long lanceInternalVersion) {
    this.lanceInternalVersion = lanceInternalVersion;
  }

  public void setNamingScheme(String namingScheme) {
    this.namingScheme = namingScheme;
  }

  public void setMetadata(String metadata) {
    this.metadata = metadata;
  }

  // Validation
  public void validate() {
    if (version == null || version <= 0) {
      throw new IllegalArgumentException("version must be a positive number");
    }
    if (StringUtils.isBlank(manifestPath)) {
      throw new IllegalArgumentException("manifest_path is required");
    }
    if (lanceInternalVersion == null || lanceInternalVersion <= 0) {
      throw new IllegalArgumentException("lance_internal_version must be a positive number");
    }
  }
}