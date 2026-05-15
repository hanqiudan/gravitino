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
package org.apache.gravitino.lance.common.staging;

/**
 * Interface for staging candidate manifests before registration. This adapter handles the
 * Lance-side staging path for manifests before they are registered with Gravitino.
 */
public interface ManifestStagingAdapter {

  /**
   * Stage a candidate manifest file.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param manifestContent the manifest content bytes
   * @param namingScheme the naming scheme for the manifest file
   * @return the staged manifest path
   * @throws ManifestStagingException if staging fails
   */
  String stageManifest(String tableId, Long version, byte[] manifestContent, String namingScheme);

  /**
   * Stage a candidate manifest from an existing file.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param sourcePath the source manifest file path
   * @param namingScheme the naming scheme for the manifest file
   * @return the staged manifest path
   * @throws ManifestStagingException if staging fails
   */
  String stageManifestFromFile(
      String tableId, Long version, String sourcePath, String namingScheme);

  /**
   * Get the staging path for a manifest.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param namingScheme the naming scheme
   * @return the staging path
   */
  String getStagingPath(String tableId, Long version, String namingScheme);

  /**
   * Get the final manifest path after registration.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @param namingScheme the naming scheme
   * @return the final manifest path
   */
  String getFinalPath(String tableId, Long version, String namingScheme);

  /**
   * Validate a staged manifest.
   *
   * @param stagingPath the staged manifest path
   * @return the manifest size in bytes
   * @throws ManifestStagingException if validation fails
   */
  long validateManifest(String stagingPath);

  /**
   * Calculate ETag for a staged manifest.
   *
   * @param stagingPath the staged manifest path
   * @return the ETag string
   * @throws ManifestStagingException if calculation fails
   */
  String calculateETag(String stagingPath);

  /**
   * Commit a staged manifest to its final location.
   *
   * @param stagingPath the staged manifest path
   * @param finalPath the final manifest path
   * @throws ManifestStagingException if commit fails
   */
  void commitManifest(String stagingPath, String finalPath);

  /**
   * Abort a staged manifest (cleanup after registration failure).
   *
   * @param stagingPath the staged manifest path
   * @throws ManifestStagingException if abort fails
   */
  void abortManifest(String stagingPath);

  /**
   * Check if a staged manifest exists.
   *
   * @param tableId the table identifier
   * @param version the version number
   * @return true if staged manifest exists, false otherwise
   */
  boolean stagedManifestExists(String tableId, Long version);

  /**
   * Get the base staging directory for the ManifestStore.
   *
   * @return the base staging directory path
   */
  String getBaseStagingDirectory();

  /**
   * Get the base final directory for the ManifestStore.
   *
   * @return the base final directory path
   */
  String getBaseFinalDirectory();

  /**
   * Configure the staging adapter.
   *
   * @param baseStagingDir the base staging directory
   * @param baseFinalDir the base final directory
   * @param storageType the storage type (s3, local, hdfs, etc.)
   */
  void configure(String baseStagingDir, String baseFinalDir, String storageType);

  /**
   * Get the storage type.
   *
   * @return the storage type string
   */
  String getStorageType();
}
