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
 * Exception thrown when a version conflict occurs during table version registration. This typically
 * happens when concurrent writers try to register the same version.
 */
public class ManifestStoreVersionConflictException extends RuntimeException {

  private final String tableId;
  private final Long version;
  private final Long currentLatestVersion;

  public ManifestStoreVersionConflictException(
      String message, String tableId, Long version, Long currentLatestVersion) {
    super(message);
    this.tableId = tableId;
    this.version = version;
    this.currentLatestVersion = currentLatestVersion;
  }

  public ManifestStoreVersionConflictException(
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
        "Version conflict for table %s: attempted version %d, but current latest version is %d",
        tableId, version, currentLatestVersion);
  }
}
