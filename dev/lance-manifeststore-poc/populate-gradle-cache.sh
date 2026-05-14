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
# Populate Gradle's cache directly using curl (which works through the proxy)
# This bypasses Gradle's Apache HTTP client that has TLS handshake issues
# with proxy SSL inspection.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# Proxy settings
export http_proxy=http://127.0.0.1:7897
export https_proxy=http://127.0.0.1:7897

GRADLE_USER_HOME="${GRADLE_USER_HOME:-${HOME}/.gradle}"
CACHE_DIR="${GRADLE_USER_HOME}/caches/modules-2/files-2.1"

echo "=== Populating Gradle cache with curl downloads ==="
echo "Cache directory: ${CACHE_DIR}"

# Function to download and place artifact in Gradle cache
# Gradle cache structure: caches/modules-2/files-2.1/<group>/<artifact>/<version>/<sha1-hash>/<artifact>-<version>.jar
download_to_gradle_cache() {
    local group="$1"
    local artifact="$2"
    local version="$3"
    local repo_url="$4"

    local group_path="${group//.//}"
    local artifact_dir="${CACHE_DIR}/${group}/${artifact}/${version}"

    # Create the artifact directory
    mkdir -p "${artifact_dir}"

    local jar_name="${artifact}-${version}.jar"
    local source_url="${repo_url}/${group_path}/${artifact}/${version}/${jar_name}"

    # Check if already cached
    if find "${artifact_dir}" -name "${jar_name}" -type f 2>/dev/null | grep -q "${jar_name}"; then
        echo "[SKIP] ${group}:${artifact}:${version} - already cached"
        return 0
    fi

    echo "[DOWNLOAD] ${group}:${artifact}:${version}"

    # Download to temp location first
    local temp_file="/tmp/${jar_name}"
    curl -sL -o "${temp_file}" "${source_url}"

    if [[ ! -f "${temp_file}" ]] || [[ $(stat -c%s "${temp_file}" 2>/dev/null || stat -f%z "${temp_file}") -lt 100 ]]; then
        echo "[FAIL] Download failed for ${source_url}"
        rm -f "${temp_file}"
        return 1
    fi

    # Calculate SHA1 hash (Gradle uses SHA1 for the cache subdirectory)
    local sha1_hash
    sha1_hash=$(sha1sum "${temp_file}" | cut -d' ' -f1)

    # Create hash subdirectory and move file
    local hash_dir="${artifact_dir}/${sha1_hash}"
    mkdir -p "${hash_dir}"
    mv "${temp_file}" "${hash_dir}/${jar_name}"

    echo "[OK] Cached at ${hash_dir}/${jar_name}"
}

# Download POM files too (needed for metadata)
download_pom_to_gradle_cache() {
    local group="$1"
    local artifact="$2"
    local version="$3"
    local repo_url="$4"

    local group_path="${group//.//}"
    local artifact_dir="${CACHE_DIR}/${group}/${artifact}/${version}"

    mkdir -p "${artifact_dir}"

    local pom_name="${artifact}-${version}.pom"
    local source_url="${repo_url}/${group_path}/${artifact}/${version}/${pom_name}"

    # Check if already cached
    if find "${artifact_dir}" -name "${pom_name}" -type f 2>/dev/null | grep -q "${pom_name}"; then
        echo "[SKIP] ${group}:${artifact}:${version} POM - already cached"
        return 0
    fi

    echo "[DOWNLOAD] ${group}:${artifact}:${version} POM"

    local temp_file="/tmp/${pom_name}"
    curl -sL -o "${temp_file}" "${source_url}"

    if [[ ! -f "${temp_file}" ]] || [[ $(stat -c%s "${temp_file}" 2>/dev/null || stat -f%z "${temp_file}") -lt 50 ]]; then
        echo "[SKIP] POM not found for ${source_url}"
        rm -f "${temp_file}"
        return 0
    fi

    local sha1_hash
    sha1_hash=$(sha1sum "${temp_file}" | cut -d' ' -f1)

    local hash_dir="${artifact_dir}/${sha1_hash}"
    mkdir -p "${hash_dir}"
    mv "${temp_file}" "${hash_dir}/${pom_name}"

    echo "[OK] Cached at ${hash_dir}/${pom_name}"
}

# Common artifact repositories
MAVEN_CENTRAL="https://repo.maven.apache.org/maven2"
GRADLE_PLUGINS="https://plugins.gradle.org/m2"

# Critical artifacts needed for compilation
# These are the ones that failed in previous builds
CRITICAL_ARTIFACTS=(
    # Annotation processors and compile dependencies
    "org.jspecify:jspecify:1.0.0:${MAVEN_CENTRAL}"
    "com.google.auto:auto-common:1.1:${MAVEN_CENTRAL}"
    "com.google.errorprone:error_prone_annotations:2.10.0:${MAVEN_CENTRAL}"
    "com.google.guava:guava:32.1.3-jre:${MAVEN_CENTRAL}"
    "com.google.guava:failureaccess:1.0.1:${MAVEN_CENTRAL}"
    "com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava:${MAVEN_CENTRAL}"
    "com.google.code.findbugs:jsr305:3.0.2:${MAVEN_CENTRAL}"
    "org.checkerframework:checker-qual:3.33.0:${MAVEN_CENTRAL}"
    "com.google.j2objc:j2objc-annotations:2.8:${MAVEN_CENTRAL}"

    # Jackson
    "com.fasterxml.jackson.core:jackson-core:2.15.2:${MAVEN_CENTRAL}"
    "com.fasterxml.jackson.core:jackson-databind:2.15.2:${MAVEN_CENTRAL}"
    "com.fasterxml.jackson.core:jackson-annotations:2.15.2:${MAVEN_CENTRAL}"

    # Logging
    "org.slf4j:slf4j-api:2.0.16:${MAVEN_CENTRAL}"
    "org.apache.logging.log4j:log4j-api:2.25.4:${MAVEN_CENTRAL}"
    "org.apache.logging.log4j:log4j-core:2.25.4:${MAVEN_CENTRAL}"

    # Commons
    "org.apache.commons:commons-lang3:3.14.0:${MAVEN_CENTRAL}"
    "commons-io:commons-io:2.18.0:${MAVEN_CENTRAL}"
    "org.apache.commons:commons-collections4:4.4:${MAVEN_CENTRAL}"

    # Servlet/JAX-RS
    "jakarta.servlet:jakarta.servlet-api:4.0.4:${MAVEN_CENTRAL}"
    "jakarta.ws.rs:jakarta.ws.rs-api:3.1.0:${MAVEN_CENTRAL}"
)

echo ""
echo "=== Downloading critical artifacts ==="
for artifact_spec in "${CRITICAL_ARTIFACTS[@]}"; do
    IFS=':' read -r group artifact version repo <<< "${artifact_spec}"
    download_to_gradle_cache "${group}" "${artifact}" "${version}" "${repo}"
    download_pom_to_gradle_cache "${group}" "${artifact}" "${version}" "${repo}"
done

echo ""
echo "=== Cache population complete ==="
echo "You can now run Gradle builds. It will use the cached artifacts."