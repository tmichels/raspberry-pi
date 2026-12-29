package nl.pi.radio.services;

import jakarta.annotation.PreDestroy;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.RadioState;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@AllArgsConstructor
@Slf4j
public class MpvPlayer {

    private final RadioProperties properties;
    private final MpvProcessManager processManager;

    /**
     * Laadt een stream en wacht maximaal de ingestelde stationdeadline tot mpv
     * meldt dat de speler niet langer idle is.
     * Geeft PLAYING terug bij succes en anders STOPPED.
     */
    public RadioState play(String url) {
        var session = processManager.startIfNeeded();
        try {
            if (loadAndWait(session, url)) {
                return RadioState.PLAYING;
            }
        } catch (MpvPlayerException exception) {
            try {
                stop(session);
            } catch (MpvPlayerException stopException) {
                exception.addSuppressed(stopException);
            }
            throw exception;
        }
        stop(session);
        return RadioState.STOPPED;
    }

    private boolean loadAndWait(MpvProcessManager.Session session, String url) {
        long deadline = System.nanoTime() + properties.mpv().startTimeout().toNanos();
        JsonNode loadResponse = session.send(List.of("loadfile", url, "replace"), remaining(deadline));
        if (!isSuccess(loadResponse)) {
            log.warn("mpv rejected loadfile for stream={}: {}", url, loadResponse);
            return false;
        }

        JsonNode lastIdleResponse = null;
        long remainingNanos;
        while ((remainingNanos = deadline - System.nanoTime()) > 0) {
            JsonNode idleResponse = session.send(List.of("get_property", "core-idle"),
                    Duration.ofNanos(remainingNanos));
            lastIdleResponse = idleResponse;
            JsonNode data = idleResponse.get("data");
            if (isSuccess(idleResponse) && data != null && data.isBoolean() && !data.asBoolean()) {
                return true;
            }
            sleepUntilNextPoll(deadline);
        }
        log.warn("mpv playback did not start within {} for stream={}; last core-idle response={}",
                properties.mpv().startTimeout(), url, lastIdleResponse);
        return false;
    }

    public void stop() {
        var session = processManager.current();
        if (session != null) {
            stop(session);
        }
    }

    private void stop(MpvProcessManager.Session session) {
        if (!session.isAlive()) {
            return;
        }
        try {
            JsonNode response = session.send(List.of("stop"), properties.mpv().ipcTimeout());
            if (isSuccess(response)) {
                return;
            }
            log.warn("mpv did not confirm stop; terminating owned process: {}", response);
        } catch (MpvPlayerException exception) {
            log.warn("mpv stop IPC failed; terminating owned process", exception);
        }
        processManager.terminate(session);
    }

    public String mediaTitle() {
        JsonNode data = property("media-title");
        if (data == null || !data.isString()) {
            return null;
        }
        String title = data.asString();
        return title.isBlank() ? null : title;
    }

    public Map<String, String> metadata() {
        JsonNode data = property("metadata");
        if (data == null || !data.isObject()) {
            return null;
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        data.properties().forEach(entry -> metadata.put(entry.getKey(), entry.getValue().asString()));
        return metadata;
    }

    private JsonNode property(String name) {
        var session = processManager.current();
        if (session == null) {
            return null;
        }
        try {
            JsonNode response = session.send(List.of("get_property", name), properties.mpv().ipcTimeout());
            JsonNode data = response.get("data");
            if (!isSuccess(response) || data == null) {
                return null;
            }
            return data;
        } catch (MpvPlayerException exception) {
            log.warn("Could not read mpv property {}", name, exception);
            return null;
        }
    }

    public boolean isRunning() {
        return processManager.current() != null;
    }

    @PreDestroy
    public void close() {
        processManager.close();
    }

    private boolean isSuccess(JsonNode response) {
        JsonNode error = response.get("error");
        return error != null && "success".equals(error.asString());
    }

    private void sleepUntilNextPoll(long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            return;
        }
        try {
            TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.SECONDS.toNanos(1)));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MpvPlayerException("Interrupted while waiting for mpv", exception);
        }
    }

    private Duration remaining(long deadline) {
        return Duration.ofNanos(Math.max(1, deadline - System.nanoTime()));
    }
}
