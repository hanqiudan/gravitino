#!/usr/bin/env python3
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

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as et
from pathlib import Path

PLUGIN_REPOSITORIES = (
    "https://plugins.gradle.org/m2",
    "https://repo.maven.apache.org/maven2",
)

ROOT_PLUGINS = (
    ("org.gradle.toolchains.foojay-resolver-convention", "0.7.0"),
    ("com.github.vlsi.gradle-extensions", "1.74"),
    ("com.github.node-gradle.node", "7.0.1"),
    ("com.diffplug.spotless", "6.11.0"),
    ("io.github.gradle-nexus.publish-plugin", "1.2.0"),
    ("org.nosphere.apache.rat", "0.8.0"),
    ("org.cyclonedx.bom", "1.5.0"),
    ("com.github.jk1.dependency-license-report", "2.9"),
    ("com.dorongold.task-tree", "2.1.1"),
    ("net.ltgt.errorprone", "3.1.0"),
    ("com.github.johnrengelman.shadow", "8.1.1"),
    ("io.github.reyerizo.gradle.jcstress", "0.8.15"),
    ("me.champeau.jmh", "0.7.3"),
    ("io.freefair.aspectj.post-compile-weaving", "8.14.2"),
    ("io.github.piyushroshan.python-gradle-miniforge-plugin", "1.0.0"),
)

EXTRA_ROOT_MODULES = (
    ("com.google.googlejavaformat", "google-java-format", "1.15.0"),
    ("com.pinterest", "ktlint", "0.47.1"),
)

PROPERTY_PATTERN = re.compile(r"\$\{([^}]+)\}")


def child_elements(element: et.Element, name: str) -> list[et.Element]:
    return [child for child in list(element) if child.tag.rsplit("}", 1)[-1] == name]


def first_child(element: et.Element, name: str) -> et.Element | None:
    for child in list(element):
        if child.tag.rsplit("}", 1)[-1] == name:
            return child
    return None


def text_of(element: et.Element | None, name: str) -> str | None:
    if element is None:
        return None
    child = first_child(element, name)
    if child is None or child.text is None:
        return None
    return child.text.strip()


def resolve_value(value: str | None, properties: dict[str, str]) -> str | None:
    if value is None:
        return None

    previous = None
    resolved = value
    while previous != resolved:
        previous = resolved

        def replace(match: re.Match[str]) -> str:
            key = match.group(1)
            return properties.get(key, match.group(0))

        resolved = PROPERTY_PATTERN.sub(replace, resolved)
    return resolved


