/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@DisabledOnOs(OS.WINDOWS)
class ProcessRunnerTest {
  @TempDir Path scratch;

  @Test
  void acceptsExactlyTheOutputLimitAndRemovesCaptureFiles() throws Exception {
    var result =
        ProcessRunner.run(
            new ProcessBuilder("/bin/sh", "-c", "printf abcd"),
            null,
            Duration.ofSeconds(10),
            4,
            3,
            scratch);

    assertThat(result.outputTooLarge()).isFalse();
    assertThat(result.stdout()).isEqualTo("abcd".getBytes(StandardCharsets.UTF_8));
    assertThat(scratch).isEmptyDirectory();
  }

  @Test
  void oversizedOutputIsDiscardedButExitCodeAndBoundedDiagnosticsSurvive() throws Exception {
    var command = new ProcessBuilder("/bin/sh", "-c", "printf abcde; printf error >&2; exit 7");
    var result = ProcessRunner.run(command, null, Duration.ofSeconds(10), 4, 3, scratch);

    assertThat(result.outputTooLarge()).isTrue();
    assertThat(result.stdout()).isEmpty();
    assertThat(result.exitCode()).isEqualTo(7);
    assertThat(result.stderr()).isEqualTo("err");
    assertThat(scratch).isEmptyDirectory();
  }

  @Test
  void failedStartLeavesNoCaptureFiles() {
    var missing = new ProcessBuilder(scratch.resolve("missing").toString());
    assertThatThrownBy(
            () -> ProcessRunner.run(missing, null, Duration.ofSeconds(10), 4, 3, scratch))
        .isInstanceOf(ProcessRunner.NotStartedException.class);
    assertThat(scratch).isEmptyDirectory();
  }
}
