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

import com.google.common.base.Preconditions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.client.LanceTableVersionClient;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Batch version registry for registering multiple Lance table versions.
 *
 * <p>This adapter handles batch registration for multi-table transactions, such as partitioned
 * table writes or table+index table pairs.
 *
 * <p>Register Pattern flow: 1. Lance SDK writes for all tables complete 2. All versions generated
 * by Lance SDK 3. Batch registration with single idempotency key 4. If any version conflicts,
 * partial success reported
 *
 * <p>Usage:
 *
 * <pre>{@code
 * LanceBatchVersionRegistry registry = new LanceBatchVersionRegistry(gravitinoUri);
 *
 * // After all Lance SDK writes complete
 * List<BatchVersionEntry> entries = List.of(
 *     new BatchVersionEntry("catalog.schema.table1", location1, version1, "append"),
 *     new BatchVersionEntry("catalog.schema.table2", location2, version2, "append")
 * );
 *
 * BatchRegistryResult result = registry.registerBatch(entries, batchJobId);
 *
 * if (result.hasFailures()) {
 *     // Handle partial success
 *     result.getFailures().forEach(f -> LOG.warn("Failed: {}", f));
 * }
 * }</pre>
 *
 * <p>Note: This is non-atomic. Individual version registrations are atomic via CAS, but batch
 * registration is not atomic across tables. For true atomic multi-table commits, use database
 * transaction wrapping.
 */
public class LanceBatchVersionRegistry {

  private static final Logger LOG = LoggerFactory.getLogger(LanceBatchVersionRegistry.class);

  private static final String VERSIONS_DIR = "_versions";
  private static final String MANIFEST_EXTENSION = ".manifest";

  private final LanceTableVersionClient client;
  private final boolean enabled;
  private final String createdBy;

  /**
   * Create batch registry with Gravitino URI.
   *
   * @param gravitinoUri Gravitino Lance REST Server URI
   */
  public LanceBatchVersionRegistry(String gravitinoUri) {
    this(gravitinoUri, true, "lance-batch-registry");
  }

  /**
   * Create batch registry with full configuration.
   *
   * @param gravitinoUri Gravitino URI
   * @param enabled Enable/disable batch registration
   * @param createdBy Creator identifier
   */
  public LanceBatchVersionRegistry(String gravitinoUri, boolean enabled, String createdBy) {
    this.client = new LanceTableVersionClient(gravitinoUri);
    this.enabled = enabled && gravitinoUri != null && !gravitinoUri.isEmpty();
    this.createdBy = createdBy;
    LOG.info(
        "LanceBatchVersionRegistry initialized: enabled={}, entries can be registered in batch",
        enabled);
  }

  /**
   * Register multiple table versions in batch.
   *
   * <p>This is NOT atomic. Each registration is atomic via CAS, but failures don't rollback
   * successful registrations.
   *
   * @param entries List of version entries to register
   * @param batchId Batch identifier for idempotency (e.g., job ID)
   * @return Batch result with successes and failures
   */
  public BatchRegistryResult registerBatch(List<BatchVersionEntry> entries, String batchId) {
    Preconditions.checkArgument(entries != null && !entries.isEmpty(), "Entries cannot be empty");

    if (!enabled) {
      LOG.debug("Batch registry disabled, skipping {} entries", entries.size());
      return BatchRegistryResult.disabled();
    }

    String effectiveBatchId =
        StringUtils.isNotBlank(batchId) ? batchId : UUID.randomUUID().toString();

    List<CreateTableVersionResponse> successes = new ArrayList<>();
    List<BatchFailure> failures = new ArrayList<>();

    LOG.info(
        "Starting batch registration for {} entries with batchId={}",
        entries.size(),
        effectiveBatchId);

    for (int i = 0; i < entries.size(); i++) {
      BatchVersionEntry entry = entries.get(i);

      // Idempotency key: batchId + tableId + version
      String idempotencyKey =
          effectiveBatchId + "-" + entry.getTableId() + "-v" + entry.getVersion();

      // Manifest path
      String manifestPath = constructManifestPath(entry.getTableLocation(), entry.getVersion());

      // Build request
      CreateTableVersionRequest request =
          CreateTableVersionRequest.builder()
              .version(entry.getVersion())
              .manifestPath(manifestPath)
              .namingScheme("{version}" + MANIFEST_EXTENSION)
              .metadata(
                  createMetadata(entry.getOperationType(), effectiveBatchId, entry.getVersion()))
              .idempotencyKey(idempotencyKey)
              .createdBy(createdBy)
              .build();

      try {
        CreateTableVersionResponse response =
            client.createTableVersion(entry.getTableId(), request);

        if (response != null) {
          successes.add(response);
          LOG.debug(
              "Registered version {} for table {} (index {}, idempotent={})",
              response.getVersion(),
              entry.getTableId(),
              i,
              response.isIdempotent());
        }

      } catch (LanceTableVersionClient.VersionConflictException e) {
        // CAS conflict for this specific version
        failures.add(
            new BatchFailure(
                entry.getTableId(),
                entry.getVersion(),
                "VERSION_CONFLICT",
                e.getMessage(),
                e.isRetryable()));

        LOG.warn(
            "Version conflict for table {} version {} at index {}: {}",
            entry.getTableId(),
            entry.getVersion(),
            i,
            e.getMessage());

      } catch (Exception e) {
        // Other error for this entry
        failures.add(
            new BatchFailure(
                entry.getTableId(),
                entry.getVersion(),
                "REGISTRATION_ERROR",
                e.getMessage(),
                false));

        LOG.warn(
            "Failed to register version {} for table {} at index {}: {}",
            entry.getVersion(),
            entry.getTableId(),
            i,
            e.getMessage());
      }
    }

    LOG.info(
        "Batch registration completed: {} successes, {} failures, batchId={}",
        successes.size(),
        failures.size(),
        effectiveBatchId);

    return new BatchRegistryResult(effectiveBatchId, successes, failures);
  }

