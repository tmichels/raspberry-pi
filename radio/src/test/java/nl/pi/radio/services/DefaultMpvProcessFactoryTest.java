package nl.pi.radio.services;

import nl.pi.radio.config.RadioProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultMpvProcessFactoryTest {

    @TempDir
    Path tempDir;

    @Test
    void keepsTerminalLogsEnabledWithoutKeyboardInputOrRepeatedStatusLines() throws Exception {
        Path executable = tempDir.resolve("fake-mpv");
        Files.writeString(executable, "#!/bin/sh\nprintf '%s\\n' \"$@\"\n");
        assertThat(executable.toFile().setExecutable(true)).isTrue();
        var properties = new RadioProperties.Mpv(executable.toString(), tempDir.resolve("mpv.sock"), "",
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));

        Process process = new DefaultMpvProcessFactory().start(properties);
        try {
            assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
            String arguments = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(process.exitValue()).isZero();
            assertThat(arguments.lines()).contains("--no-input-terminal", "--term-status-msg=")
                    .doesNotContain("--no-terminal");
        } finally {
            process.destroyForcibly();
        }
    }
}
