package nl.pi.radio.services;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.config.RadioProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
final class MpvProcessManager {

    private static final long CONNECT_RETRY_NANOS = TimeUnit.MILLISECONDS.toNanos(25);

    private final RadioProperties.Mpv properties;
    private final MpvProcessFactory processFactory;
    private final JsonMapper jsonMapper;

    private volatile Session active;

    MpvProcessManager(RadioProperties properties, MpvProcessFactory processFactory, JsonMapper jsonMapper) {
        this.properties = properties.mpv();
        this.processFactory = processFactory;
        this.jsonMapper = jsonMapper;
    }

    Session current() {
        Session session = active;
        return session != null && session.isAlive() ? session : null;
    }

    synchronized Session startIfNeeded() {
        if (active != null) {
            if (!active.isAlive()) {
                onProcessExit(active);
            } else if (active.connection != null && active.connection.isOpen()) {
                return active;
            } else {
                terminate(active);
            }
        }

        try {
            Process process = processFactory.start(properties);
            Session started = new Session(process);
            active = started;
            drainOutput(process.getInputStream(), "stdout");
            drainOutput(process.getErrorStream(), "stderr");
            process.onExit().thenRun(() -> onProcessExit(started));
            started.connection = awaitConnection(process);
            log.info("mpv started and IPC connected; socket={}", properties.socketPath());
            return started;
        } catch (IOException | RuntimeException exception) {
            if (active != null) {
                try {
                    terminate(active);
                } catch (MpvPlayerException cleanupFailure) {
                    exception.addSuppressed(cleanupFailure);
                }
            }
            throw new MpvPlayerException("Could not start or connect to mpv", exception);
        }
    }

    private MpvIpcConnection awaitConnection(Process process) {
        long deadline = System.nanoTime() + properties.processStartTimeout().toNanos();
        IOException lastFailure = null;
        while (deadline - System.nanoTime() > 0) {
            if (!process.isAlive()) {
                throw new MpvPlayerException("mpv exited before its IPC socket became available");
            }
            try {
                return MpvIpcConnection.connect(properties.socketPath(), jsonMapper);
            } catch (IOException exception) {
                lastFailure = exception;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(deadline - System.nanoTime(), CONNECT_RETRY_NANOS));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new MpvPlayerException("Interrupted while waiting for mpv IPC socket", exception);
            }
        }
        throw new MpvPlayerException("Timed out waiting for mpv IPC socket", lastFailure);
    }

    synchronized void terminate(Session session) {
        if (active != session) {
            return;
        }

        session.stopping = true;
        if (session.connection != null) {
            session.connection.close();
        }
        try {
            if (session.isAlive()) {
                stopProcess(session.process);
            }
        } finally {
            if (!session.isAlive()) {
                cleanUp(session);
            }
        }
    }

    private void stopProcess(Process process) {
        long timeoutNanos = properties.ipcTimeout().toNanos();
        try {
            process.destroy();
            if (!process.waitFor(timeoutNanos, TimeUnit.NANOSECONDS)) {
                process.destroyForcibly();
                if (!process.waitFor(timeoutNanos, TimeUnit.NANOSECONDS)) {
                    throw new MpvPlayerException("Could not stop the owned mpv process");
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MpvPlayerException("Interrupted while stopping the owned mpv process", exception);
        }
    }

    synchronized void close() {
        if (active != null) {
            terminate(active);
        }
    }

    private synchronized void onProcessExit(Session session) {
        if (active == session) {
            if (!session.stopping) {
                log.warn("mpv process exited unexpectedly; exitCode={}", session.process.exitValue());
            }
            cleanUp(session);
        }
    }

    private void cleanUp(Session session) {
        if (active != session) {
            return;
        }
        if (session.connection != null) {
            session.connection.close();
            try {
                Files.deleteIfExists(properties.socketPath());
            } catch (IOException exception) {
                log.warn("Could not remove mpv IPC socket", exception);
            }
        }
        active = null;
    }

    private void drainOutput(InputStream stream, String name) {
        Thread.ofVirtual().name("mpv-" + name).start(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log.info("mpv {}: {}", name, line);
                }
            } catch (IOException exception) {
                log.warn("Could not read mpv {}", name, exception);
            }
        });
    }

    static final class Session {
        private final Process process;
        private volatile MpvIpcConnection connection;
        private boolean stopping;

        private Session(Process process) {
            this.process = process;
        }

        boolean isAlive() {
            return process.isAlive();
        }

        JsonNode send(List<String> command, Duration timeout) {
            if (!isAlive()) {
                throw new MpvPlayerException("mpv process is not running");
            }
            var ipc = connection;
            if (ipc == null) {
                throw new MpvPlayerException("mpv IPC socket is not connected");
            }
            return ipc.send(command, timeout);
        }
    }
}
