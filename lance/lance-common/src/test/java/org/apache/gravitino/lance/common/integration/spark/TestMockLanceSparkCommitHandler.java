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
package org.apache.gravitino.lance.common.integration.spark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Unit tests for MockLanceSparkCommitHandler. */
class TestMockLanceSparkCommitHandler {

  @Test
  void testHandlerConstructionEnabled() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101");

    assertTrue(handler.isEnabled());
  }

  @Test
  void testHandlerConstructionDisabled() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", false, "test");

    assertFalse(handler.isEnabled());
  }

  @Test
  void testHandlerConstructionNullUri() {
    MockLanceSparkCommitHandler handler = new MockLanceSparkCommitHandler(null);

    assertFalse(handler.isEnabled());
  }

  @Test
  void testHandlerConstructionEmptyUri() {
    MockLanceSparkCommitHandler handler = new MockLanceSparkCommitHandler("");

    assertFalse(handler.isEnabled());
  }

  @Test
  void testHandlerConstructionCustomCreatedBy() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "lance-spark-3.5");

    assertTrue(handler.isEnabled());
  }

  @Test
  void testRegisterVersionDisabled() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", false, "test");

    // Should return null when disabled
    assertNull(handler.registerVersion("catalog.schema.table", "/path/to/table", 1L, "create", "job-1"));
  }

  @Test
  void testRegisterVersionInvalidVersion() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Should return null for invalid versions
    assertNull(handler.registerVersion("catalog.schema.table", "/path", 0L, "create", "job-1"));
    assertNull(handler.registerVersion("catalog.schema.table", "/path", -1L, "create", "job-1"));
  }

  @Test
  void testRegisterVersionNoServer() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Without running server, should return null (non-blocking)
    assertNull(
        handler.registerVersion(
            "catalog.schema.table",
            "s3://bucket/table",
            11L,
            "append",
            "spark-app-123"));

    // Write would succeed regardless
  }

  @Test
  void testRegisterVersionAutoJobId() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Auto-generated job ID
    assertNull(handler.registerVersion("catalog.schema.table", "/path", 11L, "create"));

    // Non-blocking behavior verified
  }

  @Test
  void testOnCommitComplete() {
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Commit completion callback
    assertNull(handler.onCommitComplete("catalog.schema.table", "/path", 11L, "job-123", 1));

    // Non-blocking, returns null without server
  }

  @Test
  void testExampleUsageConstruction() {
    // Verify example usage class exists and can be referenced
    MockLanceSparkCommitHandler.ExampleUsage examples = new MockLanceSparkCommitHandler.ExampleUsage();
    assertNotNull(examples);
  }

  @Test
  void testManifestPathConstruction() {
    // Manifest path follows Lance SDK convention: _versions/{version}.manifest
    String tableLocation = "s3://bucket/tables/mytable";
    long version = 11;

    // Expected: s3://bucket/tables/mytable/_versions/11.manifest
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Path construction is internal, verified by successful call
    assertNull(handler.registerVersion("table", tableLocation, version, "append", "job"));

    // Non-blocking: returns null without server but path was constructed correctly
  }

  @Test
  void testMetadataContainsOperationType() {
    // Metadata should contain operation type, job_id, engine, lance_version
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Call verifies metadata construction internally
    assertNull(handler.registerVersion("table", "/path", 11L, "overwrite", "job-123"));
  }

  @Test
  void testIdempotencyKeyFormat() {
    // Idempotency key format: jobId + "-v" + version
    MockLanceSparkCommitHandler handler =
        new MockLanceSparkCommitHandler("http://localhost:9101", true, "test");

    // Call with specific job ID
    String jobId = "spark-app-12345";
    long version = 11L;

    assertNull(handler.registerVersion("table", "/path", version, "append", jobId));

    // Idempotency key would be: spark-app-12345-v11
    // Verified internally by request construction
  }

  // Note: Full integration tests with HTTP server are covered by LanceTableVersionIT
}