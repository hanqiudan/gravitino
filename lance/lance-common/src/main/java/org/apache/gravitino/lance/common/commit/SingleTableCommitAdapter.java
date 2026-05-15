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

import com.google.common.base.Preconditions;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.apache.gravitino.lance.common.staging.ManifestStagingAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adapter for single-table commit operations. This coordinates the Lance commit flow with Gravitino
 * version registration, implementing the Catalog Intercept Commit pattern.
 *
 * <p>The commit flow: 1. Stage candidate manifest (ManifestStagingAdapter) 2. Validate manifest
 * size and integrity 3. Check for version conflicts 4. Register version with Gravitino
 * (ManifestStoreTableVersionService) 5. Commit manifest to final location 6. Log audit trail
 *
 * <p>If any step fails after staging, abort and cleanup.
 */
public class SingleTableCommitAdapter {

  private static final Logger LOG = LoggerFactory.getLogger(SingleTableCommitAdapter.class);

  private final ManifestStagingAdapter stagingAdapter;
  private final ManifestStoreTableVersionService versionService;
  private final ManifestStoreAuditLogService auditLogService;

  public SingleTableCommitAdapter(
      ManifestStagingAdapter stagingAdapter,
      ManifestStoreTableVersionService versionService,
      ManifestStoreAuditLogService auditLogService) {
    Preconditions.checkArgument(stagingAdapter != null, "Staging adapter is required");
    Preconditions.checkArgument(versionService != null, "Version service is required");
    Preconditions.checkArgument(auditLogService != null, "Audit log service is required");

    this.stagingAdapter = stagingAdapter;
    this.versionService = versionService;
    this.auditLogService = auditLogService;
  }

  /**
   * Commit a candidate manifest for a table version. This implements the Catalog Intercept Commit
   * pattern.
   *
   * @param tableId the table identifier (namespace$table format)
   * @param version the version number to register
   * @param manifestContent the manifest content bytes
   * @param namingScheme the naming scheme for manifest files
   * @param requestId optional request ID for idempotency
   * @return the commit result containing the final manifest path and metadata
   * @throws ManifestStoreVersionConflictException if version already exists
   */
  public CommitResult commitTableVersion(
      String tableId, Long version, byte[] manifestContent, String namingScheme, String requestId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    Preconditions.checkArgument(
        manifestContent != null && manifestContent.length > 0, "Manifest content is required");

    // Generate request ID if not provided
    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    // Check idempotency - if request already processed, return success
    if (auditLogService.isRequestProcessed(effectiveRequestId)) {
      LOG.info(
          "Request {} already processed for table {}, version {}",
          effectiveRequestId,
          tableId,
          version);
      // Load existing version info
      if (versionService.versionExists(tableId, version)) {
        return CommitResult.idempotent(
            effectiveRequestId, versionService.getVersion(tableId, version).getManifestPath());
      }
      // Request processed but version not found - should not happen
      throw new IllegalStateException(
          "Request " + effectiveRequestId + " processed but version not found");
    }

    String stagingPath = null;
    try {
      // Step 1: Stage the candidate manifest
      stagingPath = stagingAdapter.stageManifest(tableId, version, manifestContent, namingScheme);
      LOG.debug("Staged manifest at {} for table {}, version {}", stagingPath, tableId, version);

      // Step 2: Validate manifest
      long manifestSize = stagingAdapter.validateManifest(stagingPath);
      String eTag = stagingAdapter.calculateETag(stagingPath);

      // Step 3: Check for version conflicts
      if (versionService.versionExists(tableId, version)) {
        ManifestStoreTableVersionPO existingVersion = versionService.getVersion(tableId, version);
        throw new ManifestStoreVersionConflictException(
            "Version " + version + " already exists for table " + tableId,
            tableId,
            version,
            existingVersion != null ? existingVersion.getVersion() : version);
      }

      // Step 4: Register version with Gravitino
      String finalPath = stagingAdapter.getFinalPath(tableId, version, namingScheme);
      ManifestStoreTableVersionPO entry =
          versionService.createTableVersion(
              tableId,
              version,
              finalPath,
              manifestSize,
              eTag,
              namingScheme,
              null,
              effectiveRequestId,
              "system");

      // Step 5: Commit manifest to final location
      stagingAdapter.commitManifest(stagingPath, finalPath);
      LOG.info("Committed manifest {} for table {}, version {}", finalPath, tableId, version);

      // Step 6: Log audit trail
      String payloadDigest = auditLogService.calculatePayloadDigest(tableId, version, finalPath);
      auditLogService.logAudit(
          effectiveRequestId,
          tableId,
          version,
          "system",
          null,
          ManifestStoreAuditLogService.OperationType.CREATE_VERSION,
          ManifestStoreAuditLogService.ResultType.SUCCESS,
          null,
          payloadDigest,
          "Manifest committed successfully");

      return CommitResult.success(effectiveRequestId, entry);
    } catch (ManifestStoreVersionConflictException e) {
      // Conflict - abort staging
      abortIfNeeded(stagingPath);
      logAuditFailure(
          effectiveRequestId, tableId, version, "VERSION_CONFLICT", e.getMessage(), null);
      throw e;
    } catch (Exception e) {
      // Other failure - abort staging
      abortIfNeeded(stagingPath);
      logAuditFailure(
          effectiveRequestId, tableId, version, "COMMIT_FAILED", e.getMessage(), stagingPath);
      throw new CommitException("Failed to commit table version: " + e.getMessage(), e);
    }
  }

