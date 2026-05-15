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
package org.apache.gravitino.lance.common.batch;

import java.util.List;

/**
 * Exception thrown when a batch version registration operation fails. This wraps failures during
 * batch operations.
 */
public class BatchException extends RuntimeException {

  private final int entryCount;
  private final List<String> stagingPaths;

  public BatchException(String message) {
    super(message);
    this.entryCount = 0;
    this.stagingPaths = null;
  }

  public BatchException(String message, Throwable cause) {
    super(message, cause);
    this.entryCount = 0;
    this.stagingPaths = null;
  }

  public BatchException(String message, int entryCount, List<String> stagingPaths) {
    super(message);
    this.entryCount = entryCount;
    this.stagingPaths = stagingPaths;
  }

  public BatchException(
      String message, int entryCount, List<String> stagingPaths, Throwable cause) {
    super(message, cause);
    this.entryCount = entryCount;
    this.stagingPaths = stagingPaths;
  }

  public int getEntryCount() {
    return entryCount;
  }

  public List<String> getStagingPaths() {
    return stagingPaths;
  }

  @Override
  public String getMessage() {
    StringBuilder sb = new StringBuilder(super.getMessage());
    if (entryCount > 0) {
      sb.append(" (entryCount=").append(entryCount);
      if (stagingPaths != null && !stagingPaths.isEmpty()) {
        sb.append(", stagingPaths=").append(stagingPaths.size());
      }
      sb.append(")");
    }
    return sb.toString();
  }
}
