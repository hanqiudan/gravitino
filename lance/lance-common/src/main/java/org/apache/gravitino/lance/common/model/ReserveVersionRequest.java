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
 * Request model for reserving a version (PENDING status).
 *
 * This is the first step in the version reservation flow:
 * 1. Reserve version (PENDING) - Writer obtains the right to commit this version
 * 2. Execute Lance SDK write
 * 3. Confirm version (ACTIVE) - Writer confirms the version is ready
 */
public class ReserveVersionRequest {

  @JsonProperty("table_id")
  private String tableId;

  @JsonProperty("version")
  private Long version;

  @JsonProperty("request_id")
  private String requestId;

  @JsonProperty("created_by")
  private String createdBy;

  // Getters
  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
  }

  public String getRequestId() {
    return requestId;
  }

  public String getCreatedBy() {
    return createdBy;
  }

  // Setters (for JSON deserialization)
  public void setTableId(String tableId) {
    this.tableId = tableId;
  }

  public void setVersion(Long version) {
    this.version = version;
  }

  public void setRequestId(String requestId) {
    this.requestId = requestId;
  }

  public void setCreatedBy(String createdBy) {
    this.createdBy = createdBy;
  }

  // Validation
  public void validate() {
    if (StringUtils.isBlank(tableId)) {
      throw new IllegalArgumentException("table_id is required");
    }
    if (version == null || version <= 0) {
      throw new IllegalArgumentException("version must be a positive number");
    }
  }
}