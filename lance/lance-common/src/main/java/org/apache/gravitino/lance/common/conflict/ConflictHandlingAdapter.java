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
package org.apache.gravitino.lance.common.conflict;

import com.google.common.base.Preconditions;
import org.apache.commons.lang3.StringUtils;
import org.apache.gravitino.lance.common.exception.ManifestStoreVersionConflictException;
import org.apache.gravitino.lance.common.po.ManifestStoreTableVersionPO;
import org.apache.gravitino.lance.common.service.ManifestStoreTableVersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adapter for handling version conflicts during table version registration. This provides
 * strategies for detecting and resolving conflicts when concurrent writers attempt to register the
 * same version.
 *
 * <p>Conflict resolution strategies: 1. FAIL_FAST - Immediately throw exception on conflict
 * (default) 2. RETRY - Retry with incremented version number 3. OVERWRITE - Force overwrite
 * existing version (requires authorization) 4. WAIT_AND_RETRY - Wait for specified duration then
 * retry
 */
public class ConflictHandlingAdapter {

  private static final Logger LOG = LoggerFactory.getLogger(ConflictHandlingAdapter.class);

  private final ManifestStoreTableVersionService versionService;
  private final ConflictResolutionStrategy defaultStrategy;
  private final int maxRetries;
  private final long retryDelayMs;

  public ConflictHandlingAdapter(ManifestStoreTableVersionService versionService) {
    this(versionService, ConflictResolutionStrategy.FAIL_FAST, 3, 1000);
  }

  public ConflictHandlingAdapter(
      ManifestStoreTableVersionService versionService,
      ConflictResolutionStrategy defaultStrategy,
      int maxRetries,
      long retryDelayMs) {
    Preconditions.checkArgument(versionService != null, "Version service is required");
    Preconditions.checkArgument(maxRetries >= 0, "Max retries must be non-negative");
    Preconditions.checkArgument(retryDelayMs >= 0, "Retry delay must be non-negative");

    this.versionService = versionService;
    this.defaultStrategy = defaultStrategy;
    this.maxRetries = maxRetries;
    this.retryDelayMs = retryDelayMs;
  }

  /**
   * Check for version conflict and return conflict info if exists.
   *
   * @param tableId the table identifier
   * @param proposedVersion the version being proposed
   * @return conflict info if conflict exists, null otherwise
   */
  public ConflictInfo checkConflict(String tableId, Long proposedVersion) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(
        proposedVersion != null && proposedVersion > 0, "Version must be positive");

    ManifestStoreTableVersionPO existingVersion =
        versionService.getVersion(tableId, proposedVersion);
    if (existingVersion != null) {
      ManifestStoreTableVersionPO latestVersion = versionService.getLatestVersion(tableId);
      return new ConflictInfo(
          tableId,
          proposedVersion,
          existingVersion.getVersion(),
          latestVersion != null ? latestVersion.getVersion() : proposedVersion,
          existingVersion.getManifestPath(),
          existingVersion.getETag(),
          existingVersion.getRequestId(),
          existingVersion.getCreatedAt());
    }

    // Also check if proposed version is less than latest
    ManifestStoreTableVersionPO latestVersion = versionService.getLatestVersion(tableId);
    if (latestVersion != null && proposedVersion <= latestVersion.getVersion()) {
      return new ConflictInfo(
          tableId,
          proposedVersion,
          latestVersion.getVersion(),
          latestVersion.getVersion(),
          latestVersion.getManifestPath(),
          latestVersion.getETag(),
          latestVersion.getRequestId(),
          latestVersion.getCreatedAt());
    }

