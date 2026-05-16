-- Licensed to the Apache Software Foundation (ASF) under one
-- or more contributor license agreements.  See the NOTICE file
-- distributed with this work for additional information
-- regarding copyright ownership.  The ASF licenses this file
-- to you under the Apache License, Version 2.0 (the
-- "License"); you may not use this file except in compliance
-- with the License.  You may obtain a copy of the License at
--
--  http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing,
-- software distributed under the License is distributed on an
-- "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
-- KIND, either express or implied.  See the License for the
-- specific language governing permissions and limitations
-- under the License.

-- Lance Table Version Registry Schema (Register Pattern)
-- Key design:
--   - version: Lance SDK generated version number (NO mapping needed)
--   - status: CREATED / DELETED (NO PENDING state)
--   - Unique constraint on (table_id, version) for CAS

-- PostgreSQL Schema
CREATE TABLE IF NOT EXISTS lance_table_version (
  id BIGSERIAL PRIMARY KEY,

  -- Table identifier
  table_id VARCHAR(255) NOT NULL,

  -- Version number (Lance SDK generated - no mapping)
  version BIGINT NOT NULL,

  -- Manifest information
  manifest_path VARCHAR(512) NOT NULL,
  manifest_size BIGINT,
  e_tag VARCHAR(64),
  naming_scheme VARCHAR(32),  -- V1 / V2

  -- Metadata
  metadata VARCHAR(1024),     -- JSON: operation, job_id, engine

  -- Status and timestamps
  status VARCHAR(32) DEFAULT 'created',  -- created / deleted
  commit_time BIGINT NOT NULL,
  created_by VARCHAR(128),

  -- Idempotency
  idempotency_key VARCHAR(128),

  -- Soft delete
  deleted_at BIGINT DEFAULT 0,

  -- Unique constraint (CAS - Compare-And-Swap)
  CONSTRAINT uq_table_version UNIQUE(table_id, version)
);

-- Indexes for query optimization
CREATE INDEX IF NOT EXISTS idx_table_status ON lance_table_version(table_id, status);
CREATE INDEX IF NOT EXISTS idx_table_commit_time ON lance_table_version(table_id, commit_time DESC);
CREATE INDEX IF NOT EXISTS idx_idempotency_key ON lance_table_version(idempotency_key);

-- Audit table
CREATE TABLE IF NOT EXISTS lance_version_audit (
  id BIGSERIAL PRIMARY KEY,
  table_id VARCHAR(255),
  version BIGINT,
  operation VARCHAR(32),     -- CREATE_VERSION / DELETE_VERSION
  result VARCHAR(16),        -- SUCCESS / FAILURE / CONFLICT
  idempotency_key VARCHAR(128),
  committer VARCHAR(128),
  details VARCHAR(512),
  timestamp BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_table_id ON lance_version_audit(table_id);
CREATE INDEX IF NOT EXISTS idx_audit_timestamp ON lance_version_audit(timestamp DESC);