#!/usr/bin/env bash
#
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#  http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
#

set -euo pipefail

POC_ROOT="${POC_ROOT:-/mnt/d/project/gravitino/.tmp/lance-manifeststore-poc}"
CATALOG_NAME="${CATALOG_NAME:-lance_manifeststore_catalog}"
SCHEMA_NAME="${SCHEMA_NAME:-ai_assets}"
TABLE_NAME="${TABLE_NAME:-image_embeddings}"
REGISTER_TABLE_NAME="${REGISTER_TABLE_NAME:-registered_image_embeddings}"

WAREHOUSE_ROOT="${WAREHOUSE_ROOT:-${POC_ROOT}/warehouse}"
CATALOG_ROOT="${WAREHOUSE_ROOT}/${CATALOG_NAME}"
SCHEMA_ROOT="${CATALOG_ROOT}/${SCHEMA_NAME}"

mkdir -p "${POC_ROOT}/conf"
mkdir -p "${POC_ROOT}/logs/gravitino"
mkdir -p "${POC_ROOT}/logs/lance-rest"
mkdir -p "${POC_ROOT}/meta"
mkdir -p "${SCHEMA_ROOT}/${TABLE_NAME}"
mkdir -p "${SCHEMA_ROOT}/${REGISTER_TABLE_NAME}"

cat <<EOF
Prepared local PoC layout:
  POC_ROOT=${POC_ROOT}
  CATALOG_ROOT=${CATALOG_ROOT}
  SCHEMA_ROOT=${SCHEMA_ROOT}
  TABLE_ROOT=${SCHEMA_ROOT}/${TABLE_NAME}
  REGISTER_TABLE_ROOT=${SCHEMA_ROOT}/${REGISTER_TABLE_NAME}

Suggested exports:
  export POC_ROOT='${POC_ROOT}'
  export WAREHOUSE_ROOT='${WAREHOUSE_ROOT}'
  export CATALOG_NAME='${CATALOG_NAME}'
  export SCHEMA_NAME='${SCHEMA_NAME}'
  export TABLE_NAME='${TABLE_NAME}'
  export REGISTER_TABLE_NAME='${REGISTER_TABLE_NAME}'
EOF
