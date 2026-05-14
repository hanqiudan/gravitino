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

param(
  [string]$RepositoryRoot = "D:\project\gravitino\.tmp\gradle-plugin-repo"
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$modules = @(
  "org.gradle.toolchains:foojay-resolver:0.7.0",
  "com.github.vlsi.gradle:gradle-extensions-plugin:1.74",
  "com.github.node-gradle:gradle-node-plugin:7.0.1",
  "com.diffplug.spotless:spotless-plugin-gradle:6.11.0",
  "io.github.gradle-nexus:publish-plugin:1.2.0",
  "org.nosphere.apache:creadur-rat-gradle:0.8.0",
  "com.cyclonedx:cyclonedx-gradle-plugin:1.5.0",
  "com.github.jk1:gradle-license-report:2.9",
  "com.dorongold.plugins:task-tree:2.1.1",
  "net.ltgt.gradle:gradle-errorprone-plugin:3.1.0"
)

function Save-Artifact {
  param(
    [string]$Group,
    [string]$Artifact,
    [string]$Version,
    [string]$Extension
  )

  $relativePath = ($Group -replace "\.", "\") + "\" + $Artifact + "\" + $Version
  $targetDir = Join-Path $RepositoryRoot $relativePath
  New-Item -ItemType Directory -Force -Path $targetDir | Out-Null

  $targetFile = Join-Path $targetDir "$Artifact-$Version.$Extension"
  $sourceUrl =
    "https://plugins.gradle.org/m2/" +
    ($Group -replace "\.", "/") + "/" +
    $Artifact + "/" +
    $Version + "/" +
    "$Artifact-$Version.$Extension"

  Invoke-WebRequest -Uri $sourceUrl -OutFile $targetFile -UseBasicParsing
  Write-Output "saved $Artifact-$Version.$Extension"
}

foreach ($module in $modules) {
  $parts = $module.Split(":")
  $group = $parts[0]
  $artifact = $parts[1]
  $version = $parts[2]

  Save-Artifact -Group $group -Artifact $artifact -Version $version -Extension "pom"
  Save-Artifact -Group $group -Artifact $artifact -Version $version -Extension "jar"
}

Write-Output "Seeded local Gradle plugin repository at $RepositoryRoot"
