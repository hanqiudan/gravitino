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
package org.apache.gravitino.lance.common.handler;

import com.google.common.base.Preconditions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreAuditLogService;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler for recovery and cleanup of manifest-related resources.
 *
 * <p>This handler manages: 1. Orphan manifest cleanup - manifests in _versions directory not
 * registered in ManifestStore 2. Failed registration recovery - cleanup staged manifests when
 * registration failed 3. Consistency verification - check manifest files match ManifestStore
 * records
 *
 * <p>Recovery scenarios: - Manifest file exists but version not registered: orphan cleanup -
 * Version registered but manifest file missing: mark as invalid or attempt recovery - Staged
 * manifest left from failed commit: cleanup staging directory
 */
public class ManifestRecoveryHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ManifestRecoveryHandler.class);

  private static final String MANIFESTS_DIR = "_versions";
  private static final String STAGING_DIR = "_staging";
  private static final String MANIFEST_EXTENSION = ".manifest";

  private final ManifestStoreTableVersionService versionService;
  private final ManifestStoreAuditLogService auditLogService;

  public ManifestRecoveryHandler(
      ManifestStoreTableVersionService versionService,
      ManifestStoreAuditLogService auditLogService) {
    Preconditions.checkArgument(versionService != null, "Version service is required");
    Preconditions.checkArgument(auditLogService != null, "Audit log service is required");

    this.versionService = versionService;
    this.auditLogService = auditLogService;
  }

  /**
   * Clean up orphan manifests that exist on disk but not in ManifestStore.
   *
   * @param tableId The table identifier
   * @param tableLocation The Lance table location on disk
   * @return Cleanup result with count of orphaned manifests removed
   */
  public CleanupResult cleanupOrphanManifests(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    Path versionsDir = Path.of(tableLocation, MANIFESTS_DIR);
    if (!Files.exists(versionsDir)) {
      LOG.debug("No _versions directory exists for table {}", tableId);
      return CleanupResult.noOrphans(tableId);
    }

    int orphanCount = 0;
    List<String> cleanedPaths = new java.util.ArrayList<>();

    try (Stream<Path> files = Files.list(versionsDir)) {
      List<Path> manifestFiles =
          files.filter(p -> p.toString().endsWith(MANIFEST_EXTENSION)).collect(Collectors.toList());

      for (Path manifestFile : manifestFiles) {
        String fileName = manifestFile.getFileName().toString();
        Long version = extractVersionFromFileName(fileName);

        if (version == null) {
          LOG.warn("Could not extract version from manifest file: {}", fileName);
          continue;
        }

        // Check if this version is registered in ManifestStore
        if (!versionService.versionExists(tableId, version)) {
          LOG.info(
              "Found orphan manifest for table {} version {}: {}", tableId, version, manifestFile);

          // Delete orphan manifest
          Files.deleteIfExists(manifestFile);
          orphanCount++;
          cleanedPaths.add(manifestFile.toString());

          // Log cleanup in audit trail
          auditLogService.logAudit(
              "recovery-" + System.currentTimeMillis(),
              tableId,
              version,
              "manifest-recovery-handler",
              null,
              ManifestStoreAuditLogService.OperationType.DELETE_VERSION,
              ManifestStoreAuditLogService.ResultType.SUCCESS,
              "ORPHAN_CLEANUP",
              "N/A",
              "Orphan manifest cleaned up: " + manifestFile);
        }
      }

    } catch (IOException e) {
      LOG.error("Failed to scan versions directory for table {}: {}", tableId, e.getMessage());
      return CleanupResult.failed(tableId, e.getMessage());
    }

    LOG.info("Cleaned up {} orphan manifests for table {}", orphanCount, tableId);
    return CleanupResult.success(tableId, orphanCount, cleanedPaths);
  }

  /**
   * Clean up staging directory for failed commits.
   *
   * @param tableId The table identifier
   * @param tableLocation The Lance table location
   * @return Cleanup result
   */
  public CleanupResult cleanupStagingDirectory(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    Path stagingDir = Path.of(tableLocation, STAGING_DIR);
    if (!Files.exists(stagingDir)) {
      LOG.debug("No staging directory exists for table {}", tableId);
      return CleanupResult.noOrphans(tableId);
    }

    int cleanedCount = 0;
    List<String> cleanedPaths = new java.util.ArrayList<>();

    try (Stream<Path> files = Files.list(stagingDir)) {
      List<Path> stagedFiles =
          files
              .filter(
                  p -> p.toString().endsWith(MANIFEST_EXTENSION) || p.toString().endsWith(".tmp"))
              .collect(Collectors.toList());

      for (Path stagedFile : stagedFiles) {
        LOG.info("Cleaning up staged file for table {}: {}", tableId, stagedFile);
        Files.deleteIfExists(stagedFile);
        cleanedCount++;
        cleanedPaths.add(stagedFile.toString());
      }

    } catch (IOException e) {
      LOG.error("Failed to clean staging directory for table {}: {}", tableId, e.getMessage());
      return CleanupResult.failed(tableId, e.getMessage());
    }

    LOG.info("Cleaned up {} staged files for table {}", cleanedCount, tableId);
    return CleanupResult.success(tableId, cleanedCount, cleanedPaths);
  }

  /**
   * Verify consistency between manifest files and ManifestStore records.
   *
   * @param tableId The table identifier
   * @param tableLocation The Lance table location
   * @return Verification result
   */
  public VerificationResult verifyConsistency(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    Path versionsDir = Path.of(tableLocation, MANIFESTS_DIR);
    boolean versionsDirExists = Files.exists(versionsDir);

    java.util.List<ConsistencyIssue> issues = new java.util.ArrayList<>();
    int verifiedCount = 0;

    // Get all registered versions from ManifestStore
    List<ManifestStoreTableVersionPO> registeredVersions =
        versionService.listVersions(tableId, null, 1000);

    // Check for registered versions without manifest files
    for (ManifestStoreTableVersionPO entry : registeredVersions) {
      Path manifestPath = Path.of(entry.getManifestPath());
      if (!Files.exists(manifestPath)) {
        issues.add(
            ConsistencyIssue.missingManifestFile(
                tableId, entry.getVersion(), entry.getManifestPath()));
      } else {
        // Verify file size matches
        try {
          long actualSize = Files.size(manifestPath);
          if (entry.getManifestSize() != null && actualSize != entry.getManifestSize()) {
            issues.add(
                ConsistencyIssue.sizeMismatch(
                    tableId, entry.getVersion(), entry.getManifestSize(), actualSize));
          }
        } catch (IOException e) {
          issues.add(
              ConsistencyIssue.verifyError(
                  tableId, entry.getVersion(), "Failed to read file size: " + e.getMessage()));
        }
        verifiedCount++;
      }
    }

    // Check for manifest files not registered (only if versions directory exists)
    if (versionsDirExists) {
      try (Stream<Path> files = Files.list(versionsDir)) {
        List<Path> manifestFiles =
            files
                .filter(p -> p.toString().endsWith(MANIFEST_EXTENSION))
                .collect(Collectors.toList());

        for (Path manifestFile : manifestFiles) {
          Long version = extractVersionFromFileName(manifestFile.getFileName().toString());
          if (version != null && !versionService.versionExists(tableId, version)) {
            issues.add(
                ConsistencyIssue.unregisteredManifest(tableId, version, manifestFile.toString()));
          }
        }

      } catch (IOException e) {
        LOG.error("Failed to scan versions directory: {}", e.getMessage());
        return VerificationResult.failed(tableId, e.getMessage());
      }
    } else if (registeredVersions.isEmpty()) {
      LOG.debug("No _versions directory and no registered versions for table {}", tableId);
      return VerificationResult.noManifests(tableId);
    }

    if (issues.isEmpty()) {
      LOG.info(
          "Consistency verification passed for table {}: {} versions verified",
          tableId,
          verifiedCount);
      return VerificationResult.consistent(tableId, verifiedCount);
    }

    LOG.warn("Consistency issues found for table {}: {} issues", tableId, issues.size());
    return VerificationResult.inconsistent(tableId, verifiedCount, issues);
  }

  /**
   * Recover from a failed commit by cleaning up resources.
   *
   * @param tableId The table identifier
   * @param tableLocation The table location
   * @param requestId The failed request ID
   * @return Recovery result
   */
  public RecoveryResult recoverFailedCommit(
      String tableId, String tableLocation, String requestId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    LOG.info("Recovering failed commit for table {}, request {}", tableId, requestId);

    // Clean up staging directory
    CleanupResult stagingCleanup = cleanupStagingDirectory(tableId, tableLocation);

    // Clean up any orphan manifests that might have been created
    CleanupResult orphanCleanup = cleanupOrphanManifests(tableId, tableLocation);

    // Log recovery in audit trail
    auditLogService.logAudit(
        "recovery-" + requestId,
        tableId,
        null,
        "manifest-recovery-handler",
        null,
        ManifestStoreAuditLogService.OperationType.RECOVERY,
        ManifestStoreAuditLogService.ResultType.SUCCESS,
        "COMMIT_FAILURE",
        "N/A",
        "Recovery completed: staging cleaned="
            + stagingCleanup.getCleanedCount()
            + ", orphans cleaned="
            + orphanCleanup.getCleanedCount());

    return RecoveryResult.success(tableId, requestId, stagingCleanup, orphanCleanup);
  }

  /**
   * Extract version number from manifest file name. Expected format: {version}.manifest (e.g.,
   * "1.manifest", "2.manifest")
   *
   * @param fileName The manifest file name
   * @return The version number, or null if cannot parse
   */
  private Long extractVersionFromFileName(String fileName) {
    if (StringUtils.isBlank(fileName)) {
      return null;
    }

    String nameWithoutExtension = fileName.replace(MANIFEST_EXTENSION, "");
    try {
      return Long.parseLong(nameWithoutExtension);
    } catch (NumberFormatException e) {
      LOG.warn("Cannot parse version from file name: {}", fileName);
      return null;
    }
  }

  /** Result of cleanup operations. */
  public static class CleanupResult {
    private final String tableId;
    private final boolean success;
    private final int cleanedCount;
    private final List<String> cleanedPaths;
    private final String errorMessage;

    private CleanupResult(
        String tableId,
        boolean success,
        int cleanedCount,
        List<String> cleanedPaths,
        String errorMessage) {
      this.tableId = tableId;
      this.success = success;
      this.cleanedCount = cleanedCount;
      this.cleanedPaths = cleanedPaths;
      this.errorMessage = errorMessage;
    }

    public static CleanupResult noOrphans(String tableId) {
      return new CleanupResult(tableId, true, 0, java.util.Collections.emptyList(), null);
    }

    public static CleanupResult success(String tableId, int count, List<String> paths) {
      return new CleanupResult(tableId, true, count, paths, null);
    }

    public static CleanupResult failed(String tableId, String error) {
      return new CleanupResult(tableId, false, 0, java.util.Collections.emptyList(), error);
    }

    public String getTableId() {
      return tableId;
    }

    public boolean isSuccess() {
      return success;
    }

    public int getCleanedCount() {
      return cleanedCount;
    }

    public List<String> getCleanedPaths() {
      return cleanedPaths;
    }

    public String getErrorMessage() {
      return errorMessage;
    }

    @Override
    public String toString() {
      return String.format(
          "CleanupResult{tableId=%s, success=%s, cleanedCount=%d}", tableId, success, cleanedCount);
    }
  }

  /** Result of consistency verification. */
  public static class VerificationResult {
    private final String tableId;
    private final boolean consistent;
    private final int verifiedCount;
    private final List<ConsistencyIssue> issues;
    private final String errorMessage;

    private VerificationResult(
        String tableId,
        boolean consistent,
        int verifiedCount,
        List<ConsistencyIssue> issues,
        String errorMessage) {
      this.tableId = tableId;
      this.consistent = consistent;
      this.verifiedCount = verifiedCount;
      this.issues = issues;
      this.errorMessage = errorMessage;
    }

    public static VerificationResult noManifests(String tableId) {
      return new VerificationResult(tableId, true, 0, java.util.Collections.emptyList(), null);
    }

    public static VerificationResult consistent(String tableId, int count) {
      return new VerificationResult(tableId, true, count, java.util.Collections.emptyList(), null);
    }

    public static VerificationResult inconsistent(
        String tableId, int verifiedCount, List<ConsistencyIssue> issues) {
      return new VerificationResult(tableId, false, verifiedCount, issues, null);
    }

    public static VerificationResult failed(String tableId, String error) {
      return new VerificationResult(tableId, false, 0, java.util.Collections.emptyList(), error);
    }

    public String getTableId() {
      return tableId;
    }

    public boolean isConsistent() {
      return consistent;
    }

    public int getVerifiedCount() {
      return verifiedCount;
    }

    public List<ConsistencyIssue> getIssues() {
      return issues;
    }

    public String getErrorMessage() {
      return errorMessage;
    }

    @Override
    public String toString() {
      return String.format(
          "VerificationResult{tableId=%s, consistent=%s, verifiedCount=%d, issueCount=%d}",
          tableId, consistent, verifiedCount, issues.size());
    }
  }

  /** Consistency issue found during verification. */
  public static class ConsistencyIssue {
    private final String tableId;
    private final Long version;
    private final IssueType type;
    private final String details;

    private ConsistencyIssue(String tableId, Long version, IssueType type, String details) {
      this.tableId = tableId;
      this.version = version;
      this.type = type;
      this.details = details;
    }

    public static ConsistencyIssue missingManifestFile(
        String tableId, Long version, String manifestPath) {
      return new ConsistencyIssue(tableId, version, IssueType.MISSING_MANIFEST_FILE, manifestPath);
    }

    public static ConsistencyIssue unregisteredManifest(
        String tableId, Long version, String manifestPath) {
      return new ConsistencyIssue(tableId, version, IssueType.UNREGISTERED_MANIFEST, manifestPath);
    }

    public static ConsistencyIssue sizeMismatch(
        String tableId, Long version, Long expected, Long actual) {
      return new ConsistencyIssue(
          tableId,
          version,
          IssueType.SIZE_MISMATCH,
          "Expected: " + expected + ", Actual: " + actual);
    }

    public static ConsistencyIssue verifyError(String tableId, Long version, String error) {
      return new ConsistencyIssue(tableId, version, IssueType.VERIFY_ERROR, error);
    }

    public String getTableId() {
      return tableId;
    }

    public Long getVersion() {
      return version;
    }

    public IssueType getType() {
      return type;
    }

    public String getDetails() {
      return details;
    }

    @Override
    public String toString() {
      return String.format(
          "ConsistencyIssue{tableId=%s, version=%s, type=%s, details=%s}",
          tableId, version, type, details);
    }
  }

  /** Types of consistency issues. */
  public enum IssueType {
    MISSING_MANIFEST_FILE,
    UNREGISTERED_MANIFEST,
    SIZE_MISMATCH,
    VERIFY_ERROR
  }

  /** Result of recovery operation. */
  public static class RecoveryResult {
    private final String tableId;
    private final String requestId;
    private final boolean success;
    private final CleanupResult stagingCleanup;
    private final CleanupResult orphanCleanup;
    private final String errorMessage;

    private RecoveryResult(
        String tableId,
        String requestId,
        boolean success,
        CleanupResult stagingCleanup,
        CleanupResult orphanCleanup,
        String errorMessage) {
      this.tableId = tableId;
      this.requestId = requestId;
      this.success = success;
      this.stagingCleanup = stagingCleanup;
      this.orphanCleanup = orphanCleanup;
      this.errorMessage = errorMessage;
    }

    public static RecoveryResult success(
        String tableId, String requestId, CleanupResult staging, CleanupResult orphan) {
      return new RecoveryResult(tableId, requestId, true, staging, orphan, null);
    }

    public static RecoveryResult failed(String tableId, String requestId, String error) {
      return new RecoveryResult(tableId, requestId, false, null, null, error);
    }

    public String getTableId() {
      return tableId;
    }

    public String getRequestId() {
      return requestId;
    }

    public boolean isSuccess() {
      return success;
    }

    public CleanupResult getStagingCleanup() {
      return stagingCleanup;
    }

    public CleanupResult getOrphanCleanup() {
      return orphanCleanup;
    }

    public String getErrorMessage() {
      return errorMessage;
    }

    @Override
    public String toString() {
      return String.format(
          "RecoveryResult{tableId=%s, requestId=%s, success=%s}", tableId, requestId, success);
    }
  }
}
