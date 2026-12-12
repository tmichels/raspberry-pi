package nl.pi.radio.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RadioPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void bindsAllDefaultsWithoutConfiguredProperties() {
        contextRunner.run(context -> {
            RadioProperties properties = context.getBean(RadioProperties.class);
            assertThat(properties.playTimeout()).isEqualTo(Duration.ofSeconds(45));
            assertThat(properties.browser()).isEqualTo(new RadioProperties.Browser(
                    "all.api.radio-browser.info", "pi-radio/0.0.1",
                    Duration.ofSeconds(5), Duration.ofSeconds(5)));
            assertThat(properties.mpv()).isEqualTo(new RadioProperties.Mpv(
                    "mpv", Path.of("/tmp/mpv-radio.sock"), "", Duration.ofSeconds(5),
                    Duration.ofSeconds(5), Duration.ofSeconds(2)));
        });
    }

    @Test
    void bindsOverridesForEveryProperty() {
        contextRunner.withPropertyValues(
                "radio.play-timeout=90s",
                "radio.browser.discovery-host=example.test",
                "radio.browser.user-agent=test-radio",
                "radio.browser.discovery-timeout=6s",
                "radio.browser.request-timeout=7s",
                "radio.mpv.executable=/usr/bin/mpv",
                "radio.mpv.socket-path=/tmp/test-radio.sock",
                "radio.mpv.audio-device=alsa/test",
                "radio.mpv.process-start-timeout=8s",
                "radio.mpv.start-timeout=9s",
                "radio.mpv.ipc-timeout=3s"
        ).run(context -> {
            RadioProperties properties = context.getBean(RadioProperties.class);
            assertThat(properties.playTimeout()).isEqualTo(Duration.ofSeconds(90));
            assertThat(properties.browser()).isEqualTo(new RadioProperties.Browser(
                    "example.test", "test-radio", Duration.ofSeconds(6), Duration.ofSeconds(7)));
            assertThat(properties.mpv()).isEqualTo(new RadioProperties.Mpv(
                    "/usr/bin/mpv", Path.of("/tmp/test-radio.sock"), "alsa/test",
                    Duration.ofSeconds(8), Duration.ofSeconds(9), Duration.ofSeconds(3)));
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RadioProperties.class)
    static class PropertiesConfiguration {
    }
}
