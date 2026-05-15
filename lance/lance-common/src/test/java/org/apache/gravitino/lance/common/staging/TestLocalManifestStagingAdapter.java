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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unit tests for LocalManifestStagingAdapter. */
class TestLocalManifestStagingAdapter {

  @TempDir Path tempDir;

  private LocalManifestStagingAdapter adapter;
  private Path stagingBase;
  private Path finalBase;

  @BeforeEach
  void setUp() throws IOException {
    stagingBase = tempDir.resolve("staging");
    finalBase = tempDir.resolve("final");
    Files.createDirectories(stagingBase);
    Files.createDirectories(finalBase);

    adapter = new LocalManifestStagingAdapter(stagingBase.toString(), finalBase.toString());
  }

  @Test
  void testStageManifest() throws IOException {
    String tableId = "test_namespace/test_table";
    Long version = 1L;
    byte[] content = "test manifest content".getBytes(StandardCharsets.UTF_8);
    String namingScheme = "{version}.manifest";

    String stagingPath = adapter.stageManifest(tableId, version, content, namingScheme);

    Assertions.assertNotNull(stagingPath);
    Assertions.assertTrue(stagingPath.contains("staging"));
    Assertions.assertTrue(Files.exists(Path.of(stagingPath)));

    byte[] stagedContent = Files.readAllBytes(Path.of(stagingPath));
    Assertions.assertArrayEquals(content, stagedContent);
  }

  @Test
  void testStageManifestFromFile() throws IOException {
    String tableId = "test_namespace/test_table";
    Long version = 2L;
    String namingScheme = "{version}.manifest";

    // Create source file
    Path sourceFile = tempDir.resolve("source.manifest");
    Files.write(sourceFile, "source manifest content".getBytes(StandardCharsets.UTF_8));

    String stagingPath =
        adapter.stageManifestFromFile(tableId, version, sourceFile.toString(), namingScheme);

    Assertions.assertNotNull(stagingPath);
    Assertions.assertTrue(Files.exists(Path.of(stagingPath)));

    byte[] stagedContent = Files.readAllBytes(Path.of(stagingPath));
    Assertions.assertEquals(
        "source manifest content", new String(stagedContent, StandardCharsets.UTF_8));
  }

  @Test
  void testGetStagingPath() {
    String tableId = "namespace$table";
    Long version = 3L;
    String namingScheme = "{version}.manifest";

    String stagingPath = adapter.getStagingPath(tableId, version, namingScheme);

    Assertions.assertNotNull(stagingPath);
    Assertions.assertTrue(stagingPath.contains("staging"));
    Assertions.assertTrue(stagingPath.contains("3.manifest"));
  }

  @Test
  void testGetFinalPath() {
    String tableId = "namespace$table";
    Long version = 4L;
    String namingScheme = "{version}.manifest";

    String finalPath = adapter.getFinalPath(tableId, version, namingScheme);

    Assertions.assertNotNull(finalPath);
    Assertions.assertTrue(finalPath.contains("final"));
    Assertions.assertTrue(finalPath.endsWith("4.manifest"));
  }

  @Test
  void testValidateManifest() throws IOException {
    Path manifestFile = stagingBase.resolve("test.manifest");
    Files.write(manifestFile, "test content".getBytes(StandardCharsets.UTF_8));

    long size = adapter.validateManifest(manifestFile.toString());

    Assertions.assertEquals(12, size);
  }

  @Test
  void testValidateManifest_NotExists() {
    Assertions.assertThrows(
        ManifestStagingException.class, () -> adapter.validateManifest("/nonexistent/path"));
  }

  @Test
  void testValidateManifest_Empty() throws IOException {
    Path manifestFile = stagingBase.resolve("empty.manifest");
    Files.createFile(manifestFile);

    Assertions.assertThrows(
        ManifestStagingException.class, () -> adapter.validateManifest(manifestFile.toString()));
  }

