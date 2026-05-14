#!/usr/bin/env bash

# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

set -euo pipefail

REPO_ROOT="${REPO_ROOT:-/mnt/d/project/gravitino}"
RESEARCH_ROOT="${RESEARCH_ROOT:-/mnt/d/project/catalog-service-research/Industry/ai-asset}"
BASHRC_MARKER_BEGIN="# >>> gravitino lance manifeststore poc >>>"
BASHRC_MARKER_END="# <<< gravitino lance manifeststore poc <<<"

if ! grep -qiE "(microsoft|wsl)" /proc/version; then
  echo "This bootstrap must run inside WSL." >&2
  exit 1
fi

if [[ ! -d "${REPO_ROOT}" ]]; then
  echo "Repository root does not exist: ${REPO_ROOT}" >&2
  exit 1
fi

sudo apt-get update
sudo apt-get install -y \
  build-essential \
  curl \
  git \
  openjdk-17-jdk \
  pkg-config \
  python3 \
  python3-pip \
  python3-venv \
  unzip \
  zip

if ! grep -Fq "${BASHRC_MARKER_BEGIN}" "${HOME}/.bashrc"; then
  cat <<EOF >> "${HOME}/.bashrc"
${BASHRC_MARKER_BEGIN}
export JAVA_HOME="/usr/lib/jvm/java-17-openjdk-amd64"
export PATH="\$JAVA_HOME/bin:\$PATH"
export GRAVITINO_DEV_ROOT="${REPO_ROOT}"
export GRAVITINO_POC_RESEARCH_ROOT="${RESEARCH_ROOT}"
alias cgr="cd ${REPO_ROOT}"
${BASHRC_MARKER_END}
EOF
fi

git config --global --get-all safe.directory | grep -Fx "${REPO_ROOT}" >/dev/null 2>&1 || \
  git config --global --add safe.directory "${REPO_ROOT}"

chmod +x "${REPO_ROOT}/gradlew"

echo
echo "Bootstrap completed."
echo "Next steps:"
echo "  1. source ~/.bashrc"
echo "  2. cd ${REPO_ROOT}"
echo "  3. bash dev/lance-manifeststore-poc/verify-wsl-env.sh"
echo "  4. ./gradlew javaToolchains"
