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
package org.apache.gravitino.lance.common.exception;

/**
 * Exception thrown when a version already exists during registration (CAS conflict).
 *
 * <p>This indicates that the version number submitted by Writer has already been registered by
 * another Writer. Writer should handle this by: 1. Lance Runtime checks if transaction can be
 * rebased 2. If rebasable, generate new manifest with new version number 3. Retry registration
 *
 * <p>This exception is retryable.
 */
public class TableVersionAlreadyExistsException extends RuntimeException {

  private final String tableId;
  private final Long version;
  private final Long currentLatestVersion;

  public TableVersionAlreadyExistsException(
      String message, String tableId, Long version, Long currentLatestVersion) {
    super(message);
    this.tableId = tableId;
    this.version = version;
    this.currentLatestVersion = currentLatestVersion;
  }

  public TableVersionAlreadyExistsException(
      String message, String tableId, Long version, Long currentLatestVersion, Throwable cause) {
    super(message, cause);
    this.tableId = tableId;
    this.version = version;
    this.currentLatestVersion = currentLatestVersion;
  }

  public String getTableId() {
    return tableId;
  }

  public Long getVersion() {
    return version;
  }

  public Long getCurrentLatestVersion() {
    return currentLatestVersion;
  }

  @Override
  public String getMessage() {
    return String.format(
        "Table version already exists for table %s: attempted version %d, current latest version is %d",
        tableId, version, currentLatestVersion);
  }
}
