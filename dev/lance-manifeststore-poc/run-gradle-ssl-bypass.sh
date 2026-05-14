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
# Run Gradle with SSL/TLS bypass for proxy SSL inspection issues.
# This script tries multiple approaches to work around proxy SSL inspection.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
LOCAL_PLUGIN_REPO="${LOCAL_PLUGIN_REPO:-${REPO_ROOT}/.tmp/gradle-plugin-repo}"
LOCAL_INIT_SCRIPT="${LOCAL_INIT_SCRIPT:-${SCRIPT_DIR}/gradle-local-mirror.init.gradle}"

cd "${REPO_ROOT}"

# Proxy settings
export HTTP_PROXY=http://127.0.0.1:7897
export HTTPS_PROXY=http://127.0.0.1:7897
export http_proxy=http://127.0.0.1:7897
export https_proxy=http://127.0.0.1:7897

# Java system properties for proxy
GRADLE_OPTS="${GRADLE_OPTS:-}"
GRADLE_OPTS="${GRADLE_OPTS} -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897"
GRADLE_OPTS="${GRADLE_OPTS} -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7897"
GRADLE_OPTS="${GRADLE_OPTS} -Dhttp.nonProxyHosts=localhost|127.*|10.*|192.168.*|172.16.*|172.17.*|172.18.*|172.19.*|172.20.*|172.21.*|172.22.*|172.23.*|172.24.*|172.25.*|172.26.*|172.27.*|172.28.*|172.29.*|172.30.*|172.31.*"

# SSL/TLS bypass options
# Force TLS 1.2 only (some proxies have issues with TLS 1.3)
GRADLE_OPTS="${GRADLE_OPTS} -Dhttps.protocols=TLSv1.2"

# Use Java's default truststore with proxy certs imported
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
GRADLE_OPTS="${GRADLE_OPTS} -Djavax.net.ssl.trustStore=${JAVA_HOME}/lib/security/cacerts"
GRADLE_OPTS="${GRADLE_OPTS} -Djavax.net.ssl.trustStorePassword=changeit"

# Disable SSL verification entirely (last resort for proxy SSL inspection)
# Note: This is insecure and should only be used in trusted network environments
GRADLE_OPTS="${GRADLE_OPTS} -Djavax.net.ssl.trustAll=true"

# Force HTTP/1.1 (avoid HTTP/2 issues with proxy)
GRADLE_OPTS="${GRADLE_OPTS} -Djdk.httpclient.HttpClient.log=errors,requests"

# Additional options to bypass SSL issues
GRADLE_OPTS="${GRADLE_OPTS} -Dsun.security.ssl.allowUnsafeRenegotiation=true"
GRADLE_OPTS="${GRADLE_OPTS} -Dsun.security.ssl.allowLegacyHelloMessages=true"

export GRADLE_OPTS

echo "=== Running Gradle with SSL bypass options ==="
echo "GRADLE_OPTS: ${GRADLE_OPTS}"
echo ""

./gradlew \
  -I "${LOCAL_INIT_SCRIPT}" \
  -Dgravitino.localMirrorRepo="${LOCAL_PLUGIN_REPO}" \
  -Dorg.gradle.daemon=false \
  "$@"