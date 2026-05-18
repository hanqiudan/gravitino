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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.lance.common.service.LanceTableVersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler for recovery and cleanup of Lance table version resources.
 *
 * <p>This handler manages: 1. Orphan manifest cleanup - manifests in _versions directory not
 * registered in version registry 2. Consistency verification - check manifest files match version
 * registry records 3. Unregistered manifest detection - find manifests that need registration
 *
 * <p>Register Pattern recovery scenarios: - Manifest file exists but version not registered: either
 * register or cleanup - Version registered but manifest file missing: inconsistency issue -
 * Concurrent write conflict: orphaned manifest from failed writer
 *
 * <p>Usage:
 *
 * <pre>{@code
 * LanceVersionRecoveryHandler handler = new LanceVersionRecoveryHandler(versionService);
 *
 * // Clean orphan manifests
 * CleanupResult cleanup = handler.cleanupOrphanManifests(tableId, tableLocation);
 *
 * // Verify consistency
 * VerificationResult verify = handler.verifyConsistency(tableId, tableLocation);
 *
 * // Find unregistered versions
 * List<UnregisteredVersion> unregistered = handler.findUnregisteredVersions(tableId, tableLocation);
 * }</pre>
 */
public class LanceVersionRecoveryHandler {

  private static final Logger LOG = LoggerFactory.getLogger(LanceVersionRecoveryHandler.class);

  private static final String VERSIONS_DIR = "_versions";
  private static final String MANIFEST_EXTENSION = ".manifest";

  private final LanceTableVersionService versionService;

  /**
   * Create recovery handler with version service.
   *
   * @param versionService Lance Table Version Service
   */
  public LanceVersionRecoveryHandler(LanceTableVersionService versionService) {
    Preconditions.checkArgument(versionService != null, "Version service is required");
    this.versionService = versionService;
  }

  /**
   * Clean up orphan manifests that exist on disk but not registered.
   *
   * <p>Orphan manifests occur when: - Writer wrote manifest but failed to register version - Writer
   * abandoned write before registration - Concurrent write conflict left orphan manifest
   *
   * @param tableId Table identifier
   * @param tableLocation Lance table location on disk
   * @return Cleanup result with count of orphaned manifests removed
   */
  public CleanupResult cleanupOrphanManifests(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    Path versionsPath = Path.of(tableLocation, VERSIONS_DIR);
    if (!Files.exists(versionsPath)) {
      LOG.debug("No _versions directory exists for table {}", tableId);
      return CleanupResult.noOrphans(tableId);
    }

    int orphanCount = 0;
    List<String> cleanedPaths = new ArrayList<>();

    try (Stream<Path> files = Files.list(versionsPath)) {
      List<Path> manifestFiles =
          files.filter(p -> p.toString().endsWith(MANIFEST_EXTENSION)).collect(Collectors.toList());

      for (Path manifestFile : manifestFiles) {
        String fileName = manifestFile.getFileName().toString();
        Long version = extractVersionFromFileName(fileName);

        if (version == null) {
          LOG.warn("Could not extract version from manifest file: {}", fileName);
          continue;
        }

        // Check if version is registered
        boolean registered = versionService.versionExists(tableId, version);

        if (!registered) {
          // Orphan manifest - not registered
          LOG.info(
              "Found orphan manifest for table {} version {}: {}", tableId, version, manifestFile);

          try {
            Files.delete(manifestFile);
            orphanCount++;
            cleanedPaths.add(manifestFile.toString());
            LOG.info("Deleted orphan manifest: {}", manifestFile);
          } catch (IOException e) {
            LOG.warn("Failed to delete orphan manifest {}: {}", manifestFile, e.getMessage());
          }
        }
      }

    } catch (IOException e) {
      LOG.error("Failed to list manifest files for table {}: {}", tableId, e.getMessage());
      return CleanupResult.error(tableId, e.getMessage());
    }

    LOG.info("Cleanup completed for table {}: {} orphan manifests removed", tableId, orphanCount);
    return CleanupResult.success(tableId, orphanCount, cleanedPaths);
  }

