/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.runtime.bundle;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.runtime.healthcheck.HealthCheckCommand;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HealthCheckCommandTest {
  @ParameterizedTest
  @CsvSource({"200, 0", "204, 1", "503, 1"})
  void reportsReadinessThroughTheProcessExitCode(int httpStatus, int expectedExit)
      throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/custom/ready",
        exchange -> {
          try (exchange) {
            exchange.sendResponseHeaders(httpStatus, -1);
          }
        });
    server.start();
    try {
      var command = HealthCheckCommand.class;
      var classpath = Path.of(command.getProtectionDomain().getCodeSource().getLocation().toURI());
      var builder =
          new ProcessBuilder(
              Path.of(System.getProperty("java.home"), "bin", "java").toString(),
              "-cp",
              classpath.toString(),
              command.getName());
      builder
          .environment()
          .put(
              "HEALTHCHECK_URL",
              "http://127.0.0.1:" + server.getAddress().getPort() + "/custom/ready");
      var process = builder.start();
      try {
        assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isEqualTo(expectedExit);
        if (expectedExit != 0) {
          try (var error = process.errorReader()) {
            assertThat(error.lines())
                .contains("Health check failed with HTTP status: " + httpStatus);
          }
        }
      } finally {
        process.destroyForcibly();
      }
    } finally {
      server.stop(0);
    }
  }
}
