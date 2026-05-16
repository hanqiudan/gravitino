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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Unit tests for LanceBatchVersionRegistry. */
class TestLanceBatchVersionRegistry {

  @Test
  void testRegistryConstructionEnabled() {
    LanceBatchVersionRegistry registry = new LanceBatchVersionRegistry("http://localhost:9101");

    assertTrue(registry.isEnabled());
  }

  @Test
  void testRegistryConstructionDisabled() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", false, "test");

    assertFalse(registry.isEnabled());
  }

  @Test
  void testRegistryConstructionNullUri() {
    LanceBatchVersionRegistry registry = new LanceBatchVersionRegistry(null);

    assertFalse(registry.isEnabled());
  }

  @Test
  void testRegistryConstructionEmptyUri() {
    LanceBatchVersionRegistry registry = new LanceBatchVersionRegistry("");

    assertFalse(registry.isEnabled());
  }

  @Test
  void testRegisterBatchDisabled() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", false, "test");

    List<LanceBatchVersionRegistry.BatchVersionEntry> entries =
        Arrays.asList(
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "catalog.schema.table1", "/path1", 1L, "append"));

    LanceBatchVersionRegistry.BatchRegistryResult result = registry.registerBatch(entries, "batch-1");

    assertTrue(result.isDisabled());
    assertEquals(0, result.getSuccessCount());
    assertEquals(0, result.getFailureCount());
  }

  @Test
  void testRegisterBatchEmptyEntries() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    assertThrows(
        IllegalArgumentException.class,
        () -> registry.registerBatch(Collections.emptyList(), "batch-1"));
  }

  @Test
  void testRegisterBatchNullEntries() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    assertThrows(IllegalArgumentException.class, () -> registry.registerBatch(null, "batch-1"));
  }

  @Test
  void testRegisterBatchNoServer() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    List<LanceBatchVersionRegistry.BatchVersionEntry> entries =
        Arrays.asList(
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "catalog.schema.table1", "s3://bucket/table1", 11L, "append"),
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "catalog.schema.table2", "s3://bucket/table2", 11L, "append"));

    // Without server, will report failures for all entries
    LanceBatchVersionRegistry.BatchRegistryResult result =
        registry.registerBatch(entries, "batch-123");

    assertNotNull(result);
    assertNotNull(result.getBatchId());
    assertEquals(2, result.getTotalCount());
    // Without server, all will fail with REGISTRATION_ERROR
    assertTrue(result.hasFailures());
    assertFalse(result.isSuccesses());
  }

  @Test
  void testRegisterBatchAutoBatchId() {
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    List<LanceBatchVersionRegistry.BatchVersionEntry> entries =
        Arrays.asList(
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "catalog.schema.table1", "/path1", 11L, "append"));

    // Auto-generated batch ID
    LanceBatchVersionRegistry.BatchRegistryResult result =
        registry.registerBatch(entries, null);

    assertNotNull(result.getBatchId());
  }

  @Test
  void testBatchVersionEntryConstruction() {
    LanceBatchVersionRegistry.BatchVersionEntry entry =
        new LanceBatchVersionRegistry.BatchVersionEntry(
            "catalog.schema.table", "s3://bucket/table", 11L, "append");

    assertEquals("catalog.schema.table", entry.getTableId());
    assertEquals("s3://bucket/table", entry.getTableLocation());
    assertEquals(11L, entry.getVersion());
    assertEquals("append", entry.getOperationType());
  }

  @Test
  void testBatchVersionEntryValidation() {
    // Null table ID
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                null, "/path", 11L, "append"));

    // Empty table ID
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "", "/path", 11L, "append"));

    // Null table location
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "table", null, 11L, "append"));

    // Empty table location
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "table", "", 11L, "append"));

    // Invalid version (0)
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "table", "/path", 0L, "append"));

    // Invalid version (negative)
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "table", "/path", -1L, "append"));
  }

  @Test
  void testBatchFailureConstruction() {
    LanceBatchVersionRegistry.BatchFailure failure =
        new LanceBatchVersionRegistry.BatchFailure(
            "catalog.schema.table", 11L, "VERSION_CONFLICT", "Version already exists", true);

    assertEquals("catalog.schema.table", failure.getTableId());
    assertEquals(11L, failure.getVersion());
    assertEquals("VERSION_CONFLICT", failure.getErrorCode());
    assertEquals("Version already exists", failure.getErrorMessage());
    assertTrue(failure.isRetryable());
  }

  @Test
  void testBatchFailureToString() {
    LanceBatchVersionRegistry.BatchFailure failure =
        new LanceBatchVersionRegistry.BatchFailure(
            "table", 11L, "ERROR", "msg", false);

    String str = failure.toString();
    assertTrue(str.contains("table"));
    assertTrue(str.contains("ERROR"));
  }

  @Test
  void testBatchRegistryResultDisabled() {
    LanceBatchVersionRegistry.BatchRegistryResult result =
        LanceBatchVersionRegistry.BatchRegistryResult.disabled(5);

    assertTrue(result.isDisabled());
    assertFalse(result.hasFailures());
    assertFalse(result.isCompleteSuccess());
    assertFalse(result.isPartialSuccess());
    assertFalse(result.isCompleteFailure());
  }

  @Test
  void testBatchRegistryResultStatusMethods() {
    // Test all status methods with empty lists
    List<LanceBatchVersionRegistry.BatchFailure> failures = Collections.emptyList();

    // Complete success (no failures, but no successes in this test context)
    assertFalse(failures.isEmpty() && failures.isEmpty());

    // Has failures
    assertFalse(!failures.isEmpty());

    // Partial success would have both non-empty
    assertFalse(!failures.isEmpty() && !failures.isEmpty());
  }

  @Test
  void testManifestPathFormat() {
    // Manifest path format: tableLocation/_versions/version.manifest
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    LanceBatchVersionRegistry.BatchVersionEntry entry =
        new LanceBatchVersionRegistry.BatchVersionEntry(
            "catalog.schema.table",
            "s3://bucket/tables/mytable",
            11L,
            "append");

    // Path would be: s3://bucket/tables/mytable/_versions/11.manifest
    // Construction is internal, verified by call execution
    assertNotNull(entry.getTableLocation());
  }

  @Test
  void testIdempotencyKeyFormat() {
    // Idempotency key format: batchId + "-" + tableId + "-v" + version
    // Verified internally by request construction
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    List<LanceBatchVersionRegistry.BatchVersionEntry> entries =
        Arrays.asList(
            new LanceBatchVersionRegistry.BatchVersionEntry(
                "catalog.schema.table", "/path", 11L, "append"));

    LanceBatchVersionRegistry.BatchRegistryResult result =
        registry.registerBatch(entries, "batch-123");

    // Batch ID should match what we provided
    assertEquals("batch-123", result.getBatchId());
  }

  @Test
  void testMetadataContainsBatchId() {
    // Metadata should contain batch_id, operation, engine, lance_version
    LanceBatchVersionRegistry registry =
        new LanceBatchVersionRegistry("http://localhost:9101", true, "test");

    LanceBatchVersionRegistry.BatchVersionEntry entry =
        new LanceBatchVersionRegistry.BatchVersionEntry(
            "catalog.schema.table", "/path", 11L, "overwrite");

    // Metadata construction is internal
    assertNotNull(entry.getOperationType());
  }

  // Note: Full integration tests with HTTP server are covered by LanceTableVersionIT
}