  /**
   * Verify consistency between manifest files and version registry.
   *
   * <p>Checks: - Registered versions have corresponding manifest files - Manifest files have
   * corresponding registered versions - Manifest paths in registry match actual file locations
   *
   * @param tableId Table identifier
   * @param tableLocation Lance table location
   * @return Verification result with consistency issues found
   */
  public VerificationResult verifyConsistency(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    Path versionsPath = Path.of(tableLocation, VERSIONS_DIR);
    List<ConsistencyIssue> issues = new ArrayList<>();

    // Get registered versions
    List<CreateTableVersionResponse> registeredVersions =
        versionService.listVersions(tableId, null, 1000);

    // Check each registered version has manifest file
    for (CreateTableVersionResponse versionInfo : registeredVersions) {
      String manifestPath = versionInfo.getManifestPath();

      if (manifestPath == null || manifestPath.isEmpty()) {
        issues.add(
            new ConsistencyIssue(
                ConsistencyIssue.Type.MISSING_MANIFEST_PATH,
                tableId,
                versionInfo.getVersion(),
                "Version registered but manifest path is null"));
        continue;
      }

      Path manifestFile = Path.of(manifestPath);
      if (!Files.exists(manifestFile)) {
        issues.add(
            new ConsistencyIssue(
                ConsistencyIssue.Type.MISSING_MANIFEST_FILE,
                tableId,
                versionInfo.getVersion(),
                "Manifest file missing: " + manifestPath));
      }
    }

    // Check each manifest file has registered version (orphans)
    if (Files.exists(versionsPath)) {
      try (Stream<Path> files = Files.list(versionsPath)) {
        List<Path> manifestFiles =
            files
                .filter(p -> p.toString().endsWith(MANIFEST_EXTENSION))
                .collect(Collectors.toList());

        for (Path manifestFile : manifestFiles) {
          Long version = extractVersionFromFileName(manifestFile.getFileName().toString());

          if (version == null) {
            continue;
          }

          boolean registered = versionService.versionExists(tableId, version);

          if (!registered) {
            issues.add(
                new ConsistencyIssue(
                    ConsistencyIssue.Type.UNREGISTERED_MANIFEST,
                    tableId,
                    version,
                    "Manifest file exists but version not registered: " + manifestFile));
          }
        }

      } catch (IOException e) {
        issues.add(
            new ConsistencyIssue(
                ConsistencyIssue.Type.VERIFY_ERROR,
                tableId,
                null,
                "Failed to verify manifest files: " + e.getMessage()));
      }
    }

    boolean consistent = issues.isEmpty();
    LOG.info("Consistency verification for table {}: {} issues found", tableId, issues.size());

    return new VerificationResult(tableId, consistent, issues);
  }

