/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.gravitino.lance.common.config;

import com.google.common.collect.ImmutableMap;
import java.util.Map;
import org.apache.gravitino.Config;
import org.apache.gravitino.OverwriteDefaultConfig;
import org.apache.gravitino.config.ConfigBuilder;
import org.apache.gravitino.config.ConfigConstants;
import org.apache.gravitino.config.ConfigEntry;

/** Base Lance REST configuration. */
public class LanceConfig extends Config implements OverwriteDefaultConfig {

  public static final String LANCE_CONFIG_PREFIX = "gravitino.lance-rest.";
  public static final String CONFIG_NAMESPACE_BACKEND = "namespace-backend";
  public static final String CONFIG_METALAKE = "metalake";
  public static final String CONFIG_URI = "uri";

  // ManifestStore JDBC configuration keys
  public static final String MANIFEST_STORE_JDBC_URL_KEY = "manifest-store.jdbcUrl";
  public static final String MANIFEST_STORE_JDBC_DRIVER_KEY = "manifest-store.jdbcDriver";
  public static final String MANIFEST_STORE_JDBC_USER_KEY = "manifest-store.jdbcUser";
  public static final String MANIFEST_STORE_JDBC_PASSWORD_KEY = "manifest-store.jdbcPassword";
  public static final String MANIFEST_STORE_JDBC_MAX_CONNECTIONS_KEY =
      "manifest-store.maxConnections";
  public static final String MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS_KEY =
      "manifest-store.maxWaitMillis";

  // Default ManifestStore JDBC values
  public static final String DEFAULT_MANIFEST_STORE_JDBC_URL =
      "jdbc:h2:mem:manifeststore;MODE=MySQL;DB_CLOSE_DELAY=-1";
  public static final String DEFAULT_MANIFEST_STORE_JDBC_DRIVER = "org.h2.Driver";
  public static final String DEFAULT_MANIFEST_STORE_JDBC_USER = "root";
  public static final String DEFAULT_MANIFEST_STORE_JDBC_PASSWORD = "123456";
  public static final int DEFAULT_MANIFEST_STORE_JDBC_MAX_CONNECTIONS = 10;
  public static final int DEFAULT_MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS = 1000;

  // Version Registry configuration keys
  public static final String VERSION_REGISTRY_ENABLED_KEY = "version-registry.enabled";
  public static final String VERSION_REGISTRY_AUTO_REGISTER_KEY = "version-registry.autoRegister";

  // Default Version Registry values
  public static final boolean DEFAULT_VERSION_REGISTRY_ENABLED = true;
  public static final boolean DEFAULT_VERSION_REGISTRY_AUTO_REGISTER = false;

  public static final int DEFAULT_LANCE_REST_SERVICE_HTTP_PORT = 9101;
  public static final int DEFAULT_LANCE_REST_SERVICE_HTTPS_PORT = 9533;
  public static final String GRAVITINO_NAMESPACE_BACKEND = "gravitino";
  public static final String GRAVITINO_URI = "http://localhost:8090";

  public static final ConfigEntry<String> NAMESPACE_BACKEND =
      new ConfigBuilder(CONFIG_NAMESPACE_BACKEND)
          .doc("The backend implementation for namespace operations")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(GRAVITINO_NAMESPACE_BACKEND);

  public static final ConfigEntry<String> METALAKE_NAME =
      new ConfigBuilder(GRAVITINO_NAMESPACE_BACKEND + "-" + CONFIG_METALAKE)
          .doc("The Metalake name for Lance Gravitino namespace backend")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .create();

  public static final ConfigEntry<String> NAMESPACE_BACKEND_URI =
      new ConfigBuilder(GRAVITINO_NAMESPACE_BACKEND + "-" + CONFIG_URI)
          .doc("The URI of the namespace backend, e.g., Gravitino server URI")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(GRAVITINO_URI);

