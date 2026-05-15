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
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.conflict.ConflictHandlingAdapter;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.gravitino.lance.common.staging.ManifestStagingAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adapter for batch table version registration. This handles the registration of multiple table
 * versions in a single atomic operation, useful for multi-table transactions.
 *
 * <p>Batch operation flow: 1. Validate all entries 2. Pre-check conflicts for all tables 3. Stage
 * all manifests 4. Register all versions atomically 5. Commit all manifests 6. Log audit trail
 *
 * <p>If any step fails, abort all staging files and log failure.
 */
public class BatchTableVersionAdapter {

  private static final Logger LOG = LoggerFactory.getLogger(BatchTableVersionAdapter.class);

  private final ManifestStagingAdapter stagingAdapter;
  private final ManifestStoreTableVersionService versionService;
  private final ManifestStoreAuditLogService auditLogService;
  private final ConflictHandlingAdapter conflictAdapter;

  public BatchTableVersionAdapter(
      ManifestStagingAdapter stagingAdapter,
      ManifestStoreTableVersionService versionService,
      ManifestStoreAuditLogService auditLogService,
      ConflictHandlingAdapter conflictAdapter) {
    Preconditions.checkArgument(stagingAdapter != null, "Staging adapter is required");
    Preconditions.checkArgument(versionService != null, "Version service is required");
    Preconditions.checkArgument(auditLogService != null, "Audit log service is required");
    Preconditions.checkArgument(conflictAdapter != null, "Conflict adapter is required");

    this.stagingAdapter = stagingAdapter;
    this.versionService = versionService;
    this.auditLogService = auditLogService;
    this.conflictAdapter = conflictAdapter;
  }

  /**
   * Register multiple table versions in a batch.
   *
   * @param entries the batch entries to register
   * @param requestId optional request ID for idempotency
   * @return the batch result containing all registered versions
   */
  public BatchResult registerBatchVersions(List<BatchEntry> entries, String requestId) {
    Preconditions.checkArgument(entries != null && !entries.isEmpty(), "Entries cannot be empty");

    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Check idempotency
    if (auditLogService.isRequestProcessed(effectiveRequestId)) {
      LOG.info("Batch request {} already processed", effectiveRequestId);
      // Load existing entries
      List<ManifestStoreTableVersionPO> existing = loadExistingVersions(entries);
      return BatchResult.idempotent(effectiveRequestId, existing);
    }

    List<String> stagingPaths = new ArrayList<>();
    try {
      // Step 1: Validate all entries
      validateEntries(entries);

      // Step 2: Pre-check conflicts
      List<ConflictHandlingAdapter.ConflictInfo> conflicts = checkAllConflicts(entries);
      if (!conflicts.isEmpty()) {
        throw new ManifestStoreVersionConflictException(
            "Batch contains conflicting versions",
            conflicts.get(0).getTableId(),
            conflicts.get(0).getProposedVersion(),
            conflicts.get(0).getExistingVersion());
      }

      // Step 3: Stage all manifests
      for (BatchEntry entry : entries) {
        String stagingPath =
            stagingAdapter.stageManifest(
                entry.getTableId(),
                entry.getVersion(),
                entry.getManifestContent(),
                entry.getNamingScheme());
        stagingPaths.add(stagingPath);
        LOG.debug("Staged manifest at {} for table {}", stagingPath, entry.getTableId());
      }

      // Step 4: Validate all staged manifests
      List<ManifestStoreTableVersionService.TableVersionEntry> versionEntries = new ArrayList<>();
      for (int i = 0; i < entries.size(); i++) {
        BatchEntry entry = entries.get(i);
        String stagingPath = stagingPaths.get(i);

        long manifestSize = stagingAdapter.validateManifest(stagingPath);
        String eTag = stagingAdapter.calculateETag(stagingPath);
        String finalPath =
            stagingAdapter.getFinalPath(
                entry.getTableId(), entry.getVersion(), entry.getNamingScheme());

        versionEntries.add(
            new ManifestStoreTableVersionService.TableVersionEntry(
                entry.getTableId(),
                entry.getVersion(),
                finalPath,
                manifestSize,
                eTag,
                entry.getNamingScheme(),
                entry.getMetadata(),
                entry.getCreatedBy() != null ? entry.getCreatedBy() : "system"));
      }

      // Step 5: Register all versions atomically
      List<ManifestStoreTableVersionPO> registered =
          versionService.batchCreateTableVersions(versionEntries, effectiveRequestId);

      // Step 6: Commit all manifests
      for (int i = 0; i < entries.size(); i++) {
        String stagingPath = stagingPaths.get(i);
        String finalPath = versionEntries.get(i).getManifestPath();
        stagingAdapter.commitManifest(stagingPath, finalPath);
        LOG.info("Committed manifest {} for table {}", finalPath, entries.get(i).getTableId());
      }

      // Step 7: Log audit trail
      String batchDigest = auditLogService.calculateBatchPayloadDigest(versionEntries);
      auditLogService.logAudit(
          effectiveRequestId,
          "batch",
          null,
          "system",
          null,
          ManifestStoreAuditLogService.OperationType.CREATE_VERSION,
          ManifestStoreAuditLogService.ResultType.SUCCESS,
          null,
          batchDigest,
          "Batch registered " + entries.size() + " versions");

      return BatchResult.success(effectiveRequestId, registered);
    } catch (ManifestStoreVersionConflictException e) {
      abortAll(stagingPaths);
      logBatchFailure(effectiveRequestId, "VERSION_CONFLICT", e.getMessage(), entries.size());
      throw e;
    } catch (Exception e) {
      abortAll(stagingPaths);
      logBatchFailure(effectiveRequestId, "BATCH_FAILED", e.getMessage(), entries.size());
      throw new BatchException("Batch registration failed: " + e.getMessage(), e);
    }
  }