  @Test
  void testCalculateETag() throws IOException {
    Path manifestFile = stagingBase.resolve("etag.manifest");
    Files.write(manifestFile, "content for etag".getBytes(StandardCharsets.UTF_8));

    String eTag = adapter.calculateETag(manifestFile.toString());

    Assertions.assertNotNull(eTag);
    Assertions.assertEquals(32, eTag.length()); // MD5 hex length
  }

  @Test
  void testCommitManifest() throws IOException {
    Path stagingFile = stagingBase.resolve("commit.manifest");
    Files.write(stagingFile, "content to commit".getBytes(StandardCharsets.UTF_8));

    Path finalDir = finalBase.resolve("test_table");
    Files.createDirectories(finalDir);
    Path finalFile = finalDir.resolve("commit.manifest");

    adapter.commitManifest(stagingFile.toString(), finalFile.toString());

    Assertions.assertFalse(Files.exists(stagingFile));
    Assertions.assertTrue(Files.exists(finalFile));
    Assertions.assertEquals(
        "content to commit", Files.readString(finalFile, StandardCharsets.UTF_8));
  }

  @Test
  void testAbortManifest() throws IOException {
    Path stagingFile = stagingBase.resolve("abort.manifest");
    Files.write(stagingFile, "content to abort".getBytes(StandardCharsets.UTF_8));

    adapter.abortManifest(stagingFile.toString());

    Assertions.assertFalse(Files.exists(stagingFile));
  }

  @Test
  void testStagedManifestExists_True() throws IOException {
    String tableId = "namespace$table";
    Long version = 5L;
    String namingScheme = "{version}.manifest";

    byte[] content = "staged content".getBytes(StandardCharsets.UTF_8);
    adapter.stageManifest(tableId, version, content, namingScheme);

    Assertions.assertTrue(adapter.stagedManifestExists(tableId, version));
  }

  @Test
  void testStagedManifestExists_False() {
    String tableId = "nonexistent$table";
    Long version = 999L;

    Assertions.assertFalse(adapter.stagedManifestExists(tableId, version));
  }

  @Test
  void testConfigure() {
    String newStagingDir = "/new/staging";
    String newFinalDir = "/new/final";
    String storageType = "s3";

    adapter.configure(newStagingDir, newFinalDir, storageType);

    Assertions.assertEquals(newStagingDir, adapter.getBaseStagingDirectory());
    Assertions.assertEquals(newFinalDir, adapter.getBaseFinalDirectory());
    Assertions.assertEquals(storageType, adapter.getStorageType());
  }

  @Test
  void testConfigure_NullStorageType() {
    String newStagingDir = "/new/staging";
    String newFinalDir = "/new/final";

    adapter.configure(newStagingDir, newFinalDir, null);

    Assertions.assertEquals("local", adapter.getStorageType());
  }

  @Test
  void testTableIdSanitization() throws IOException {
    String tableIdWithDollar = "namespace$table";
    Long version = 6L;
    byte[] content = "content".getBytes(StandardCharsets.UTF_8);

    String stagingPath =
        adapter.stageManifest(tableIdWithDollar, version, content, "{version}.manifest");

    // Verify $ is converted to /
    Assertions.assertTrue(stagingPath.contains("namespace/table"));
  }

  @Test
  void testInvalidArguments() {
    // Null tableId
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            adapter.stageManifest(
                null, 1L, "content".getBytes(StandardCharsets.UTF_8), "{version}.manifest"));

    // Null version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            adapter.stageManifest(
                "table", null, "content".getBytes(StandardCharsets.UTF_8), "{version}.manifest"));

    // Zero version
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            adapter.stageManifest(
                "table", 0L, "content".getBytes(StandardCharsets.UTF_8), "{version}.manifest"));

    // Null content
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> adapter.stageManifest("table", 1L, null, "{version}.manifest"));

    // Empty content
    Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> adapter.stageManifest("table", 1L, new byte[0], "{version}.manifest"));
  }
}
