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
package org.apache.gravitino.lance.common.integration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.gravitino.lance.common.client.LanceTableVersionClient;
import org.apache.gravitino.lance.common.model.CreateTableVersionRequest;
import org.apache.gravitino.lance.common.model.CreateTableVersionResponse;
import org.apache.gravitino.lance.common.utils.LanceConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adapter for registering Lance table versions with Gravitino after writes.
 *
 * <p>This adapter bridges Lance SDK writes with the Gravitino version registry.
 * After Lance SDK completes a write operation, this adapter registers the version
 * with Gravitino to make it visible to readers.
 *
 * <p>Key design principles:
 * - Non-blocking: Registration failure does not prevent the Lance write from succeeding
 * - Idempotent: Uses idempotencyKey for safe retries
 * - Optional: Can be disabled via configuration
 *
 * <p>Usage:
 *
 * <pre>{@code
 * LanceVersionRegistrationAdapter adapter = new LanceVersionRegistrationAdapter(gravitinoUri);
 *
 * // After Lance SDK write completes
 * adapter.registerVersion(
 *     "catalog.schema.table",
 *     tableLocation,
 *     lanceVersion,
 *     operationType,
 *     jobId,
 *     tableProperties);
 *
 * // Check if enabled
 * if (adapter.isEnabled()) {
 *     adapter.registerVersion(...);
 * }
 * }</pre>
 */
public class LanceVersionRegistrationAdapter {

  private static final Logger LOG = LoggerFactory.getLogger(LanceVersionRegistrationAdapter.class);

  private static final String VERSIONS_DIR = "_versions";
  private static final String MANIFEST_EXTENSION = ".manifest";

  private final LanceTableVersionClient client;
  private final boolean enabled;
  private final String createdBy;

  /**
   * Create an adapter with the specified Gravitino Lance REST Server URI.
   *
   * @param gravitinoUri Gravitino Lance REST Server base URL (e.g., "http://localhost:9101")
   */
  public LanceVersionRegistrationAdapter(String gravitinoUri) {
    this(gravitinoUri, true, "lance-connector");
  }

  /**
   * Create an adapter with custom configuration.
   *
   * @param gravitinoUri Gravitino Lance REST Server base URL
   * @param enabled Whether version registration is enabled
   * @param createdBy Identifier for the creator (e.g., "lance-connector", "spark-job-123")
   */
  public LanceVersionRegistrationAdapter(String gravitinoUri, boolean enabled, String createdBy) {
    this.client = new LanceTableVersionClient(gravitinoUri);
    this.enabled = enabled && gravitinoUri != null && !gravitinoUri.isEmpty();
    this.createdBy = createdBy;
    LOG.info("LanceVersionRegistrationAdapter initialized: enabled={}, uri={}", enabled, gravitinoUri);
  }

  /**
   * Check if version registration is enabled.
   *
   * @return true if enabled, false otherwise
   */
  public boolean isEnabled() {
    return enabled;
  }

  /**
   * Register a Lance version after write operation completes.
   *
   * <p>This method is non-blocking: if registration fails, it logs a warning but does not
   * throw an exception. This ensures the Lance write operation itself is not affected.
   *
   * @param tableId Table identifier (catalog.schema.table format)
   * @param tableLocation Table location path
   * @param version Lance SDK generated version number
   * @param operationType Operation type (e.g., "create", "append", "overwrite")
   * @param jobId Job identifier for idempotency (can be null, auto-generated if null)
   * @param tableProperties Table properties containing storage options
   * @return Registration response, or null if registration failed or disabled
   */
  public CreateTableVersionResponse registerVersion(
      String tableId,
      String tableLocation,
      long version,
      String operationType,
      String jobId,
      Map<String, String> tableProperties) {

    if (!enabled) {
      LOG.debug("Version registration is disabled, skipping for table {}", tableId);
      return null;
    }

    if (tableId == null || tableId.isEmpty()) {
      LOG.warn("Table ID is null or empty, skipping version registration");
      return null;
    }

    if (tableLocation == null || tableLocation.isEmpty()) {
      LOG.warn("Table location is null or empty for table {}, skipping version registration", tableId);
      return null;
    }

    if (version <= 0) {
      LOG.warn("Invalid version {} for table {}, skipping version registration", version, tableId);
      return null;
    }

    // Generate idempotency key
    String idempotencyKey = jobId != null ? jobId : UUID.randomUUID().toString();

    // Construct manifest path
    String manifestPath = constructManifestPath(tableLocation, version);

    // Build request
    CreateTableVersionRequest request =
        CreateTableVersionRequest.builder()
            .version(version)
            .manifestPath(manifestPath)
            .manifestSize(getManifestSize(manifestPath))
            .eTag(calculateETag(manifestPath))
            .namingScheme("{version}" + MANIFEST_EXTENSION)
            .metadata(createMetadata(operationType, jobId, tableProperties))
            .idempotencyKey(idempotencyKey)
            .createdBy(createdBy)
            .build();

    try {
      LOG.info(
          "Registering version {} for table {} with manifest path {}",
          version,
          tableId,
          manifestPath);

      CreateTableVersionResponse response = client.createTableVersion(tableId, request);

      if (response != null) {
        LOG.info(
            "Version {} registered successfully for table {}, idempotent={}",
            response.getVersion(),
            tableId,
            response.isIdempotent());
      }

      return response;

    } catch (LanceTableVersionClient.VersionConflictException e) {
      // Version already registered - this is expected for idempotent retries
      LOG.warn(
          "Version {} already registered for table {}: {}",
          version,
          tableId,
          e.getMessage());
      return null;

    } catch (IOException e) {
      // Network or serialization error - log warning, don't throw
      LOG.warn(
          "Failed to register version {} for table {}: {}. "
              + "Lance write succeeded but version may not be visible to readers immediately.",
          version,
          tableId,
          e.getMessage());
      return null;

    } catch (Exception e) {
      // Unexpected error - log error, don't throw
      LOG.error(
          "Unexpected error registering version {} for table {}: {}",
          version,
          tableId,
          e.getMessage(),
          e);
      return null;
    }
  }

