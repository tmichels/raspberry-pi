package nl.pi.radio.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;
import java.time.Duration;

@ConfigurationProperties("radio")
public record RadioProperties(
        @DefaultValue("45s") Duration playTimeout,
        @DefaultValue Browser browser,
        @DefaultValue Mpv mpv
) {
    public record Browser(
            @DefaultValue("all.api.radio-browser.info") String discoveryHost,
            @DefaultValue("pi-radio/0.0.1") String userAgent,
            @DefaultValue("5s") Duration discoveryTimeout,
            @DefaultValue("5s") Duration requestTimeout
    ) {
    }

    public record Mpv(
            @DefaultValue("mpv") String executable,
            @DefaultValue("/tmp/mpv-radio.sock") Path socketPath,
            String audioDevice,
            @DefaultValue("5s") Duration processStartTimeout,
            @DefaultValue("5s") Duration startTimeout,
            @DefaultValue("2s") Duration ipcTimeout
    ) {
        public Mpv {
            audioDevice = audioDevice == null ? "" : audioDevice;
        }
    }
}
