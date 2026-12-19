package nl.pi.services.journal;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

@Slf4j
@Service
public class JournalStreamService {
    private static final List<String> BASE_COMMAND = List.of("journalctl", "--no-pager", "-n", "100", "-f");
    private static final int MAX_STREAMS = 4;
    private static final int MAX_STDERR_CHARACTERS = 8192;
    private final Semaphore permits = new Semaphore(MAX_STREAMS);
    private final Set<Session> sessions = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newFixedThreadPool(MAX_STREAMS);
    private final ExecutorService stderrWorkers = new ThreadPoolExecutor(MAX_STREAMS, MAX_STREAMS,
            0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(MAX_STREAMS));
    private final ScheduledExecutorService heartbeats = Executors.newScheduledThreadPool(MAX_STREAMS);
    private final ProcessStarter processStarter;
    private final List<String> buttonListenerCommand;
    private final List<String> cdRipCommand;
    private final Supplier<SseEmitter> emitterFactory;
    private final long heartbeatIntervalMillis;
    private boolean shuttingDown;

    @Autowired
    public JournalStreamService(@Value("${pi.journal.directory:}") String directory) {
        this(command -> new ProcessBuilder(command).start(),
                () -> new SseEmitter(0L), TimeUnit.SECONDS.toMillis(5), directory);
    }

    JournalStreamService(ProcessStarter processStarter, Supplier<SseEmitter> emitterFactory) {
        this(processStarter, emitterFactory, TimeUnit.SECONDS.toMillis(15), null);
    }

    JournalStreamService(ProcessStarter processStarter, Supplier<SseEmitter> emitterFactory,
                         long heartbeatIntervalMillis) {
        this(processStarter, emitterFactory, heartbeatIntervalMillis, null);
    }

    JournalStreamService(ProcessStarter processStarter, Supplier<SseEmitter> emitterFactory,
                         long heartbeatIntervalMillis, String directory) {
        this.processStarter = processStarter;
        this.emitterFactory = emitterFactory;
        this.heartbeatIntervalMillis = heartbeatIntervalMillis;
        this.buttonListenerCommand = journalCommand(directory, "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000");
        this.cdRipCommand = journalCommand(directory, "_SYSTEMD_UNIT=cd-rip.service");
    }

    private static List<String> journalCommand(String directory, String... filters) {
        var arguments = new ArrayList<>(BASE_COMMAND);
        if (directory != null && !directory.isEmpty()) {
            arguments.add(1, "--directory=" + directory);
        }
        arguments.addAll(List.of(filters));
        return List.copyOf(arguments);
    }

    public SseEmitter streamButtonListenerLog() {
        return stream(buttonListenerCommand);
    }

    public SseEmitter streamCdRipLog() {
        return stream(cdRipCommand);
    }

    private synchronized SseEmitter stream(List<String> command) {
        if (shuttingDown || !permits.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Journalstream niet beschikbaar.");
        }
        Session session = null;
        try {
            session = new Session(emitterFactory.get());
            sessions.add(session);
            var submittedSession = session;
            session.emitter.onCompletion(session::close);
            session.emitter.onTimeout(session::close);
            session.emitter.onError(error -> submittedSession.close());
            workers.execute(() -> run(submittedSession, command));
            return session.emitter;
        } catch (RuntimeException exception) {
            if (session != null) {
                sessions.remove(session);
                session.close();
            }
            permits.release();
            throw exception;
        }
    }

    private void run(Session session, List<String> command) {
        try {
            if (session.closed.get()) {
                return;
            }
            Process process = processStarter.start(command);
            if (!session.setProcess(process)) {
                return;
            }
            var stderr = stderrWorkers.submit(() -> logStderr(process));
            sendStart(session);
            session.ready.await();
            if (session.closed.get()) {
                return;
            }
            session.setHeartbeat(heartbeats.scheduleWithFixedDelay(() -> heartbeat(session),
                    heartbeatIntervalMillis, heartbeatIntervalMillis, TimeUnit.MILLISECONDS));
            try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                readLines(session, reader);
                if (!session.closed.get()) {
                    send(session, "exit", process.waitFor());
                    try {
                        stderr.get(2, TimeUnit.SECONDS);
                    } catch (TimeoutException exception) {
                        stderr.cancel(true);
                        log.warn("Lezen van journalctl-stderr duurde te lang na procesafsluiting");
                    } catch (ExecutionException exception) {
                        log.warn("Lezen van journalctl-stderr mislukt", exception.getCause());
                    }
                }
            }
        } catch (IOException | RuntimeException exception) {
            if (!session.closed.get()) {
                log.warn("Journalstream mislukt", exception);
                sendError(session);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (!session.closed.get()) {
                sendError(session);
            }
        } finally {
            session.close();
            sessions.remove(session);
            permits.release();
            complete(session);
        }
    }

    private void readLines(Session session, BufferedReader reader) throws IOException {
        String line;
        while (!session.closed.get() && (line = reader.readLine()) != null) {
            send(session, "line", line);
        }
    }

    private void logStderr(Process process) {
        try (var reader = new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8)) {
            var buffer = new char[1024];
            int remaining = MAX_STDERR_CHARACTERS;
            int count;
            while ((count = reader.read(buffer)) != -1) {
                int logged = Math.min(count, remaining);
                if (logged > 0) {
                    log.warn("journalctl stderr: {}", new String(buffer, 0, logged));
                    remaining -= logged;
                }
            }
        } catch (IOException exception) {
            log.debug("journalctl-stderr kon niet volledig worden gelezen", exception);
        }
    }

    private void sendStart(Session session) throws IOException {
        var event = SseEmitter.event().name("start")
                .data("Journalstream gestart", new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8));
        // Spring buffert dit event tot de handler is geïnitialiseerd. Het lezen van
        // een onderdeel toont aan dat de handler het event daadwerkelijk verwerkt.
        session.emitter.send(new ReadyEvent(event, session.ready));
    }

    private void send(Session session, String event, Object data) throws IOException {
        if (!session.closed.get()) {
            session.emitter.send(SseEmitter.event().name(event)
                    .data(String.valueOf(data), new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8)));
        }
    }

    private void heartbeat(Session session) {
        try {
            if (!session.closed.get()) {
                session.emitter.send(SseEmitter.event().comment("heartbeat"));
            }
        } catch (IOException | RuntimeException exception) {
            session.close();
            complete(session);
        }
    }

    private void sendError(Session session) {
        try {
            send(session, "error", "Journalstream mislukt");
        } catch (IOException | RuntimeException exception) {
            log.debug("Journalfout kon niet naar de client worden verzonden", exception);
        }
    }

    private void complete(Session session) {
        try {
            session.emitter.complete();
        } catch (RuntimeException exception) {
            log.debug("Journalstream kon niet worden afgerond", exception);
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        shuttingDown = true;
        sessions.forEach(session -> {
            session.close();
            complete(session);
        });
        heartbeats.shutdownNow();
        stderrWorkers.shutdown();
        workers.shutdown();
    }

}