  /**
   * Register version with auto-generated idempotency key.
   *
   * @param tableId Table identifier
   * @param tableLocation Table location path
   * @param version Lance SDK generated version number
   * @param operationType Operation type
   * @param tableProperties Table properties
   * @return Registration response, or null if registration failed
   */
  public CreateTableVersionResponse registerVersion(
      String tableId,
      String tableLocation,
      long version,
      String operationType,
      Map<String, String> tableProperties) {

    return registerVersion(tableId, tableLocation, version, operationType, null, tableProperties);
  }

  /**
   * Get the latest registered version for a table.
   *
   * <p>This can be used by writers to check the current state before rebase operations.
   *
   * @param tableId Table identifier
   * @return Latest version response, or null if no versions registered or request failed
   */
  public CreateTableVersionResponse getLatestVersion(String tableId) {
    if (!enabled) {
      return null;
    }

    try {
      return client.getLatestVersion(tableId);
    } catch (IOException e) {
      LOG.warn("Failed to get latest version for table {}: {}", tableId, e.getMessage());
      return null;
    }
  }

  /**
   * Check if a specific version exists for a table.
   *
   * @param tableId Table identifier
   * @param version Version number to check
   * @return true if version exists, false otherwise or if check failed
   */
  public boolean versionExists(String tableId, long version) {
    if (!enabled) {
      return false;
    }

    try {
      return client.versionExists(tableId, version);
    } catch (IOException e) {
      LOG.warn("Failed to check version {} for table {}: {}", version, tableId, e.getMessage());
      return false;
    }
  }

  // ========== Private Helper Methods ==========

  private String constructManifestPath(String tableLocation, long version) {
    // Lance SDK uses _versions/{version}.manifest naming
    Path versionsPath = Paths.get(tableLocation, VERSIONS_DIR);
    return versionsPath.resolve(version + MANIFEST_EXTENSION).toString();
  }

  private Long getManifestSize(String manifestPath) {
    try {
      Path path = Paths.get(manifestPath);
      if (Files.exists(path)) {
        return Files.size(path);
      }
    } catch (IOException e) {
      LOG.debug("Could not get manifest size for {}: {}", manifestPath, e.getMessage());
    }
    // Return null if file doesn't exist or error occurs
    return null;
  }

  private String calculateETag(String manifestPath) {
    try {
      Path path = Paths.get(manifestPath);
      if (Files.exists(path)) {
        // Simple ETag based on file size and last modified time
        long size = Files.size(path);
        long lastModified = Files.getLastModifiedTime(path).toMillis();
        return String.format("%d-%d", size, lastModified);
      }
    } catch (IOException e) {
      LOG.debug("Could not calculate ETag for {}: {}", manifestPath, e.getMessage());
    }
    return null;
  }

  private Map<String, String> createMetadata(
      String operationType, String jobId, Map<String, String> tableProperties) {
    Map<String, String> metadata = new HashMap<>();

    if (operationType != null) {
      metadata.put("operation", operationType);
    }

    if (jobId != null) {
      metadata.put("job_id", jobId);
    }

    metadata.put("engine", "lance-connector");

    // Extract table version from properties if available
    if (tableProperties != null && tableProperties.containsKey(LanceConstants.LANCE_TABLE_VERSION)) {
      metadata.put("lance_version", tableProperties.get(LanceConstants.LANCE_TABLE_VERSION));
    }

    return metadata;
  }
}