  /**
   * Check if batch registry is enabled.
   *
   * @return true if enabled
   */
  public boolean isEnabled() {
    return enabled;
  }

  // ========== Helper Methods ==========

  private String constructManifestPath(String tableLocation, long version) {
    return tableLocation + "/" + VERSIONS_DIR + "/" + version + MANIFEST_EXTENSION;
  }

  private Map<String, String> createMetadata(String operationType, String batchId, long version) {
    return Map.of(
        "operation",
        operationType != null ? operationType : "batch",
        "batch_id",
        batchId,
        "engine",
        "lance-batch-registry",
        "lance_version",
        String.valueOf(version));
  }

  // ========== Data Classes ==========

  /** Entry for batch version registration. */
  public static class BatchVersionEntry {
    private final String tableId;
    private final String tableLocation;
    private final long version;
    private final String operationType;

    public BatchVersionEntry(
        String tableId, String tableLocation, long version, String operationType) {
      Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
      Preconditions.checkArgument(
          StringUtils.isNotBlank(tableLocation), "Table location is required");
      Preconditions.checkArgument(version > 0, "Version must be positive");

      this.tableId = tableId;
      this.tableLocation = tableLocation;
      this.version = version;
      this.operationType = operationType;
    }

    public String getTableId() {
      return tableId;
    }

    public String getTableLocation() {
      return tableLocation;
    }

    public long getVersion() {
      return version;
    }

    public String getOperationType() {
      return operationType;
    }
  }

  /** Failure information for batch registration. */
  public static class BatchFailure {
    private final String tableId;
    private final long version;
    private final String errorCode;
    private final String errorMessage;
    private final boolean retryable;

    public BatchFailure(
        String tableId, long version, String errorCode, String errorMessage, boolean retryable) {
      this.tableId = tableId;
      this.version = version;
      this.errorCode = errorCode;
      this.errorMessage = errorMessage;
      this.retryable = retryable;
    }

    public String getTableId() {
      return tableId;
    }

    public long getVersion() {
      return version;
    }

    public String getErrorCode() {
      return errorCode;
    }

    public String getErrorMessage() {
      return errorMessage;
    }

    public boolean isRetryable() {
      return retryable;
    }

    @Override
    public String toString() {
      return String.format(
          "BatchFailure{tableId=%s, version=%d, errorCode=%s, retryable=%s}",
          tableId, version, errorCode, retryable);
    }
  }

  /** Result of batch registration. */
  public static class BatchRegistryResult {
    private final String batchId;
    private final List<CreateTableVersionResponse> successes;
    private final List<BatchFailure> failures;
    private final boolean disabled;

    private BatchRegistryResult(
        String batchId, List<CreateTableVersionResponse> successes, List<BatchFailure> failures) {
      this.batchId = batchId;
      this.successes = successes;
      this.failures = failures;
      this.disabled = false;
    }

    private BatchRegistryResult() {
      this.batchId = null;
      this.successes = new ArrayList<>();
      this.failures = new ArrayList<>();
      this.disabled = true;
    }

    public static BatchRegistryResult disabled() {
      return new BatchRegistryResult();
    }

    public String getBatchId() {
      return batchId;
    }

    public List<CreateTableVersionResponse> getSuccesses() {
      return successes;
    }

    public List<BatchFailure> getFailures() {
      return failures;
    }

    public boolean isDisabled() {
      return disabled;
    }

    public boolean hasFailures() {
      return !failures.isEmpty();
    }

    public boolean isCompleteSuccess() {
      return !disabled && failures.isEmpty() && !successes.isEmpty();
    }

    public boolean isPartialSuccess() {
      return !disabled && !failures.isEmpty() && !successes.isEmpty();
    }

    public boolean isCompleteFailure() {
      return !disabled && !failures.isEmpty() && successes.isEmpty();
    }

    public int getSuccessCount() {
      return successes.size();
    }

    public int getFailureCount() {
      return failures.size();
    }

    public int getTotalCount() {
      return successes.size() + failures.size();
    }

    @Override
    public String toString() {
      return String.format(
          "BatchRegistryResult{batchId=%s, successes=%d, failures=%d, disabled=%s}",
          batchId, successes.size(), failures.size(), disabled);
    }
  }
}
