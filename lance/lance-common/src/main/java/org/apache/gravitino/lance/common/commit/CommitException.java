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
package org.apache.gravitino.lance.common.commit;

/**
 * Exception thrown when a commit operation fails. This wraps failures during the Catalog Intercept
 * Commit flow.
 */
public class CommitException extends RuntimeException {

  private final String tableId;
  private final Long version;
  private final String stagingPath;

  public CommitException(String message) {
    super(message);
    this.tableId = null;
    this.version = null;
    this.stagingPath = null;
  }

  public CommitException(String message, Throwable cause) {
    super(message, cause);
    this.tableId = null;
    this.version = null;
    this.stagingPath = null;
  }

  public CommitException(String message, String tableId, Long version, String stagingPath) {
    super(message);
    this.tableId = tableId;
    this.version = version;
    this.stagingPath = stagingPath;
  }

  public CommitException(
      String message, String tableId, Long version, String stagingPath, Throwable cause) {
    super(message, cause);
    this.tableId = tableId;
    this.version = version;
    this.stagingPath = stagingPath;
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

  @Override
  public String getMessage() {
    StringBuilder sb = new StringBuilder(super.getMessage());
    if (tableId != null) {
      sb.append(" (tableId=").append(tableId);
      if (version != null) {
        sb.append(", version=").append(version);
      }
      if (stagingPath != null) {
        sb.append(", stagingPath=").append(stagingPath);
      }
      sb.append(")");
    }
    return sb.toString();
  }
}
