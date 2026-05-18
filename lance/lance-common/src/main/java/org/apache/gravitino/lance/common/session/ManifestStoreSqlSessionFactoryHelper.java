/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not this file except in compliance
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
package org.apache.gravitino.lance.common.session;

import com.google.common.base.Preconditions;
import java.sql.SQLException;
import java.time.Duration;
import org.apache.commons.dbcp2.BasicDataSource;
import org.apache.gravitino.lance.common.config.LanceConfig;
import org.apache.gravitino.lance.common.mapper.LanceTableVersionMapper;
import org.apache.gravitino.lance.common.mapper.ManifestStoreAuditLogMapper;
import org.apache.gravitino.lance.common.mapper.ManifestStoreTableVersionMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.TransactionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ManifestStoreSqlSessionFactoryHelper maintains the MyBatis {@link SqlSessionFactory} for
 * ManifestStore database operations. It is a singleton class and should be initialized only once.
 */
public class ManifestStoreSqlSessionFactoryHelper {
  private static final Logger LOG =
      LoggerFactory.getLogger(ManifestStoreSqlSessionFactoryHelper.class);

  private static volatile SqlSessionFactory sqlSessionFactory;
  private static final ManifestStoreSqlSessionFactoryHelper INSTANCE =
      new ManifestStoreSqlSessionFactoryHelper();

  public static ManifestStoreSqlSessionFactoryHelper getInstance() {
    return INSTANCE;
  }

  private ManifestStoreSqlSessionFactoryHelper() {}

  /**
   * Initialize the SqlSessionFactory for ManifestStore.
   *
   * @param config LanceConfig object containing JDBC connection details.
   */
  public void init(LanceConfig config) {
    if (sqlSessionFactory != null) {
      return;
    }

    synchronized (ManifestStoreSqlSessionFactoryHelper.class) {
      if (sqlSessionFactory != null) {
        return;
      }

      String jdbcUrl = config.getManifestStoreJdbcUrl();
      String driverClass = config.getManifestStoreJdbcDriver();
      String user = config.getManifestStoreJdbcUser();
      String password = config.getManifestStoreJdbcPassword();
      int maxConnections = config.getManifestStoreJdbcMaxConnections();
      int maxWaitMillis = config.getManifestStoreJdbcMaxWaitMillis();

      LOG.info(
          "Initializing ManifestStore SqlSessionFactory with JDBC URL: {}, driver: {}",
          jdbcUrl,
          driverClass);

      // Initialize the data source
      BasicDataSource dataSource = new BasicDataSource();
      dataSource.setUrl(jdbcUrl);
      dataSource.setDriverClassName(driverClass);
      dataSource.setUsername(user);
      dataSource.setPassword(password);
      dataSource.setDefaultAutoCommit(false);
      dataSource.setMaxWait(Duration.ofMillis(maxWaitMillis));
      dataSource.setMaxTotal(maxConnections);
      dataSource.setMaxIdle(5);
      dataSource.setMinIdle(0);
      dataSource.setLogAbandoned(true);
      dataSource.setRemoveAbandonedOnBorrow(true);
      dataSource.setRemoveAbandonedTimeout(Duration.ofSeconds(60));
      dataSource.setTestOnBorrow(true);
      dataSource.setTestWhileIdle(true);

      // Create the transaction factory and environment
      TransactionFactory transactionFactory = new JdbcTransactionFactory();
      Environment environment = new Environment("manifeststore", transactionFactory, dataSource);

      // Initialize the configuration
      Configuration configuration = new Configuration(environment);
      // Enable underscore to camel case mapping for e_tag -> eTag conversion
      configuration.setMapUnderscoreToCamelCase(true);

      // Register ManifestStore mappers (legacy - for backward compatibility)
      configuration.addMapper(ManifestStoreTableVersionMapper.class);
      configuration.addMapper(ManifestStoreAuditLogMapper.class);
      // Register Lance Table Version mappers (new registry pattern)
      configuration.addMapper(LanceTableVersionMapper.class);

      // Create the SqlSessionFactory
      sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);

      LOG.info("ManifestStore SqlSessionFactory initialized successfully");
    }
  }

  /**
   * Initialize with raw properties for test environments.
   *
   * @param jdbcUrl JDBC URL
   * @param driverClass Driver class name
   * @param user Database user
   * @param password Database password
   */
  public void init(String jdbcUrl, String driverClass, String user, String password) {
    if (sqlSessionFactory != null) {
      return;
    }

    synchronized (ManifestStoreSqlSessionFactoryHelper.class) {
      if (sqlSessionFactory != null) {
        return;
      }

      LOG.info(
          "Initializing ManifestStore SqlSessionFactory (test mode) with JDBC URL: {}", jdbcUrl);

      BasicDataSource dataSource = new BasicDataSource();
      dataSource.setUrl(jdbcUrl);
      dataSource.setDriverClassName(driverClass);
      dataSource.setUsername(user);
      dataSource.setPassword(password);
      dataSource.setDefaultAutoCommit(false);
      dataSource.setMaxTotal(10);
      dataSource.setMaxIdle(5);
      dataSource.setMinIdle(0);

      TransactionFactory transactionFactory = new JdbcTransactionFactory();
      Environment environment =
          new Environment("manifeststore-test", transactionFactory, dataSource);

      Configuration configuration = new Configuration(environment);
      configuration.setMapUnderscoreToCamelCase(true);

      configuration.addMapper(ManifestStoreTableVersionMapper.class);
      configuration.addMapper(ManifestStoreAuditLogMapper.class);
      configuration.addMapper(LanceTableVersionMapper.class);

      sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);

      LOG.info("ManifestStore SqlSessionFactory initialized successfully (test mode)");
    }
  }

  /**
   * Get the SqlSessionFactory instance.
   *
   * @return SqlSessionFactory
   */
  public SqlSessionFactory getSqlSessionFactory() {
    Preconditions.checkState(sqlSessionFactory != null, "SqlSessionFactory is not initialized.");
    return sqlSessionFactory;
  }

  /** Close the SqlSessionFactory and release resources. */
  public void close() {
    if (sqlSessionFactory != null) {
      synchronized (ManifestStoreSqlSessionFactoryHelper.class) {
        if (sqlSessionFactory != null) {
          try {
            BasicDataSource dataSource =
                (BasicDataSource)
                    sqlSessionFactory.getConfiguration().getEnvironment().getDataSource();
            dataSource.close();
            LOG.info("ManifestStore data source closed");
          } catch (SQLException e) {
            LOG.warn("Error closing ManifestStore data source: {}", e.getMessage());
          }
          sqlSessionFactory = null;
        }
      }
    }
  }

  /**
   * Check if the SqlSessionFactory is initialized.
   *
   * @return true if initialized, false otherwise
   */
  public boolean isInitialized() {
    return sqlSessionFactory != null;
  }

  /**
   * Reset the SqlSessionFactory (for testing purposes). This allows re-initialization with
   * different configuration.
   */
  public void reset() {
    if (sqlSessionFactory != null) {
      synchronized (ManifestStoreSqlSessionFactoryHelper.class) {
        if (sqlSessionFactory != null) {
          try {
            BasicDataSource dataSource =
                (BasicDataSource)
                    sqlSessionFactory.getConfiguration().getEnvironment().getDataSource();
            dataSource.close();
            LOG.info("ManifestStore data source closed (reset)");
          } catch (SQLException e) {
            LOG.warn("Error closing ManifestStore data source during reset: {}", e.getMessage());
          }
          sqlSessionFactory = null;
        }
      }
    }
  }
}