  /**
   * Validate all batch entries.
   *
   * @param entries the entries to validate
   */
  private void validateEntries(List<BatchEntry> entries) {
    for (BatchEntry entry : entries) {
      Preconditions.checkArgument(
          StringUtils.isNotBlank(entry.getTableId()), "Table ID is required");
      Preconditions.checkArgument(
          entry.getVersion() != null && entry.getVersion() > 0, "Version must be positive");
      Preconditions.checkArgument(
          entry.getManifestContent() != null && entry.getManifestContent().length > 0,
          "Manifest content is required");
    }
  }

  /**
   * Check for conflicts in all entries.
   *
   * @param entries the entries to check
   * @return list of conflicts found, empty if no conflicts
   */
  private List<ConflictHandlingAdapter.ConflictInfo> checkAllConflicts(List<BatchEntry> entries) {
    List<ConflictHandlingAdapter.ConflictInfo> conflicts = new ArrayList<>();
    for (BatchEntry entry : entries) {
      ConflictHandlingAdapter.ConflictInfo conflict =
          conflictAdapter.checkConflict(entry.getTableId(), entry.getVersion());
      if (conflict != null) {
        conflicts.add(conflict);
      }
    }
    return conflicts;
  }

  /**
   * Abort all staged manifests.
   *
   * @param stagingPaths the staging paths to abort
   */
  private void abortAll(List<String> stagingPaths) {
    for (String stagingPath : stagingPaths) {
      if (StringUtils.isNotBlank(stagingPath)) {
        try {
          stagingAdapter.abortManifest(stagingPath);
          LOG.debug("Aborted staged manifest at {}", stagingPath);
        } catch (Exception e) {
          LOG.warn("Failed to abort staged manifest at {}: {}", stagingPath, e.getMessage());
        }
      }
    }
  }

  /**
   * Load existing versions for idempotent requests.
   *
   * @param entries the original entries
   * @return the existing version records
   */
  private List<ManifestStoreTableVersionPO> loadExistingVersions(List<BatchEntry> entries) {
    List<ManifestStoreTableVersionPO> existing = new ArrayList<>();
    for (BatchEntry entry : entries) {
      ManifestStoreTableVersionPO version =
          versionService.getVersion(entry.getTableId(), entry.getVersion());
      if (version != null) {
        existing.add(version);
      }
    }
    return existing;
  }

  /**
   * Log batch failure.
   *
   * @param requestId the request ID
   * @param errorCode the error code
   * @param details the failure details
   * @param entryCount the number of entries attempted
   */
  private void logBatchFailure(String requestId, String errorCode, String details, int entryCount) {
    try {
      auditLogService.logAudit(
          requestId,
          "batch",
          null,
          "system",
          null,
          ManifestStoreAuditLogService.OperationType.CREATE_VERSION,
          ManifestStoreAuditLogService.ResultType.FAILURE,
          errorCode,
          String.valueOf(entryCount),
          details);
    } catch (Exception e) {
      LOG.warn("Failed to log batch failure: {}", e.getMessage());
    }
  }

  /** Entry for batch registration. */
  public static class BatchEntry {
    private final String tableId;
    private final Long version;
    private final byte[] manifestContent;
    private final String namingScheme;
    private final String metadata;
    private final String createdBy;

    public BatchEntry(String tableId, Long version, byte[] manifestContent, String namingScheme) {
      this(tableId, version, manifestContent, namingScheme, null, null);
    }

    public BatchEntry(
        String tableId,
        Long version,
        byte[] manifestContent,
        String namingScheme,
        String metadata,
        String createdBy) {
      this.tableId = tableId;
      this.version = version;
      this.manifestContent = manifestContent;
      this.namingScheme = namingScheme;
      this.metadata = metadata;
      this.createdBy = createdBy;
    }

    public String getTableId() {
      return tableId;
    }

    public Long getVersion() {
      return version;
    }

    public byte[] getManifestContent() {
      return manifestContent;
    }

    public String getNamingScheme() {
      return namingScheme;
    }

    public String getMetadata() {
      return metadata;
    }

    public String getCreatedBy() {
      return createdBy;
    }
  }

  /** Result of batch registration. */
  public static class BatchResult {
    private final String requestId;
    private final boolean idempotent;
    private final List<ManifestStoreTableVersionPO> registeredVersions;
    private final int totalCount;

    private BatchResult(
        String requestId,
        boolean idempotent,
        List<ManifestStoreTableVersionPO> registeredVersions) {
      this.requestId = requestId;
      this.idempotent = idempotent;
      this.registeredVersions = registeredVersions;
      this.totalCount = registeredVersions.size();
    }

    public static BatchResult success(
        String requestId, List<ManifestStoreTableVersionPO> registered) {
      return new BatchResult(requestId, false, registered);
    }

    public static BatchResult idempotent(
        String requestId, List<ManifestStoreTableVersionPO> existing) {
      return new BatchResult(requestId, true, existing);
    }

    public String getRequestId() {
      return requestId;
    }

    public boolean isIdempotent() {
      return idempotent;
    }

    public List<ManifestStoreTableVersionPO> getRegisteredVersions() {
      return registeredVersions;
    }

    public int getTotalCount() {
      return totalCount;
    }
  }
}