  /**
   * Commit a candidate manifest from an existing file.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param sourcePath the source manifest file path
   * @param namingScheme the naming scheme
   * @param requestId optional request ID
   * @return the commit result
   */
  public CommitResult commitTableVersionFromFile(
      String tableId, Long version, String sourcePath, String namingScheme, String requestId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(sourcePath), "Source path is required");

    String effectiveRequestId =
        StringUtils.isNotBlank(requestId) ? requestId : UUID.randomUUID().toString();

    if (auditLogService.isRequestProcessed(effectiveRequestId)) {
      LOG.info("Request {} already processed", effectiveRequestId);
      if (versionService.versionExists(tableId, version)) {
        return CommitResult.idempotent(
            effectiveRequestId, versionService.getVersion(tableId, version).getManifestPath());
      }
      throw new IllegalStateException("Request processed but version not found");
    }

    String stagingPath = null;
    try {
      stagingPath =
          stagingAdapter.stageManifestFromFile(tableId, version, sourcePath, namingScheme);
      long manifestSize = stagingAdapter.validateManifest(stagingPath);
      String eTag = stagingAdapter.calculateETag(stagingPath);

      if (versionService.versionExists(tableId, version)) {
        ManifestStoreTableVersionPO existingVersion = versionService.getVersion(tableId, version);
        throw new ManifestStoreVersionConflictException(
            "Version " + version + " already exists",
            tableId,
            version,
            existingVersion != null ? existingVersion.getVersion() : version);
      }

      String finalPath = stagingAdapter.getFinalPath(tableId, version, namingScheme);
      ManifestStoreTableVersionPO entry =
          versionService.createTableVersion(
              tableId,
              version,
              finalPath,
              manifestSize,
              eTag,
              namingScheme,
              null,
              effectiveRequestId,
              "system");

      stagingAdapter.commitManifest(stagingPath, finalPath);

      String payloadDigest = auditLogService.calculatePayloadDigest(tableId, version, finalPath);
      auditLogService.logAudit(
          effectiveRequestId,
          tableId,
          version,
          "system",
          null,
          ManifestStoreAuditLogService.OperationType.CREATE_VERSION,
          ManifestStoreAuditLogService.ResultType.SUCCESS,
          null,
          payloadDigest,
          "Manifest committed from file");

      return CommitResult.success(effectiveRequestId, entry);
    } catch (ManifestStoreVersionConflictException e) {
      abortIfNeeded(stagingPath);
      logAuditFailure(
          effectiveRequestId, tableId, version, "VERSION_CONFLICT", e.getMessage(), null);
      throw e;
    } catch (Exception e) {
      abortIfNeeded(stagingPath);
      logAuditFailure(
          effectiveRequestId, tableId, version, "COMMIT_FAILED", e.getMessage(), stagingPath);
      throw new CommitException("Failed to commit manifest from file: " + e.getMessage(), e);
    }
  }

  /** Abort a staged manifest if it exists. */
  private void abortIfNeeded(String stagingPath) {
    if (StringUtils.isNotBlank(stagingPath)) {
      try {
        stagingAdapter.abortManifest(stagingPath);
        LOG.debug("Aborted staged manifest at {}", stagingPath);
      } catch (Exception e) {
        LOG.warn("Failed to abort staged manifest at {}: {}", stagingPath, e.getMessage());
      }
    }
  }

  /** Log audit failure. */
  private void logAuditFailure(
      String requestId,
      String tableId,
      Long version,
      String errorCode,
      String details,
      String stagingPath) {
    try {
      auditLogService.logAudit(
          requestId,
          tableId,
          version,
          "system",
          null,
          ManifestStoreAuditLogService.OperationType.CREATE_VERSION,
          ManifestStoreAuditLogService.ResultType.FAILURE,
          errorCode,
          stagingPath != null ? stagingPath : "N/A",
          details);
    } catch (Exception e) {
      LOG.warn("Failed to log audit failure: {}", e.getMessage());
    }
  }

  /** Result of a commit operation. */
  public static class CommitResult {
    private final String requestId;
    private final boolean idempotent;
    private final String manifestPath;
    private final Long version;
    private final Long manifestSize;
    private final String eTag;

    private CommitResult(
        String requestId,
        boolean idempotent,
        String manifestPath,
        Long version,
        Long manifestSize,
        String eTag) {
      this.requestId = requestId;
      this.idempotent = idempotent;
      this.manifestPath = manifestPath;
      this.version = version;
      this.manifestSize = manifestSize;
      this.eTag = eTag;
    }

    public static CommitResult success(String requestId, ManifestStoreTableVersionPO entry) {
      return new CommitResult(
          requestId,
          false,
          entry.getManifestPath(),
          entry.getVersion(),
          entry.getManifestSize(),
          entry.getETag());
    }

    public static CommitResult idempotent(String requestId, String manifestPath) {
      return new CommitResult(requestId, true, manifestPath, null, null, null);
    }

    public String getRequestId() {
      return requestId;
    }

    public boolean isIdempotent() {
      return idempotent;
    }

    public String getManifestPath() {
      return manifestPath;
    }

    public Long getVersion() {
      return version;
    }

    public Long getManifestSize() {
      return manifestSize;
    }

    public String getETag() {
      return eTag;
    }
  }
}
