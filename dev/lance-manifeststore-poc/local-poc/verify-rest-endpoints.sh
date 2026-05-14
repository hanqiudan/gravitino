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

GRAVITINO_URI="${GRAVITINO_URI:-http://localhost:8090}"
LANCE_REST_URI="${LANCE_REST_URI:-http://localhost:9101/lance}"
METALAKE_NAME="${METALAKE_NAME:-lance_manifeststore_poc}"
CATALOG_NAME="${CATALOG_NAME:-lance_manifeststore_catalog}"
SCHEMA_NAME="${SCHEMA_NAME:-ai_assets}"
TABLE_NAME="${TABLE_NAME:-image_embeddings}"

ACCEPT_HEADER="Accept: application/vnd.gravitino.v1+json"
CONTENT_HEADER="Content-Type: application/json"

request_status_only() {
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

assert_http_200() {
  local description="$1"
  local method="$2"
  local url="$3"
  local payload="${4:-}"

  request_status_only "${method}" "${url}" "${payload}"
  if [[ "${HTTP_STATUS}" != "200" ]]; then
    printf 'Verification failed for %s\nHTTP %s\n%s\n' "${description}" "${HTTP_STATUS}" "${HTTP_BODY}" >&2
    exit 1
  fi

  printf '[ok] %s\n' "${description}"
}

SCHEMA_NAMESPACE="${CATALOG_NAME}\$${SCHEMA_NAME}"
SCHEMA_NAMESPACE_ENCODED="${SCHEMA_NAMESPACE//\$/%24}"

assert_http_200 \
  "load metalake ${METALAKE_NAME}" \
  "GET" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}"

assert_http_200 \
  "load catalog ${CATALOG_NAME}" \
  "GET" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}"

assert_http_200 \
  "load schema ${SCHEMA_NAME}" \
  "GET" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}"

assert_http_200 \
  "load table ${TABLE_NAME}" \
  "GET" \
  "${GRAVITINO_URI}/api/metalakes/${METALAKE_NAME}/catalogs/${CATALOG_NAME}/schemas/${SCHEMA_NAME}/tables/${TABLE_NAME}"

assert_http_200 \
  "list Lance namespaces under ${CATALOG_NAME}" \
  "GET" \
  "${LANCE_REST_URI}/v1/namespace/${CATALOG_NAME}/list"

assert_http_200 \
  "list Lance tables under ${CATALOG_NAME}.${SCHEMA_NAME}" \
  "GET" \
  "${LANCE_REST_URI}/v1/namespace/${SCHEMA_NAMESPACE_ENCODED}/table/list"

printf 'Smoke checks passed for %s.%s.%s\n' "${CATALOG_NAME}" "${SCHEMA_NAME}" "${TABLE_NAME}"