class MirrorBuilder:
    def __init__(self, repository_root: Path, verbose: bool = False) -> None:
        self.repository_root = repository_root
        self.verbose = verbose
        self.model_cache: dict[tuple[str, str, str], dict] = {}
        self.mirrored_jars: set[tuple[str, str, str, str | None]] = set()
        self.mirrored_markers: set[tuple[str, str]] = set()
        self.plugin_implementation_modules: set[tuple[str, str, str]] = set()
        self.original_environment = os.environ.copy()
        self.download_environment = os.environ.copy()
        for key in (
            "HTTP_PROXY",
            "HTTPS_PROXY",
            "http_proxy",
            "https_proxy",
            "ALL_PROXY",
            "all_proxy",
            "GRADLE_OPTS",
            "JAVA_TOOL_OPTIONS",
        ):
            self.download_environment.pop(key, None)

    def log(self, message: str) -> None:
        print(message, flush=True)

    def download(self, relative_path: str, destination: Path, repositories: tuple[str, ...]) -> None:
        destination.parent.mkdir(parents=True, exist_ok=True)
        if destination.exists():
            return

        last_error: RuntimeError | None = None
        for base_url in repositories:
            source_url = f"{base_url}/{relative_path}"
            transport_modes = (
                ("clean-http11", self.download_environment, True),
                ("env-http11", self.original_environment, True),
                ("clean-default", self.download_environment, False),
                ("env-default", self.original_environment, False),
            )

            for mode_name, environment, force_http11 in transport_modes:
                command = [
                    "curl",
                    "-fsSL",
                    "--retry",
                    "5",
                    "--retry-delay",
                    "1",
                    "--output",
                    str(destination),
                ]
                if force_http11:
                    command.append("--http1.1")
                command.append(source_url)

                result = subprocess.run(
                    command,
                    capture_output=True,
                    text=True,
                    env=environment,
                )
                if result.returncode == 0:
                    if self.verbose:
                        self.log(f"downloaded {source_url} via {mode_name}")
                    return

                last_error = RuntimeError(
                    f"{mode_name}: {result.stderr.strip() or result.stdout.strip() or source_url}"
                )
                if destination.exists():
                    destination.unlink()

        raise RuntimeError(f"Failed to download {relative_path}: {last_error}")

    def marker_pom_path(self, plugin_id: str, version: str) -> tuple[str, Path]:
        artifact_id = f"{plugin_id}.gradle.plugin"
        relative = (
            f"{plugin_id.replace('.', '/')}/"
            f"{artifact_id}/{version}/{artifact_id}-{version}.pom"
        )
        destination = self.repository_root / Path(relative)
        return relative, destination

    def preferred_repositories_for_module(
        self, group_id: str, artifact_id: str, version: str
    ) -> tuple[str, ...]:
        module = (group_id, artifact_id, version)
        if module in self.plugin_implementation_modules:
            return PLUGIN_REPOSITORIES
        return (PLUGIN_REPOSITORIES[1], PLUGIN_REPOSITORIES[0])

    def module_base_path(
        self, group_id: str, artifact_id: str, version: str, classifier: str | None = None
    ) -> str:
        artifact_file = f"{artifact_id}-{version}"
        if classifier:
            artifact_file = f"{artifact_file}-{classifier}"
        return f"{group_id.replace('.', '/')}/{artifact_id}/{version}/{artifact_file}"

    def mirror_marker(self, plugin_id: str, version: str) -> tuple[str, str, str]:
        marker_key = (plugin_id, version)
        if marker_key in self.mirrored_markers:
            marker_model = self.load_marker(plugin_id, version)
            dependencies = marker_model["dependencies"]
            if not dependencies:
                raise RuntimeError(f"Marker {plugin_id}:{version} has no implementation dependency")
            dependency = dependencies[0]
            return dependency["group_id"], dependency["artifact_id"], dependency["version"]

        relative, destination = self.marker_pom_path(plugin_id, version)
        self.download(relative, destination, (PLUGIN_REPOSITORIES[0],))
        marker_model = self.load_marker(plugin_id, version)
        dependencies = marker_model["dependencies"]
        if not dependencies:
            raise RuntimeError(f"Marker {plugin_id}:{version} has no implementation dependency")
        dependency = dependencies[0]
        implementation = (
            dependency["group_id"],
            dependency["artifact_id"],
            dependency["version"],
        )
        self.plugin_implementation_modules.add(implementation)
        self.mirrored_markers.add(marker_key)
        return implementation

    def load_marker(self, plugin_id: str, version: str) -> dict:
        cache_key = (plugin_id, f"{plugin_id}.gradle.plugin", version)
        if cache_key in self.model_cache:
            return self.model_cache[cache_key]

        _, destination = self.marker_pom_path(plugin_id, version)
        tree = et.parse(destination)
        root = tree.getroot()

        dependencies = []
        dependencies_element = first_child(root, "dependencies")
        if dependencies_element is not None:
            for dependency in child_elements(dependencies_element, "dependency"):
                group_id = text_of(dependency, "groupId")
                artifact_id = text_of(dependency, "artifactId")
                dependency_version = text_of(dependency, "version")
                if group_id and artifact_id and dependency_version:
                    dependencies.append(
                        {
                            "group_id": group_id,
                            "artifact_id": artifact_id,
                            "version": dependency_version,
                            "scope": "compile",
                            "type": "jar",
                            "classifier": None,
                            "optional": False,
                        }
                    )

        model = {"dependencies": dependencies}
        self.model_cache[cache_key] = model
        return model

    def load_model(self, group_id: str, artifact_id: str, version: str) -> dict:
        cache_key = (group_id, artifact_id, version)
        if cache_key in self.model_cache:
            return self.model_cache[cache_key]

        base_path = self.module_base_path(group_id, artifact_id, version)
        pom_path = self.repository_root / Path(f"{base_path}.pom")
        if not pom_path.exists():
            self.download(
                f"{base_path}.pom",
                pom_path,
                self.preferred_repositories_for_module(group_id, artifact_id, version),
            )

        tree = et.parse(pom_path)
        root = tree.getroot()
        parent_element = first_child(root, "parent")

        parent_model = None
        parent_group_id = text_of(parent_element, "groupId")
        parent_artifact_id = text_of(parent_element, "artifactId")
        parent_version = text_of(parent_element, "version")
        if parent_group_id and parent_artifact_id and parent_version:
            parent_model = self.load_model(parent_group_id, parent_artifact_id, parent_version)

        effective_group_id = text_of(root, "groupId") or group_id
        effective_artifact_id = text_of(root, "artifactId") or artifact_id
        effective_version = text_of(root, "version") or version
        packaging = text_of(root, "packaging") or "jar"

        properties: dict[str, str] = {}
        dependency_management: dict[tuple[str, str], str] = {}

        if parent_model is not None:
            properties.update(parent_model["properties"])
            dependency_management.update(parent_model["dependency_management"])

        properties.update(
            {
                "project.groupId": effective_group_id,
                "project.artifactId": effective_artifact_id,
                "project.version": effective_version,
                "pom.groupId": effective_group_id,
                "pom.artifactId": effective_artifact_id,
                "pom.version": effective_version,
                "groupId": effective_group_id,
                "artifactId": effective_artifact_id,
                "version": effective_version,
            }
        )

        properties_element = first_child(root, "properties")
        if properties_element is not None:
            for property_element in list(properties_element):
                property_name = property_element.tag.rsplit("}", 1)[-1]
                property_value = property_element.text.strip() if property_element.text else ""
                properties[property_name] = resolve_value(property_value, properties) or property_value

        dependency_management_element = first_child(root, "dependencyManagement")
        if dependency_management_element is not None:
            dependencies_element = first_child(dependency_management_element, "dependencies")
            if dependencies_element is not None:
                for dependency in child_elements(dependencies_element, "dependency"):
                    dm_group_id = resolve_value(text_of(dependency, "groupId"), properties)
                    dm_artifact_id = resolve_value(text_of(dependency, "artifactId"), properties)
                    dm_version = resolve_value(text_of(dependency, "version"), properties)
                    dm_scope = resolve_value(text_of(dependency, "scope"), properties) or "compile"
                    dm_type = resolve_value(text_of(dependency, "type"), properties) or "jar"

                    if not dm_group_id or not dm_artifact_id:
                        continue

                    if dm_scope == "import" and dm_type == "pom" and dm_version:
                        imported_model = self.load_model(dm_group_id, dm_artifact_id, dm_version)
                        dependency_management.update(imported_model["dependency_management"])
                        continue

                    if dm_version:
                        dependency_management[(dm_group_id, dm_artifact_id)] = dm_version

        dependencies = []
        dependencies_element = first_child(root, "dependencies")
        if dependencies_element is not None:
            for dependency in child_elements(dependencies_element, "dependency"):
                dependency_group_id = resolve_value(text_of(dependency, "groupId"), properties)
                dependency_artifact_id = resolve_value(text_of(dependency, "artifactId"), properties)
                dependency_version = resolve_value(text_of(dependency, "version"), properties)
                dependency_scope = resolve_value(text_of(dependency, "scope"), properties) or "compile"
                dependency_type = resolve_value(text_of(dependency, "type"), properties) or "jar"
                dependency_classifier = resolve_value(
                    text_of(dependency, "classifier"), properties
                )
                dependency_optional = (
                    resolve_value(text_of(dependency, "optional"), properties) == "true"
                )

                if not dependency_group_id or not dependency_artifact_id:
                    continue

                if dependency_version is None:
                    dependency_version = dependency_management.get(
                        (dependency_group_id, dependency_artifact_id)
                    )

                if dependency_version is None:
                    raise RuntimeError(
                        "Missing dependency version for "
                        f"{group_id}:{artifact_id}:{version} -> "
                        f"{dependency_group_id}:{dependency_artifact_id}"
                    )

                dependencies.append(
                    {
                        "group_id": dependency_group_id,
                        "artifact_id": dependency_artifact_id,
                        "version": dependency_version,
                        "scope": dependency_scope,
                        "type": dependency_type,
                        "classifier": dependency_classifier,
                        "optional": dependency_optional,
                    }
                )

        model = {
            "group_id": effective_group_id,
            "artifact_id": effective_artifact_id,
            "version": effective_version,
            "packaging": packaging,
            "properties": properties,
            "dependency_management": dependency_management,
            "dependencies": dependencies,
        }
        self.model_cache[cache_key] = model
        return model

    def mirror_module(
        self, group_id: str, artifact_id: str, version: str, classifier: str | None = None
    ) -> None:
        model = self.load_model(group_id, artifact_id, version)

        jar_key = (group_id, artifact_id, version, classifier)
        if model["packaging"] != "pom" and jar_key not in self.mirrored_jars:
            base_path = self.module_base_path(group_id, artifact_id, version, classifier)
            jar_path = self.repository_root / Path(f"{base_path}.jar")
            self.download(
                f"{base_path}.jar",
                jar_path,
                self.preferred_repositories_for_module(group_id, artifact_id, version),
            )
            self.mirrored_jars.add(jar_key)
            classifier_suffix = f":{classifier}" if classifier else ""
            self.log(f"mirrored {group_id}:{artifact_id}:{version}{classifier_suffix}")

        for dependency in model["dependencies"]:
            if dependency["optional"]:
                continue
            if dependency["scope"] in {"test", "provided", "system"}:
                continue
            if dependency["type"] != "jar":
                continue
            self.mirror_module(
                dependency["group_id"],
                dependency["artifact_id"],
                dependency["version"],
                dependency["classifier"],
            )

    def build(self) -> None:
        for plugin_id, version in ROOT_PLUGINS:
            implementation_group_id, implementation_artifact_id, implementation_version = (
                self.mirror_marker(plugin_id, version)
            )
            self.log(
                "marker "
                f"{plugin_id}:{version} -> "
                f"{implementation_group_id}:{implementation_artifact_id}:{implementation_version}"
            )
            self.mirror_module(
                implementation_group_id,
                implementation_artifact_id,
                implementation_version,
            )

        for group_id, artifact_id, version in EXTRA_ROOT_MODULES:
            self.log(f"extra {group_id}:{artifact_id}:{version}")
            self.mirror_module(group_id, artifact_id, version)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Seed a local Maven-layout mirror for the Gravitino root Gradle plugin classpath."
    )
    parser.add_argument(
        "--repository-root",
        default=".tmp/gradle-plugin-repo",
        help="Target Maven-layout repository path.",
    )
    parser.add_argument(
        "--verbose",
        action="store_true",
        help="Print every downloaded URL.",
    )
    parser.add_argument(
        "--coordinate",
        action="append",
        default=[],
        help="Extra Maven coordinate to mirror recursively, in groupId:artifactId:version form.",
    )
    parser.add_argument(
        "--coordinates-file",
        action="append",
        default=[],
        help="Path to a text file containing extra Maven coordinates, one per line.",
    )
    return parser.parse_args()


