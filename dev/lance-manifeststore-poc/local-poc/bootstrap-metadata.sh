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

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

POC_ROOT="${POC_ROOT:-/mnt/d/project/gravitino/.tmp/lance-manifeststore-poc}"
GRAVITINO_URI="${GRAVITINO_URI:-http://localhost:8090}"
METALAKE_NAME="${METALAKE_NAME:-lance_manifeststore_poc}"
CATALOG_NAME="${CATALOG_NAME:-lance_manifeststore_catalog}"
SCHEMA_NAME="${SCHEMA_NAME:-ai_assets}"
TABLE_NAME="${TABLE_NAME:-image_embeddings}"
REGISTER_TABLE_NAME="${REGISTER_TABLE_NAME:-registered_image_embeddings}"
ENABLE_REGISTER_TABLE="${ENABLE_REGISTER_TABLE:-false}"

WAREHOUSE_ROOT="${WAREHOUSE_ROOT:-${POC_ROOT}/warehouse}"
CATALOG_LOCATION="${CATALOG_LOCATION:-${WAREHOUSE_ROOT}/${CATALOG_NAME}}"
SCHEMA_LOCATION="${SCHEMA_LOCATION:-${CATALOG_LOCATION}/${SCHEMA_NAME}}"
TABLE_LOCATION="${TABLE_LOCATION:-${SCHEMA_LOCATION}/${TABLE_NAME}}"
REGISTER_TABLE_LOCATION="${REGISTER_TABLE_LOCATION:-${SCHEMA_LOCATION}/${REGISTER_TABLE_NAME}}"

ACCEPT_HEADER="Accept: application/vnd.gravitino.v1+json"
CONTENT_HEADER="Content-Type: application/json"

bash "${SCRIPT_DIR}/prepare-local-layout.sh" >/dev/null

request_json() {
  local method="$1"
  local url="$2"
  local payload="${3:-}"
  local response_file

  response_file="$(mktemp)"
  if [[ -n "${payload}" ]]; then
    HTTP_STATUS="$(curl -sS -o "${response_file}" -w "%{http_code}" -X "${method}" \
      -H "${ACCEPT_HEADER}" -H "${CONTENT_HEADER}" -d "${payload}" "${url}")"
  else
    HTTP_STATUS="$(curl -sS -o "${response_file}" -w "%{http_code}" -X "${method}" \
      -H "${ACCEPT_HEADER}" -H "${CONTENT_HEADER}" "${url}")"
  fi

  HTTP_BODY="$(cat "${response_file}")"
  rm -f "${response_file}"
}

ensure_exists() {
  local url="$1"

  request_json "GET" "${url}"
  case "${HTTP_STATUS}" in
    200)
      return 0
      ;;
    404)
      return 1
      ;;
    *)
      printf 'Unexpected response while checking %s\nHTTP %s\n%s\n' "${url}" "${HTTP_STATUS}" "${HTTP_BODY}" >&2
      exit 1
      ;;
  esac
}

create_if_missing() {
  local description="$1"
  local check_url="$2"
  local create_url="$3"
  local payload="$4"

  if ensure_exists "${check_url}"; then
    printf '[skip] %s already exists\n' "${description}"
    return 0
  fi

  request_json "POST" "${create_url}" "${payload}"
  if [[ "${HTTP_STATUS}" != "200" ]]; then
    printf 'Failed to create %s\nHTTP %s\n%s\n' "${description}" "${HTTP_STATUS}" "${HTTP_BODY}" >&2
    exit 1
  fi

  printf '[ok] created %s\n' "${description}"
}

METALAKE_PAYLOAD="$(cat <<EOF
{"name":"${METALAKE_NAME}","comment":"Local PoC metalake for Lance ManifestStore validation"}
EOF
)"

CATALOG_PAYLOAD="$(cat <<EOF
{"name":"${CATALOG_NAME}","type":"RELATIONAL","comment":"Local PoC catalog for Lance ManifestStore validation","provider":"lakehouse-generic","properties":{"location":"${CATALOG_LOCATION}"}}
EOF
)"

SCHEMA_PAYLOAD="$(cat <<EOF
{"name":"${SCHEMA_NAME}","comment":"Schema for AI asset Lance validation","properties":{"location":"${SCHEMA_LOCATION}"}}
EOF
)"

TABLE_PAYLOAD="$(cat <<EOF
{"name":"${TABLE_NAME}","comment":"Managed Lance table for local ManifestStore validation","columns":[{"name":"asset_id","type":"varchar(128)","nullable":false,"comment":"Business asset identifier"},{"name":"embedding_id","type":"varchar(64)","nullable":false,"comment":"Embedding row identifier"},{"name":"vector_uri","type":"varchar(512)","nullable":true,"comment":"Location of external vector payload"},{"name":"embedding_model","type":"varchar(128)","nullable":true,"comment":"Embedding model name"},{"name":"created_at","type":"timestamp","nullable":true,"comment":"Record creation time"}],"properties":{"format":"lance","location":"${TABLE_LOCATION}"}}
EOF
)"

REGISTER_TABLE_PAYLOAD="$(cat <<EOF
{"name":"${REGISTER_TABLE_NAME}","comment":"Registered Lance table placeholder for follow-up validation","columns":[],"properties":{"format":"lance","lance.register":"true","location":"${REGISTER_TABLE_LOCATION}"}}
EOF
)"

create_if_missing \
  "metalake ${METALAKE_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}" \
  "${GRAVITINO_URI}/api/metalakes" \
  "${METALAKE_PAYLOAD}"

create_if_missing \
  "catalog ${CATALOG_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs" \
  "${CATALOG_PAYLOAD}"

create_if_missing \
  "schema ${SCHEMA_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas" \
  "${SCHEMA_PAYLOAD}"

create_if_missing \
  "table ${CATALOG_NAME}.${SCHEMA_NAME}.${TABLE_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}/tables/${TABLE_NAME}" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}/tables" \
  "${TABLE_PAYLOAD}"

if [[ "${ENABLE_REGISTER_TABLE}" == "true" ]]; then
  create_if_missing \
    "registered table ${CATALOG_NAME}.${SCHEMA_NAME}.${REGISTER_TABLE_NAME}" \
    "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}/tables/${REGISTER_TABLE_NAME}" \
    "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}/tables" \
    "${REGISTER_TABLE_PAYLOAD}"
else
  printf '[skip] registered table bootstrap is disabled; set ENABLE_REGISTER_TABLE=true after the real Lance dataset exists\n'
fi

cat <<EOF
Bootstrap completed:
  metalake=${METALAKE_NAME}
  catalog=${CATALOG_NAME}
  schema=${SCHEMA_NAME}
  managed_table=${TABLE_NAME}
  managed_table_location=${TABLE_LOCATION}
  register_table=${REGISTER_TABLE_NAME}
  register_table_location=${REGISTER_TABLE_LOCATION}
EOF