  // ManifestStore JDBC configuration entries
  public static final ConfigEntry<String> MANIFEST_STORE_JDBC_URL =
      new ConfigBuilder(MANIFEST_STORE_JDBC_URL_KEY)
          .doc("The JDBC URL for ManifestStore database")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_URL);

  public static final ConfigEntry<String> MANIFEST_STORE_JDBC_DRIVER =
      new ConfigBuilder(MANIFEST_STORE_JDBC_DRIVER_KEY)
          .doc("The JDBC driver class name for ManifestStore database")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_DRIVER);

  public static final ConfigEntry<String> MANIFEST_STORE_JDBC_USER =
      new ConfigBuilder(MANIFEST_STORE_JDBC_USER_KEY)
          .doc("The JDBC user for ManifestStore database")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_USER);

  public static final ConfigEntry<String> MANIFEST_STORE_JDBC_PASSWORD =
      new ConfigBuilder(MANIFEST_STORE_JDBC_PASSWORD_KEY)
          .doc("The JDBC password for ManifestStore database")
          .version(ConfigConstants.VERSION_1_1_0)
          .stringConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_PASSWORD);

  public static final ConfigEntry<Integer> MANIFEST_STORE_JDBC_MAX_CONNECTIONS =
      new ConfigBuilder(MANIFEST_STORE_JDBC_MAX_CONNECTIONS_KEY)
          .doc("The maximum number of connections for ManifestStore database")
          .version(ConfigConstants.VERSION_1_1_0)
          .intConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_MAX_CONNECTIONS);

  public static final ConfigEntry<Integer> MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS =
      new ConfigBuilder(MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS_KEY)
          .doc("The maximum wait time in milliseconds for ManifestStore database connections")
          .version(ConfigConstants.VERSION_1_1_0)
          .intConf()
          .createWithDefault(DEFAULT_MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS);

  // Version Registry configuration entries
  public static final ConfigEntry<Boolean> VERSION_REGISTRY_ENABLED =
      new ConfigBuilder(VERSION_REGISTRY_ENABLED_KEY)
          .doc("Enable/disable Lance Table Version Registry")
          .version(ConfigConstants.VERSION_1_1_0)
          .booleanConf()
          .createWithDefault(DEFAULT_VERSION_REGISTRY_ENABLED);

  public static final ConfigEntry<Boolean> VERSION_REGISTRY_AUTO_REGISTER =
      new ConfigBuilder(VERSION_REGISTRY_AUTO_REGISTER_KEY)
          .doc("Automatically register versions after Lance SDK writes (server-side)")
          .version(ConfigConstants.VERSION_1_1_0)
          .booleanConf()
          .createWithDefault(DEFAULT_VERSION_REGISTRY_AUTO_REGISTER);

  public LanceConfig(Map<String, String> properties) {
    super(false);
    loadFromMap(properties, key -> true);
  }

  public LanceConfig() {
    super(false);
  }

  public String getNamespaceBackend() {
    return get(NAMESPACE_BACKEND);
  }

  public String getNamespaceBackendUri() {
    return get(NAMESPACE_BACKEND_URI);
  }

  public String getGravitinoMetalake() {
    return get(METALAKE_NAME);
  }

  // ManifestStore JDBC getters
  public String getManifestStoreJdbcUrl() {
    return get(MANIFEST_STORE_JDBC_URL);
  }

  public String getManifestStoreJdbcDriver() {
    return get(MANIFEST_STORE_JDBC_DRIVER);
  }

  public String getManifestStoreJdbcUser() {
    return get(MANIFEST_STORE_JDBC_USER);
  }

  public String getManifestStoreJdbcPassword() {
    return get(MANIFEST_STORE_JDBC_PASSWORD);
  }

  public int getManifestStoreJdbcMaxConnections() {
    return get(MANIFEST_STORE_JDBC_MAX_CONNECTIONS);
  }

  public int getManifestStoreJdbcMaxWaitMillis() {
    return get(MANIFEST_STORE_JDBC_MAX_WAIT_MILLIS);
  }

  // Version Registry getters
  public boolean isVersionRegistryEnabled() {
    return get(VERSION_REGISTRY_ENABLED);
  }

  public boolean isVersionRegistryAutoRegister() {
    return get(VERSION_REGISTRY_AUTO_REGISTER);
  }

  @Override
  public Map<String, String> getOverwriteDefaultConfig() {
    return ImmutableMap.of(
        ConfigConstants.WEBSERVER_HTTP_PORT,
        String.valueOf(DEFAULT_LANCE_REST_SERVICE_HTTP_PORT),
        ConfigConstants.WEBSERVER_HTTPS_PORT,
        String.valueOf(DEFAULT_LANCE_REST_SERVICE_HTTPS_PORT));
  }
}