    return null;
  }

  /**
   * Resolve a version conflict using the specified strategy.
   *
   * @param conflictInfo the conflict information
   * @param strategy the resolution strategy to use
   * @return the resolved version to use, or throws exception for FAIL_FAST
   * @throws ManifestStoreVersionConflictException for FAIL_FAST strategy
   */
  public ResolvedVersion resolveConflict(
      ConflictInfo conflictInfo, ConflictResolutionStrategy strategy) {
    Preconditions.checkArgument(conflictInfo != null, "Conflict info is required");

    LOG.warn(
        "Version conflict detected for table {}: proposed={}, existing={}",
        conflictInfo.getTableId(),
        conflictInfo.getProposedVersion(),
        conflictInfo.getExistingVersion());

    switch (strategy) {
      case FAIL_FAST:
        throw new ManifestStoreVersionConflictException(
            "Version conflict detected",
            conflictInfo.getTableId(),
            conflictInfo.getProposedVersion(),
            conflictInfo.getExistingVersion());

      case RETRY:
        return resolveWithRetry(conflictInfo);

      case OVERWRITE:
        return resolveWithOverwrite(conflictInfo);

      case WAIT_AND_RETRY:
        return resolveWithWaitAndRetry(conflictInfo);

      default:
        throw new IllegalArgumentException("Unknown conflict resolution strategy: " + strategy);
    }
  }

  /**
   * Resolve conflict using the default strategy.
   *
   * @param conflictInfo the conflict information
   * @return the resolved version
   */
  public ResolvedVersion resolveConflict(ConflictInfo conflictInfo) {
    return resolveConflict(conflictInfo, defaultStrategy);
  }

  /**
   * Get the next safe version for a table (highest existing + 1).
   *
   * @param tableId the table identifier
   * @return the next safe version to use
   */
  public Long getNextSafeVersion(String tableId) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");

    ManifestStoreTableVersionPO latestVersion = versionService.getLatestVersion(tableId);
    if (latestVersion == null) {
      return 1L;
    }
    return latestVersion.getVersion() + 1;
  }

  /**
   * Check if a version can be safely registered.
   *
   * @param tableId the table identifier
   * @param version the version to check
   * @return true if safe, false if conflict would occur
   */
  public boolean isVersionSafe(String tableId, Long version) {
    return checkConflict(tableId, version) == null;
  }

  private ResolvedVersion resolveWithRetry(ConflictInfo conflictInfo) {
    Long nextVersion = getNextSafeVersion(conflictInfo.getTableId());
    LOG.info(
        "Retrying with next safe version {} for table {}", nextVersion, conflictInfo.getTableId());
    return new ResolvedVersion(
        conflictInfo.getTableId(),
        nextVersion,
        ConflictResolutionStrategy.RETRY,
        "Retried with incremented version");
  }

  private ResolvedVersion resolveWithOverwrite(ConflictInfo conflictInfo) {
    LOG.warn(
        "Overwriting existing version {} for table {} - this may cause data inconsistency",
        conflictInfo.getExistingVersion(),
        conflictInfo.getTableId());
    return new ResolvedVersion(
        conflictInfo.getTableId(),
        conflictInfo.getProposedVersion(),
        ConflictResolutionStrategy.OVERWRITE,
        "Force overwriting existing version");
  }

  private ResolvedVersion resolveWithWaitAndRetry(ConflictInfo conflictInfo) {
    // Try multiple retries with delays
    for (int attempt = 0; attempt < maxRetries; attempt++) {
      try {
        Thread.sleep(retryDelayMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new ManifestStoreVersionConflictException(
            "Interrupted during conflict resolution wait",
            conflictInfo.getTableId(),
            conflictInfo.getProposedVersion(),
            conflictInfo.getExistingVersion(),
            e);
      }

      // Re-check after wait
      ConflictInfo newConflict =
          checkConflict(conflictInfo.getTableId(), conflictInfo.getProposedVersion());
      if (newConflict == null) {
        LOG.info(
            "Conflict resolved after {} retries for table {}",
            attempt + 1,
            conflictInfo.getTableId());
        return new ResolvedVersion(
            conflictInfo.getTableId(),
            conflictInfo.getProposedVersion(),
            ConflictResolutionStrategy.WAIT_AND_RETRY,
            "Conflict resolved after " + (attempt + 1) + " retries");
      }
    }

    // Still conflict after retries, use next safe version
    Long nextVersion = getNextSafeVersion(conflictInfo.getTableId());
    LOG.warn(
        "Conflict still exists after {} retries for table {}, using next safe version {}",
        maxRetries,
        conflictInfo.getTableId(),
        nextVersion);
    return new ResolvedVersion(
        conflictInfo.getTableId(),
        nextVersion,
        ConflictResolutionStrategy.WAIT_AND_RETRY,
        "Used next safe version after " + maxRetries + " retries");
  }

  /** Conflict resolution strategies. */
  public enum ConflictResolutionStrategy {
    /** Immediately fail on conflict. */
    FAIL_FAST,
    /** Retry with next safe version. */
    RETRY,
    /** Force overwrite existing version. */
    OVERWRITE,
    /** Wait and retry multiple times. */
    WAIT_AND_RETRY;
  }

  /** Information about a detected version conflict. */
  public static class ConflictInfo {
    private final String tableId;
    private final Long proposedVersion;
    private final Long existingVersion;
    private final Long latestVersion;
    private final String existingManifestPath;
    private final String existingETag;
    private final String existingRequestId;
    private final Long existingCreatedAt;

    public ConflictInfo(
        String tableId,
        Long proposedVersion,
        Long existingVersion,
        Long latestVersion,
        String existingManifestPath,
        String existingETag,
        String existingRequestId,
        Long existingCreatedAt) {
      this.tableId = tableId;
      this.proposedVersion = proposedVersion;
      this.existingVersion = existingVersion;
      this.latestVersion = latestVersion;
      this.existingManifestPath = existingManifestPath;
      this.existingETag = existingETag;
      this.existingRequestId = existingRequestId;
      this.existingCreatedAt = existingCreatedAt;
    }

    public String getTableId() {
      return tableId;
    }

    public Long getProposedVersion() {
      return proposedVersion;
    }

    public Long getExistingVersion() {
      return existingVersion;
    }

    public Long getLatestVersion() {
      return latestVersion;
    }

    public String getExistingManifestPath() {
      return existingManifestPath;
    }

    public String getExistingETag() {
      return existingETag;
    }

    public String getExistingRequestId() {
      return existingRequestId;
    }

    public Long getExistingCreatedAt() {
      return existingCreatedAt;
    }
  }

  /** Result of conflict resolution. */
  public static class ResolvedVersion {
    private final String tableId;
    private final Long version;
    private final ConflictResolutionStrategy strategyUsed;
    private final String resolutionDetails;

    public ResolvedVersion(
        String tableId,
        Long version,
        ConflictResolutionStrategy strategyUsed,
        String resolutionDetails) {
      this.tableId = tableId;
      this.version = version;
      this.strategyUsed = strategyUsed;
      this.resolutionDetails = resolutionDetails;
    }

    public String getTableId() {
      return tableId;
    }

    public Long getVersion() {
      return version;
    }

    public ConflictResolutionStrategy getStrategyUsed() {
      return strategyUsed;
    }

    public String getResolutionDetails() {
      return resolutionDetails;
    }
  }
}
