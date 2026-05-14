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

if ! grep -qiE "(microsoft|wsl)" /proc/version; then
  echo "Not running inside WSL." >&2
  exit 1
fi

if [[ ! -d "${REPO_ROOT}" ]]; then
  echo "Repository root does not exist: ${REPO_ROOT}" >&2
  exit 1
fi

if ! command -v java >/dev/null 2>&1; then
  echo "java is missing from PATH." >&2
  exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "python3 is missing from PATH." >&2
  exit 1
fi

if ! command -v git >/dev/null 2>&1; then
  echo "git is missing from PATH." >&2
  exit 1
fi

echo "WSL environment looks ready."
echo "Repository root: ${REPO_ROOT}"
echo "Java version:"
java -version
echo
echo "Python version:"
python3 --version
echo
echo "Git safe.directory entries:"
git config --global --get-all safe.directory || true
