package nl.pi.radio.services;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
final class MpvIpcConnection implements AutoCloseable {

    private final SocketChannel socket;
    private final BufferedWriter writer;
    private final JsonMapper jsonMapper;
    private final AtomicLong requestIds = new AtomicLong();
    private final Map<Long, CompletableFuture<JsonNode>> pendingResponses = new ConcurrentHashMap<>();

    private MpvIpcConnection(SocketChannel socket, JsonMapper jsonMapper) {
        this.socket = socket;
        this.writer = new BufferedWriter(new OutputStreamWriter(Channels.newOutputStream(socket),
                StandardCharsets.UTF_8));
        this.jsonMapper = jsonMapper;
    }

    static MpvIpcConnection connect(Path socketPath, JsonMapper jsonMapper) throws IOException {
        var socket = SocketChannel.open(UnixDomainSocketAddress.of(socketPath));
        var connection = new MpvIpcConnection(socket, jsonMapper);
        Thread.ofVirtual().name("mpv-ipc-reader").start(connection::readResponses);
        return connection;
    }

    boolean isOpen() {
        return socket.isOpen();
    }

    JsonNode send(List<String> command, Duration timeout) {
        if (!isOpen()) {
            throw new MpvPlayerException("mpv IPC socket is not connected");
        }

        long requestId = requestIds.incrementAndGet();
        var response = new CompletableFuture<JsonNode>();
        pendingResponses.put(requestId, response);
        try {
            String payload = jsonMapper.writeValueAsString(Map.of("command", command, "request_id", requestId));
            synchronized (writer) {
                writer.write(payload);
                writer.newLine();
                writer.flush();
            }
            return response.get(Math.max(1, timeout.toNanos()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            throw new MpvPlayerException("Timed out waiting for mpv IPC response", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MpvPlayerException("Interrupted while waiting for mpv IPC response", exception);
        } catch (ExecutionException exception) {
            throw new MpvPlayerException("mpv IPC request failed", exception.getCause());
        } catch (IOException exception) {
            throw new MpvPlayerException("Could not send mpv IPC request", exception);
        } finally {
            pendingResponses.remove(requestId);
        }
    }

    private void readResponses() {
        var reader = new BufferedReader(new InputStreamReader(Channels.newInputStream(socket),
                StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                dispatchResponse(line);
            }
        } catch (IOException exception) {
            if (isOpen()) {
                log.warn("mpv IPC connection was closed", exception);
            }
        } finally {
            close();
        }
    }

    private void dispatchResponse(String json) {
        try {
            JsonNode response = jsonMapper.readTree(json);
            if (response.has("event")) {
                return;
            }
            JsonNode requestId = response.get("request_id");
            if (requestId != null && requestId.isIntegralNumber()) {
                var pending = pendingResponses.remove(requestId.asLong());
                if (pending != null) {
                    pending.complete(response);
                }
            }
        } catch (JacksonException exception) {
            log.warn("Ignoring malformed mpv IPC message", exception);
        }
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException exception) {
            log.debug("Could not close mpv IPC socket", exception);
        } finally {
            var failure = new MpvPlayerException("mpv IPC connection closed");
            pendingResponses.forEach((id, response) -> {
                if (pendingResponses.remove(id, response)) {
                    response.completeExceptionally(failure);
                }
            });
        }
    }
}
