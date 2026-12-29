package nl.pi.radio.services;

import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.RadioState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class MpvPlayerTest {

    private static final JsonMapper MAPPER = new JsonMapper();

    @TempDir
    Path tempDir;

    @Test
    void sendsLoadReplaceAndPollsImmediatelyAfterLoadConfirmation() {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("mpv.sock"), request -> {
            String command = commandName(request);
            if ("get_property".equals(command)) {
                return response(request, "success", false);
            }
            return response(request, "success", null);
        });
        MpvPlayer player = player(factory, Duration.ofSeconds(2), Duration.ofMillis(200));
        long start = System.nanoTime();

        assertThat(player.play("https://stream.test/radio")).isEqualTo(RadioState.PLAYING);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        assertThat(factory.commands()).containsSubsequence(
                List.of("loadfile", "https://stream.test/radio", "replace"),
                List.of("get_property", "core-idle"));
        assertThat(factory.requests().getFirst().get("request_id").asLong()).isPositive();
        player.close();
    }

    @Test
    void reusesTheSameProcessAfterAConfirmedStop() {
        AtomicInteger startCount = new AtomicInteger();
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("reuse.sock"), request ->
                response(request, "success", false), startCount);
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(200));
        try {
            player.stop();
            assertThat(startCount.get()).isZero();

            assertThat(player.play("https://stream.test/one")).isEqualTo(RadioState.PLAYING);
            player.stop();
            assertThat(player.isRunning()).isTrue();
            assertThat(player.play("https://stream.test/two")).isEqualTo(RadioState.PLAYING);

            assertThat(startCount.get()).isEqualTo(1);
            assertThat(factory.commands()).containsSubsequence(
                    List.of("loadfile", "https://stream.test/one", "replace"),
                    List.of("stop"),
                    List.of("loadfile", "https://stream.test/two", "replace"));
        } finally {
            player.close();
        }
    }

    @Test
    void stopsPollingAtTheConfiguredStationDeadlineAndRemainsWithinBound(CapturedOutput output) {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("deadline.sock"), request -> {
            if ("stop".equals(commandName(request))) {
                return response(request, "success", null);
            }
            if ("get_property".equals(commandName(request))) {
                return response(request, "success", true);
            }
            return response(request, "success", null);
        });
        MpvPlayer player = player(factory, Duration.ofMillis(350), Duration.ofMillis(100));
        long start = System.nanoTime();

        assertThat(player.play("https://stream.test/never-starts")).isEqualTo(RadioState.STOPPED);

        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
        assertThat(factory.commands().stream().filter(command -> command.equals(List.of("get_property", "core-idle"))))
                .hasSize(1);
        assertThat(factory.commands()).contains(List.of("stop"));
        assertThat(output.getOut()).contains("mpv playback did not start within PT0.35S")
                .contains("stream=https://stream.test/never-starts")
                .contains("last core-idle response=")
                .contains("\"data\":true");
        player.close();
    }

    @Test
    void returnsStoppedWhenMpvRejectsTheStream() {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("rejected.sock"), request ->
                response(request, "loadfile".equals(commandName(request)) ? "error" : "success", null));
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(100));
        try {
            assertThat(player.play("https://stream.test/rejected")).isEqualTo(RadioState.STOPPED);
            assertThat(factory.commands()).contains(List.of("stop"))
                    .doesNotContain(List.of("get_property", "core-idle"));
        } finally {
            player.close();
        }
    }

    @Test
    void boundsWaitingForTheStartupSocket() {
        FakeProcess process = new FakeProcess(null);
        MpvProcessFactory noSocketFactory = properties -> process;
        RadioProperties properties = new RadioProperties(Duration.ofSeconds(2),
                new RadioProperties.Browser("unused.test", "test", Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new RadioProperties.Mpv("fake-mpv", tempDir.resolve("missing.sock"), "",
                        Duration.ofMillis(120), Duration.ofSeconds(1), Duration.ofMillis(100)));
        MpvPlayer player = new MpvPlayer(properties, new MpvProcessManager(properties, noSocketFactory, MAPPER));
        long start = System.nanoTime();

        assertThatThrownBy(() -> player.play("https://stream.test/live"))
                .isInstanceOf(MpvPlayerException.class)
                .hasMessageContaining("Could not start or connect");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        assertThat(process.isAlive()).isFalse();
    }

    @Test
    void terminatesOnlyItsOwnProcessWhenStopIsNotConfirmed() throws Exception {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("stop-fallback.sock"), request -> {
            if ("stop".equals(commandName(request))) {
                return null;
            }
            if ("get_property".equals(commandName(request))) {
                return response(request, "success", false);
            }
            return response(request, "success", null);
        });
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(80));
        player.play("https://stream.test/live");
        FakeProcess ownProcess = factory.lastProcess();

        player.stop();

        assertThat(ownProcess.isAlive()).isFalse();
        assertThat(ownProcess.destroyCount.get()).isEqualTo(1);
        assertThat(player.isRunning()).isFalse();
        assertThat(tempDir.resolve("stop-fallback.sock")).doesNotExist();
    }

    @Test
    void returnsOnlyNonBlankMediaTitlesWithoutTrimmingTheValue() {
        List<Object> titles = new ArrayList<>(List.of("  Live title  ", "", "   "));
        titles.add(null);
        AtomicInteger index = new AtomicInteger();
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("title.sock"), request -> {
            if ("media-title".equals(propertyName(request))) {
                Object title = titles.get(index.getAndIncrement());
                return response(request, "success", title);
            }
            return response(request, "success", false);
        });
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(100));
        player.play("https://stream.test/live");

        assertThat(player.mediaTitle()).isEqualTo("  Live title  ");
        assertThat(player.mediaTitle()).isNull();
        assertThat(player.mediaTitle()).isNull();
        assertThat(player.mediaTitle()).isNull();
        player.close();
    }

    @Test
    void returnsMetadataFromMpv() {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("metadata.sock"), request -> {
            if ("metadata".equals(propertyName(request))) {
                return response(request, "success",
                        Map.of("title", "Live title", "artist", "Live artist"));
            }
            return response(request, "success", false);
        });
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(100));
        player.play("https://stream.test/live");

        assertThat(player.metadata()).containsOnly(
                Map.entry("title", "Live title"), Map.entry("artist", "Live artist"));
        player.close();
    }

    @Test
    void observesProcessLossAndStartsAgainOnlyForTheNextPlayRequest() throws Exception {
        AtomicInteger startCount = new AtomicInteger();
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("loss.sock"), request -> {
            if ("get_property".equals(commandName(request))) {
                return response(request, "success", false);
            }
            return response(request, "success", null);
        }, startCount);
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(100));
        assertThat(player.play("https://stream.test/one")).isEqualTo(RadioState.PLAYING);

        factory.lastProcess().crash();
        assertThat(factory.lastProcess().exited.await(1, TimeUnit.SECONDS)).isTrue();
        await(() -> !player.isRunning());
        assertThat(player.mediaTitle()).isNull();
        player.stop();
        assertThat(startCount.get()).isEqualTo(1);

        assertThat(player.play("https://stream.test/two")).isEqualTo(RadioState.PLAYING);
        assertThat(startCount.get()).isEqualTo(2);
        player.close();
    }

    @Test
    void removesOwnedSocketOnClose() {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("cleanup.sock"), request ->
                response(request, "success", null));
        MpvPlayer player = player(factory, Duration.ofSeconds(1), Duration.ofMillis(100));
        player.play("https://stream.test/live");
        assertThat(tempDir.resolve("cleanup.sock")).exists();

        player.close();

        assertThat(tempDir.resolve("cleanup.sock")).doesNotExist();
        assertThat(factory.lastProcess().isAlive()).isFalse();
    }

    @Test
    void springInjectsProcessManagerAndClosesOwnedProcess() {
        FakeMpvFactory factory = new FakeMpvFactory(tempDir.resolve("spring.sock"), request ->
                response(request, "success", false));
        RadioProperties properties = new RadioProperties(Duration.ofSeconds(2),
                new RadioProperties.Browser("unused.test", "test", Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new RadioProperties.Mpv("fake-mpv", factory.socketPath, "",
                        Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofMillis(100)));

        new ApplicationContextRunner()
                .withBean(RadioProperties.class, () -> properties)
                .withBean(MpvProcessFactory.class, () -> factory)
                .withBean(JsonMapper.class, () -> MAPPER)
                .withUserConfiguration(MpvProcessManager.class, MpvPlayer.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(MpvPlayer.class).play("https://stream.test/live"))
                            .isEqualTo(RadioState.PLAYING);
                    assertThat(factory.lastProcess().isAlive()).isTrue();
                });

        assertThat(factory.lastProcess().isAlive()).isFalse();
    }

    private MpvPlayer player(FakeMpvFactory factory, Duration stationTimeout, Duration ipcTimeout) {
        RadioProperties properties = new RadioProperties(Duration.ofSeconds(2),
                new RadioProperties.Browser("unused.test", "test", Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new RadioProperties.Mpv("fake-mpv", factory.socketPath, "",
                        Duration.ofSeconds(1), stationTimeout, ipcTimeout));
        return new MpvPlayer(properties, new MpvProcessManager(properties, factory, MAPPER));
    }

    private static JsonNode response(JsonNode request, String error, Object data) {
        Map<String, Object> response = data == null
                ? Map.of("request_id", request.get("request_id").asLong(), "error", error)
                : Map.of("request_id", request.get("request_id").asLong(), "error", error, "data", data);
        return MAPPER.valueToTree(response);
    }

    private static String commandName(JsonNode request) {
        return request.get("command").get(0).asString();
    }

    private static String propertyName(JsonNode request) {
        return request.get("command").size() > 1 ? request.get("command").get(1).asString() : "";
    }

    private static void await(Check check) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (System.nanoTime() < deadline) {
            if (check.ok()) {
                return;
            }
            Thread.sleep(10);
        }
        assertThat(check.ok()).isTrue();
    }

    @FunctionalInterface
    private interface Check {
        boolean ok();
    }

    private static final class FakeMpvFactory implements MpvProcessFactory {
        private final Path socketPath;
        private final Function<JsonNode, JsonNode> responder;
        private final AtomicInteger startCount;
        private final List<JsonNode> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        private volatile FakeProcess lastProcess;

        private FakeMpvFactory(Path socketPath, Function<JsonNode, JsonNode> responder) {
            this(socketPath, responder, new AtomicInteger());
        }

        private FakeMpvFactory(Path socketPath, Function<JsonNode, JsonNode> responder, AtomicInteger startCount) {
            this.socketPath = socketPath;
            this.responder = responder;
            this.startCount = startCount;
        }

        @Override
        public Process start(RadioProperties.Mpv properties) throws java.io.IOException {
            startCount.incrementAndGet();
            FilesSupport.delete(socketPath);
            ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            server.bind(UnixDomainSocketAddress.of(socketPath));
            FakeProcess process = new FakeProcess(server);
            lastProcess = process;
            Thread.ofVirtual().start(() -> serve(server, process));
            return process;
        }

        private void serve(ServerSocketChannel server, FakeProcess process) {
            try (SocketChannel client = server.accept();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(
                         Channels.newInputStream(client), StandardCharsets.UTF_8));
                 BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                         Channels.newOutputStream(client), StandardCharsets.UTF_8))) {
                process.client = client;
                String line;
                while ((line = reader.readLine()) != null) {
                    JsonNode request = MAPPER.readTree(line);
                    requests.add(request);
                    // Een event vóór het antwoord mag een lopende request niet voltooien.
                    writer.write("{\"event\":\"file-loaded\"}");
                    writer.newLine();
                    writer.flush();
                    JsonNode reply = responder.apply(request);
                    if (reply != null) {
                        writer.write(MAPPER.writeValueAsString(reply));
                        writer.newLine();
                        writer.flush();
                    }
                }
            } catch (Exception ignored) {
                // Sluiten van het fake proces/socket is onderdeel van de testfixture.
            }
        }

        private List<JsonNode> requests() {
            return requests;
        }

        private List<List<String>> commands() {
            return requests.stream().map(request -> {
                List<String> command = new ArrayList<>();
                request.get("command").forEach(value -> command.add(value.asString()));
                return command;
            }).toList();
        }

        private FakeProcess lastProcess() {
            return lastProcess;
        }
    }

    private static final class FakeProcess extends Process {
        private final ServerSocketChannel server;
        private final CountDownLatch exited = new CountDownLatch(1);
        private final CompletableFuture<Process> exitFuture = new CompletableFuture<>();
        private final AtomicInteger destroyCount = new AtomicInteger();
        private volatile boolean alive = true;
        private volatile SocketChannel client;

        private FakeProcess(ServerSocketChannel server) {
            this.server = server;
        }

        @Override
        public OutputStream getOutputStream() {
            return OutputStream.nullOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public int waitFor() throws InterruptedException {
            exited.await();
            return 0;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return exited.await(timeout, unit);
        }

        @Override
        public int exitValue() {
            if (alive) {
                throw new IllegalThreadStateException();
            }
            return 0;
        }

        @Override
        public void destroy() {
            destroyCount.incrementAndGet();
            crash();
        }

        @Override
        public Process destroyForcibly() {
            crash();
            return this;
        }

        @Override
        public boolean isAlive() {
            return alive;
        }

        @Override
        public CompletableFuture<Process> onExit() {
            return exitFuture;
        }

        private void crash() {
            if (!alive) {
                return;
            }
            alive = false;
            try {
                if (server != null) {
                    server.close();
                }
                if (client != null) {
                    client.close();
                }
            } catch (java.io.IOException ignored) {
            }
            exited.countDown();
            exitFuture.complete(this);
        }
    }

    private static final class FilesSupport {
        private static void delete(Path path) throws java.io.IOException {
            java.nio.file.Files.deleteIfExists(path);
        }
    }
}