def parse_coordinate(raw_coordinate: str) -> tuple[str, str, str]:
    parts = [part.strip() for part in raw_coordinate.split(":")]
    if len(parts) != 3 or any(not part for part in parts):
        raise ValueError(
            f"Invalid coordinate '{raw_coordinate}'. Expected groupId:artifactId:version."
        )
    return parts[0], parts[1], parts[2]


def load_extra_coordinates(args: argparse.Namespace) -> list[tuple[str, str, str]]:
    coordinates: list[tuple[str, str, str]] = []
    seen: set[tuple[str, str, str]] = set()

    def add_coordinate(raw_coordinate: str) -> None:
        stripped = raw_coordinate.strip()
        if not stripped or stripped.startswith("#"):
            return
        coordinate = parse_coordinate(stripped)
        if coordinate not in seen:
            seen.add(coordinate)
            coordinates.append(coordinate)

    for raw_coordinate in args.coordinate:
        add_coordinate(raw_coordinate)

    for coordinates_file in args.coordinates_file:
        for line in Path(coordinates_file).read_text(encoding="utf-8").splitlines():
            add_coordinate(line)

    return coordinates


def main() -> int:
    args = parse_args()
    repository_root = Path(args.repository_root).resolve()
    repository_root.mkdir(parents=True, exist_ok=True)
    extra_coordinates = load_extra_coordinates(args)

    builder = MirrorBuilder(repository_root=repository_root, verbose=args.verbose)
    builder.build()
    for group_id, artifact_id, version in extra_coordinates:
        builder.log(f"extra {group_id}:{artifact_id}:{version}")
        builder.mirror_module(group_id, artifact_id, version)
    print(f"Seeded local Gradle mirror at {repository_root}", flush=True)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # pragma: no cover - command-line reporting path
        print(str(exc), file=sys.stderr, flush=True)
        raise SystemExit(1)
