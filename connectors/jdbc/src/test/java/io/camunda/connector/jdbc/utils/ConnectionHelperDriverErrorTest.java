/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.jdbc.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.jdbc.model.request.JdbcRequest;
import io.camunda.connector.jdbc.model.request.JdbcRequestData;
import io.camunda.connector.jdbc.model.request.SupportedDatabase;
import io.camunda.connector.jdbc.model.request.connection.UriConnection;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Properties;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A driver's own error text must not reach the job error unless it is a {@link SQLException}. */
class ConnectionHelperDriverErrorTest {

  private static final String SCHEME = "jdbc:camunda-driver-error-test:";
  private static final String SENSITIVE = "CONTENT-OF-A-RUNTIME-LOCAL-FILE";
  private static final Driver DRIVER = new FailingDriver();

  @BeforeAll
  static void registerDriver() throws SQLException {
    DriverManager.registerDriver(DRIVER);
  }

  @AfterAll
  static void deregisterDriver() throws SQLException {
    DriverManager.deregisterDriver(DRIVER);
  }

  private static UriConnection connection(String failure) {
    return new UriConnection(SCHEME + failure, null);
  }

  @Test
  void hidesTheMessageOfARuntimeExceptionForAJob() {
    var request =
        new JdbcRequest(
            SupportedDatabase.POSTGRESQL,
            connection("runtime"),
            new JdbcRequestData(false, "SELECT 1"));

    assertThatThrownBy(() -> ConnectionHelper.openConnection(request))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining(NumberFormatException.class.getName())
        .hasMessageNotContaining(SENSITIVE)
        .hasNoCause();
  }

  @Test
  void hidesTheMessageOfARuntimeExceptionForCredentialValidation() {
    assertThatThrownBy(() ->
            ConnectionHelper.openConnection(
                SupportedDatabase.POSTGRESQL, connection("runtime"), Duration.ofSeconds(1)))
        .isInstanceOf(SQLException.class)
        .hasMessageNotContaining(SENSITIVE)
        .hasNoCause();
  }

  @Test
  void passesSqlExceptionsOnUnchangedForCredentialValidation() {
    assertThatThrownBy(() ->
            ConnectionHelper.openConnection(
                SupportedDatabase.POSTGRESQL, connection("sql"), Duration.ofSeconds(1)))
        .isInstanceOfSatisfying(
            SQLException.class,
            e -> {
              assertThat(e.getSQLState()).isEqualTo("28000");
              assertThat(e.getErrorCode()).isEqualTo(18456);
              assertThat(e.getMessage()).isEqualTo("Login failed");
            });
  }

  /** Fails every connection: with a runtime exception or with an ordinary SQLException. */
  private static final class FailingDriver implements Driver {

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
      if (!acceptsURL(url)) {
        return null;
      }
      if (url.endsWith("runtime")) {
        throw new NumberFormatException("For input string: \"" + SENSITIVE + "\"");
      }
      throw new SQLException("Login failed", "28000", 18456);
    }

    @Override
    public boolean acceptsURL(String url) {
      return url != null && url.startsWith(SCHEME);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
      return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
      return 1;
    }

    @Override
    public int getMinorVersion() {
      return 0;
    }

    @Override
    public boolean jdbcCompliant() {
      return false;
    }

    @Override
    public Logger getParentLogger() {
      return Logger.getGlobal();
    }
  }
}
