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
package org.apache.gravitino.lance.common.staging;

/**
 * Exception thrown when manifest staging operations fail. This can occur during staging,
 * validation, commit, or abort operations.
 */
public class ManifestStagingException extends RuntimeException {

  private final String tableId;
  private final Long version;
  private final String stagingPath;
  private final OperationType operationType;

  public ManifestStagingException(
      String message,
      String tableId,
      Long version,
      String stagingPath,
      OperationType operationType) {
    super(message);
    this.tableId = tableId;
    this.version = version;
    this.stagingPath = stagingPath;
    this.operationType = operationType;
  }

  public ManifestStagingException(
      String message,
      String tableId,
      Long version,
      String stagingPath,
      OperationType operationType,
      Throwable cause) {
    super(message, cause);
    this.tableId = tableId;
    this.version = version;
    this.stagingPath = stagingPath;
    this.operationType = operationType;
  }

  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
  }

  public String getStagingPath() {
    return stagingPath;
  }

  public OperationType getOperationType() {
    return operationType;
  }

  @Override
  public String getMessage() {
    return String.format(
        "Manifest staging failed for table %s version %d: %s (operation: %s, path: %s)",
        tableId, version, super.getMessage(), operationType, stagingPath);
  }

  /** Operation types that can fail during staging. */
  public enum OperationType {
    STAGE("STAGE"),
    STAGE_FROM_FILE("STAGE_FROM_FILE"),
    VALIDATE("VALIDATE"),
    CALCULATE_ETAG("CALCULATE_ETAG"),
    COMMIT("COMMIT"),
    ABORT("ABORT"),
    GET_PATH("GET_PATH");

    private final String value;

    OperationType(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }
  }
}