  /**
   * Find unregistered versions that need to be registered.
   *
   * <p>This finds manifest files that exist on disk but are not in the version registry. Useful
   * for: - Recovery after registration failures - Manual version registration - Consistency repair
   *
   * @param tableId Table identifier
   * @param tableLocation Lance table location
   * @return List of unregistered versions with manifest paths
   */
  public List<UnregisteredVersion> findUnregisteredVersions(String tableId, String tableLocation) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(tableLocation), "Table location is required");

    List<UnregisteredVersion> unregistered = new ArrayList<>();

    Path versionsPath = Path.of(tableLocation, VERSIONS_DIR);
    if (!Files.exists(versionsPath)) {
      LOG.debug("No _versions directory exists for table {}", tableId);
      return unregistered;
    }

    try (Stream<Path> files = Files.list(versionsPath)) {
      List<Path> manifestFiles =
          files.filter(p -> p.toString().endsWith(MANIFEST_EXTENSION)).collect(Collectors.toList());

      for (Path manifestFile : manifestFiles) {
        String fileName = manifestFile.getFileName().toString();
        Long version = extractVersionFromFileName(fileName);

        if (version == null) {
          continue;
        }

        boolean registered = versionService.versionExists(tableId, version);

        if (!registered) {
          unregistered.add(
              new UnregisteredVersion(
                  tableId, version, manifestFile.toString(), Files.size(manifestFile)));
        }
      }

    } catch (IOException e) {
      LOG.error("Failed to find unregistered versions for table {}: {}", tableId, e.getMessage());
    }

    LOG.info("Found {} unregistered versions for table {}", unregistered.size(), tableId);
    return unregistered;
  }

  // ========== Helper Methods ==========

  /**
   * Extract version number from manifest file name.
   *
   * <p>Expected format: "{version}.manifest" (e.g., "11.manifest")
   *
   * @param fileName Manifest file name
   * @return Version number, or null if cannot parse
   */
  private Long extractVersionFromFileName(String fileName) {
    if (fileName == null || !fileName.endsWith(MANIFEST_EXTENSION)) {
      return null;
    }

    try {
      String versionStr = fileName.substring(0, fileName.length() - MANIFEST_EXTENSION.length());
      return Long.parseLong(versionStr);
    } catch (NumberFormatException e) {
      LOG.warn("Could not parse version from manifest file name: {}", fileName);
      return null;
    }
  }

  // ========== Result Classes ==========

  /** Result of orphan manifest cleanup. */
  public static class CleanupResult {
    private final String tableId;
    private final boolean success;
    private final int orphanCount;
    private final List<String> cleanedPaths;
    private final String errorMessage;

    private CleanupResult(
        String tableId,
        boolean success,
        int orphanCount,
        List<String> cleanedPaths,
        String errorMessage) {
      this.tableId = tableId;
      this.success = success;
      this.orphanCount = orphanCount;
      this.cleanedPaths = cleanedPaths;
      this.errorMessage = errorMessage;
    }

    public static CleanupResult noOrphans(String tableId) {
      return new CleanupResult(tableId, true, 0, new ArrayList<>(), null);
    }

    public static CleanupResult success(
        String tableId, int orphanCount, List<String> cleanedPaths) {
      return new CleanupResult(tableId, true, orphanCount, cleanedPaths, null);
    }

    public static CleanupResult error(String tableId, String errorMessage) {
      return new CleanupResult(tableId, false, 0, new ArrayList<>(), errorMessage);
    }

    public String getTableId() {
      return tableId;
    }

    public boolean isSuccess() {
      return success;
    }

    public int getOrphanCount() {
      return orphanCount;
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
          "CleanupResult{tableId=%s, success=%s, orphanCount=%d}", tableId, success, orphanCount);
    }
  }

  /** Result of consistency verification. */
  public static class VerificationResult {
    private final String tableId;
    private final boolean consistent;
    private final List<ConsistencyIssue> issues;

    private VerificationResult(String tableId, boolean consistent, List<ConsistencyIssue> issues) {
      this.tableId = tableId;
      this.consistent = consistent;
      this.issues = issues;
    }

    public String getTableId() {
      return tableId;
    }

    public boolean isConsistent() {
      return consistent;
    }

    public List<ConsistencyIssue> getIssues() {
      return issues;
    }

    public int getIssueCount() {
      return issues.size();
    }

    @Override
    public String toString() {
      return String.format(
          "VerificationResult{tableId=%s, consistent=%s, issues=%d}",
          tableId, consistent, issues.size());
    }
  }

  /** Consistency issue found during verification. */
  public static class ConsistencyIssue {
    public enum Type {
      MISSING_MANIFEST_FILE,
      MISSING_MANIFEST_PATH,
      UNREGISTERED_MANIFEST,
      SIZE_MISMATCH,
      VERIFY_ERROR
    }

    private final Type type;
    private final String tableId;
    private final Long version;
    private final String message;

    public ConsistencyIssue(Type type, String tableId, Long version, String message) {
      this.type = type;
      this.tableId = tableId;
      this.version = version;
      this.message = message;
    }

    public Type getType() {
      return type;
    }

    public String getTableId() {
      return tableId;
    }

    public Long getVersion() {
      return version;
    }

    public String getMessage() {
      return message;
    }

    @Override
    public String toString() {
      return String.format(
          "ConsistencyIssue{type=%s, tableId=%s, version=%s, message=%s}",
          type, tableId, version, message);
    }
  }

  /** Unregistered version with manifest path. */
  public static class UnregisteredVersion {
    private final String tableId;
    private final long version;
    private final String manifestPath;
    private final long manifestSize;

    public UnregisteredVersion(
        String tableId, long version, String manifestPath, long manifestSize) {
      this.tableId = tableId;
      this.version = version;
      this.manifestPath = manifestPath;
      this.manifestSize = manifestSize;
    }

    public String getTableId() {
      return tableId;
    }

    public long getVersion() {
      return version;
    }

    public String getManifestPath() {
      return manifestPath;
    }

    public long getManifestSize() {
      return manifestSize;
    }

    @Override
    public String toString() {
      return String.format(
          "UnregisteredVersion{tableId=%s, version=%d, path=%s, size=%d}",
          tableId, version, manifestPath, manifestSize);
    }
  }
}
