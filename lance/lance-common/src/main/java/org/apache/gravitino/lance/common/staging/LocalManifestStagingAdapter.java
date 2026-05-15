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

import com.google.common.base.Preconditions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;

/**
 * Local filesystem implementation of ManifestStagingAdapter. This handles manifest staging on local
 * filesystem storage, suitable for development and testing environments.
 */
public class LocalManifestStagingAdapter implements ManifestStagingAdapter {

  private String baseStagingDir;
  private String baseFinalDir;
  private String storageType;

  public LocalManifestStagingAdapter() {
    this.storageType = "local";
  }

  public LocalManifestStagingAdapter(String baseStagingDir, String baseFinalDir) {
    this.baseStagingDir = baseStagingDir;
    this.baseFinalDir = baseFinalDir;
    this.storageType = "local";
  }

  @Override
  public String stageManifest(
      String tableId, Long version, byte[] manifestContent, String namingScheme) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    Preconditions.checkArgument(
        manifestContent != null && manifestContent.length > 0, "Manifest content is required");

    String stagingPath = getStagingPath(tableId, version, namingScheme);

    try {
      // Create staging directory if needed
      Path stagingDirPath = Paths.get(stagingPath).getParent();
      Files.createDirectories(stagingDirPath);

      // Write manifest content to staging path
      Path manifestPath = Paths.get(stagingPath);
      Files.write(manifestPath, manifestContent);

      return stagingPath;
    } catch (IOException e) {
      throw new ManifestStagingException(
          "Failed to stage manifest: " + e.getMessage(),
          tableId,
          version,
          stagingPath,
          ManifestStagingException.OperationType.STAGE,
          e);
    }
  }

  @Override
  public String stageManifestFromFile(
      String tableId, Long version, String sourcePath, String namingScheme) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");
    Preconditions.checkArgument(StringUtils.isNotBlank(sourcePath), "Source path is required");

    String stagingPath = getStagingPath(tableId, version, namingScheme);

    try {
      // Create staging directory if needed
      Path stagingDirPath = Paths.get(stagingPath).getParent();
      Files.createDirectories(stagingDirPath);

      // Copy source file to staging path
      Path source = Paths.get(sourcePath);
      Path staging = Paths.get(stagingPath);
      Files.copy(source, staging, StandardCopyOption.REPLACE_EXISTING);

      return stagingPath;
    } catch (IOException e) {
      throw new ManifestStagingException(
          "Failed to stage manifest from file: " + e.getMessage(),
          tableId,
          version,
          stagingPath,
          ManifestStagingException.OperationType.STAGE_FROM_FILE,
          e);
    }
  }

  @Override
  public String getStagingPath(String tableId, Long version, String namingScheme) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    String manifestFileName =
        StringUtils.isNotBlank(namingScheme)
            ? namingScheme.replace("{version}", String.valueOf(version))
            : version + ".manifest";

    // Create a staging path with a unique suffix to avoid conflicts
    String stagingSuffix = UUID.randomUUID().toString().substring(0, 8);

    return String.format(
        "%s/%s/staging/%s.%s",
        baseStagingDir, sanitizeTableId(tableId), manifestFileName, stagingSuffix);
  }

  @Override
  public String getFinalPath(String tableId, Long version, String namingScheme) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null, "Version must be specified");

    String manifestFileName =
        StringUtils.isNotBlank(namingScheme)
            ? namingScheme.replace("{version}", String.valueOf(version))
            : version + ".manifest";

    return String.format("%s/%s/%s", baseFinalDir, sanitizeTableId(tableId), manifestFileName);
  }

  @Override
  public long validateManifest(String stagingPath) {
    Preconditions.checkArgument(StringUtils.isNotBlank(stagingPath), "Staging path is required");

    try {
      Path path = Paths.get(stagingPath);
      if (!Files.exists(path)) {
        throw new ManifestStagingException(
            "Staged manifest does not exist",
            null,
            null,
            stagingPath,
            ManifestStagingException.OperationType.VALIDATE);
      }

      long size = Files.size(path);
      if (size == 0) {
        throw new ManifestStagingException(
            "Staged manifest is empty",
            null,
            null,
            stagingPath,
            ManifestStagingException.OperationType.VALIDATE);
      }

      return size;
    } catch (IOException e) {
      throw new ManifestStagingException(
          "Failed to validate manifest: " + e.getMessage(),
          null,
          null,
          stagingPath,
          ManifestStagingException.OperationType.VALIDATE,
          e);
    }
  }

  @Override
  public String calculateETag(String stagingPath) {
    Preconditions.checkArgument(StringUtils.isNotBlank(stagingPath), "Staging path is required");

    try {
      Path path = Paths.get(stagingPath);
      byte[] content = Files.readAllBytes(path);

      MessageDigest md5 = MessageDigest.getInstance("MD5");
      byte[] digest = md5.digest(content);

      // Convert to hex string
      StringBuilder sb = new StringBuilder();
      for (byte b : digest) {
        sb.append(String.format("%02x", b));
      }

      return sb.toString();
    } catch (Exception e) {
      throw new ManifestStagingException(
          "Failed to calculate ETag: " + e.getMessage(),
          null,
          null,
          stagingPath,
          ManifestStagingException.OperationType.CALCULATE_ETAG,
          e);
    }
  }

  @Override
  public void commitManifest(String stagingPath, String finalPath) {
    Preconditions.checkArgument(StringUtils.isNotBlank(stagingPath), "Staging path is required");
    Preconditions.checkArgument(StringUtils.isNotBlank(finalPath), "Final path is required");

    try {
      // Create final directory if needed
      Path finalDirPath = Paths.get(finalPath).getParent();
      Files.createDirectories(finalDirPath);

      // Move staged manifest to final location
      Path staging = Paths.get(stagingPath);
      Path finalDestination = Paths.get(finalPath);
      Files.move(staging, finalDestination, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new ManifestStagingException(
          "Failed to commit manifest: " + e.getMessage(),
          null,
          null,
          stagingPath,
          ManifestStagingException.OperationType.COMMIT,
          e);
    }
  }

  @Override
  public void abortManifest(String stagingPath) {
    Preconditions.checkArgument(StringUtils.isNotBlank(stagingPath), "Staging path is required");

    try {
      Path path = Paths.get(stagingPath);
      if (Files.exists(path)) {
        Files.delete(path);
      }

      // Also try to clean up empty parent directories
      Path parent = path.getParent();
      if (Files.isDirectory(parent) && isDirectoryEmpty(parent)) {
        Files.delete(parent);
      }
    } catch (IOException e) {
      throw new ManifestStagingException(
          "Failed to abort manifest: " + e.getMessage(),
          null,
          null,
          stagingPath,
          ManifestStagingException.OperationType.ABORT,
          e);
    }
  }

  @Override
  public boolean stagedManifestExists(String tableId, Long version) {
    Preconditions.checkArgument(StringUtils.isNotBlank(tableId), "Table ID is required");
    Preconditions.checkArgument(version != null && version > 0, "Version must be positive");

    String stagingDir = String.format("%s/%s/staging", baseStagingDir, sanitizeTableId(tableId));

    try {
      Path dir = Paths.get(stagingDir);
      if (!Files.exists(dir) || !Files.isDirectory(dir)) {
        return false;
      }

      // Check if any file matching the version pattern exists
      String versionPrefix = version + ".manifest";
      try (java.util.stream.Stream<Path> stream = Files.list(dir)) {
        return stream.anyMatch(p -> p.getFileName().toString().startsWith(versionPrefix));
      }
    } catch (IOException e) {
      return false;
    }
  }

  @Override
  public String getBaseStagingDirectory() {
    return baseStagingDir;
  }

  @Override
  public String getBaseFinalDirectory() {
    return baseFinalDir;
  }

  @Override
  public void configure(String baseStagingDir, String baseFinalDir, String storageType) {
    Preconditions.checkArgument(
        StringUtils.isNotBlank(baseStagingDir), "Base staging directory is required");
    Preconditions.checkArgument(
        StringUtils.isNotBlank(baseFinalDir), "Base final directory is required");

    this.baseStagingDir = baseStagingDir;
    this.baseFinalDir = baseFinalDir;
    this.storageType = StringUtils.isNotBlank(storageType) ? storageType : "local";
  }

  @Override
  public String getStorageType() {
    return storageType;
  }

  private String sanitizeTableId(String tableId) {
    // Replace namespace separators with path separators
    return tableId.replace("$", "/").replace(".", "/");
  }

  private boolean isDirectoryEmpty(Path directory) throws IOException {
    try (java.util.stream.Stream<Path> stream = Files.list(directory)) {
      return !stream.findFirst().isPresent();
    }
  }
}
