package dev.snowdrop.mtool.tests.project;

import dev.snowdrop.mtool.project.build.BuildRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BuildRunnerTest {

    @TempDir
    Path project;

    @Test
    @DisplayName("A build that does not finish in time is reported as TIMEOUT and is stopped, with its child processes")
    void timeout() throws IOException {
        Path script = project.resolve("slow-build");
        // The build starts a child process that would outlive it, and records its pid
        Files.writeString(script, "#!/bin/sh\nsleep 60 &\necho $! > child.pid\nwait\n");
        assertThat(script.toFile().setExecutable(true)).isTrue();

        long start = System.nanoTime();
        BuildRunner.Result result = BuildRunner.run(project, List.of("./slow-build"), Duration.ofSeconds(1));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result.outcome()).isEqualTo(BuildRunner.Outcome.TIMEOUT);
        assertThat(result.details()).isEqualTo("timed out after 1 seconds");
        assertThat(elapsed).isLessThan(Duration.ofSeconds(30));

        long childPid = Long.parseLong(Files.readString(project.resolve("child.pid")).trim());
        assertThat(ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false))
                .as("the build's child process was stopped").isFalse();
    }
}
