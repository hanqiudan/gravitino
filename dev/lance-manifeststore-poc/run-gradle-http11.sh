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
# Run Gradle with HTTP/1.1 forced and proxy settings for HTTPS downloads.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
LOCAL_PLUGIN_REPO="${LOCAL_PLUGIN_REPO:-${REPO_ROOT}/.tmp/gradle-plugin-repo}"
LOCAL_INIT_SCRIPT="${LOCAL_INIT_SCRIPT:-${SCRIPT_DIR}/gradle-local-mirror.init.gradle}"

cd "${REPO_ROOT}"

# Proxy settings - use the system proxy
export HTTP_PROXY=http://127.0.0.1:7897
export HTTPS_PROXY=http://127.0.0.1:7897
export http_proxy=http://127.0.0.1:7897
export https_proxy=http://127.0.0.1:7897

# Java system properties for Gradle HTTP client
GRADLE_OPTS="${GRADLE_OPTS:-}"
# Proxy settings via Java system properties
GRADLE_OPTS="${GRADLE_OPTS} -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897"
GRADLE_OPTS="${GRADLE_OPTS} -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7897"
# Non-proxy hosts
GRADLE_OPTS="${GRADLE_OPTS} -Dhttp.nonProxyHosts=localhost|127.*|10.*|192.168.*"

# Force HTTP/1.1 to avoid HTTP/2 issues with proxy
GRADLE_OPTS="${GRADLE_OPTS} -Djdk.httpclient.HttpClient.log=errors,requests"
GRADLE_OPTS="${GRADLE_OPTS} -Djava.net.useSystemProxies=true"

# Additional SSL/TLS settings
GRADLE_OPTS="${GRADLE_OPTS} -Dhttps.protocols=TLSv1.2,TLSv1.3"
GRADLE_OPTS="${GRADLE_OPTS} -Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"

export GRADLE_OPTS

./gradlew \
  -I "${LOCAL_INIT_SCRIPT}" \
  -Dgravitino.localMirrorRepo="${LOCAL_PLUGIN_REPO}" \
  -Dorg.gradle.daemon=false \
  "$@"