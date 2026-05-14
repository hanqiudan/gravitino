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
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
LOCAL_PLUGIN_REPO="${LOCAL_PLUGIN_REPO:-${REPO_ROOT}/.tmp/gradle-plugin-repo}"
LOCAL_INIT_SCRIPT="${LOCAL_INIT_SCRIPT:-${SCRIPT_DIR}/gradle-local-mirror.init.gradle}"

unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy ALL_PROXY all_proxy
unset GRADLE_OPTS JAVA_TOOL_OPTIONS

cd "${REPO_ROOT}"

./gradlew \
  -I "${LOCAL_INIT_SCRIPT}" \
  -Djava.net.useSystemProxies=false \
  -Djava.net.preferIPv4Stack=true \
  -Djava.net.preferIPv6Addresses=false \
  -Dhttps.protocols=TLSv1.2 \
  -Dgravitino.localMirrorRepo="${LOCAL_PLUGIN_REPO}" \
  -Dmaven.repo.local="${LOCAL_PLUGIN_REPO}" \
  "$@"
