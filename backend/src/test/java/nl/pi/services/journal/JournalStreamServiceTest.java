package nl.pi.services.journal;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

class JournalStreamServiceTest {
    private JournalStreamService service;

    @AfterEach
    void stopService() {
        if (service != null) {
            service.shutdown();
        }
    }

    @Test
    void sendsLinesAndExitCodeUsingTheExactFixedCommand() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        var process = processWithOutput("eerste\n\nlaatste\r\n", 7);
        var command = new AtomicReference<List<String>>();
        service = new JournalStreamService(arguments -> {
            command.set(arguments);
            return process;
        }, () -> emitter);

        assertSame(emitter, service.streamButtonListenerLog());
        verify(emitter, timeout(2000)).complete();

        assertEquals(List.of("journalctl", "--no-pager", "-n", "100", "-f",
                        "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"),
                command.get());
        assertEquals(List.of("event:start\ndata: Journalstream gestart\n\n", "event:line\ndata: eerste\n\n",
                "event:line\ndata: \n\n", "event:line\ndata: laatste\n\n", "event:exit\ndata: 7\n\n"),
                List.copyOf(events));
        verify(process).destroyForcibly();
    }

    @Test
    void omitsAnEmptyDirectoryFromTheCommand() throws Exception {
        assertCommandForDirectory("", List.of(
                "journalctl", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    @Test
    void passesContainerJournalDirectory() throws Exception {
        assertCommandForDirectory("/pi-journal", List.of(
                "journalctl", "--directory=/pi-journal", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    @Test
    void passesDirectoryWithSpacesAsOneArgument() throws Exception {
        assertCommandForDirectory("/pad met spaties/journal", List.of(
                "journalctl", "--directory=/pad met spaties/journal", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    @Test
    void streamsCdRipWithOnlyTheSystemUnitFilterAndConfiguredDirectory() throws Exception {
        var emitter = readyEmitter();
        var process = processWithOutput("", 0);
        var command = new AtomicReference<List<String>>();
        service = new JournalStreamService(arguments -> {
            command.set(arguments);
            return process;
        }, () -> emitter, TimeUnit.SECONDS.toMillis(15), "/pi-journal");

        assertSame(emitter, service.streamCdRipLog());
        verify(emitter, timeout(2000)).complete();
        assertEquals(List.of("journalctl", "--directory=/pi-journal", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_UNIT=cd-rip.service"), command.get());
    }

    @Test
    void bindsMissingEnvironmentProperty() {
        assertBoundCommand(null, List.of(
                "journalctl", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    @Test
    void bindsEmptyEnvironmentProperty() {
        assertBoundCommand("", List.of(
                "journalctl", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    @Test
    void bindsEnvironmentPropertyWithSpaces() {
        assertBoundCommand("/pad met spaties/journal", List.of(
                "journalctl", "--directory=/pad met spaties/journal", "--no-pager", "-n", "100", "-f",
                "_SYSTEMD_USER_UNIT=button-listener.service", "_UID=1000"));
    }

    private void assertBoundCommand(String directory, List<String> expected) {
        var runner = new ApplicationContextRunner()
                .withInitializer(context -> {
                    context.getEnvironment().getPropertySources().remove("systemEnvironment");
                    context.getEnvironment().getPropertySources().remove("systemProperties");
                })
                .withUserConfiguration(JournalPropertiesTestConfiguration.class);
        if (directory != null) {
            runner = runner.withPropertyValues("PI_JOURNAL_DIRECTORY=" + directory);
        }
        runner.run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(expected, ReflectionTestUtils.getField(context.getBean(JournalStreamService.class),
                    "buttonListenerCommand"));
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @PropertySource("classpath:application.properties")
    @Import(JournalStreamService.class)
    static class JournalPropertiesTestConfiguration {
    }

    private void assertCommandForDirectory(String directory, List<String> expected) throws Exception {
        var emitter = readyEmitter();
        var process = processWithOutput("", 0);
        var command = new AtomicReference<List<String>>();
        service = new JournalStreamService(arguments -> {
            command.set(arguments);
            return process;
        }, () -> emitter, TimeUnit.SECONDS.toMillis(15), directory);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        assertEquals(expected, command.get());
    }

    @Test
    void followsNewLinesUntilTheClientDisconnects() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        var output = new PipedOutputStream();
        var input = new PipedInputStream(output);
        var process = mock(Process.class);
        when(process.getInputStream()).thenReturn(input);
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.destroyForcibly()).thenAnswer(invocation -> {
            output.close();
            return process;
        });
        service = new JournalStreamService(arguments -> process, () -> emitter);

        service.streamButtonListenerLog();
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(emitter).onCompletion(callback.capture());
        verify(emitter, timeout(2000)).send(any(SseEmitter.SseEventBuilder.class));
        output.write("nieuwe regel\n".getBytes(StandardCharsets.UTF_8));
        output.flush();
        verify(emitter, timeout(2000).times(2)).send(any(SseEmitter.SseEventBuilder.class));
        assertTrue(events.contains("event:line\ndata: nieuwe regel\n\n"));

        callback.getValue().run();
        verify(process, timeout(2000)).destroyForcibly();
        verify(emitter, timeout(2000)).complete();
        assertFalse(events.stream().anyMatch(event -> event.startsWith("event:exit")));
    }

    @Test
    void reportsStartFailureAsAnSseError() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        service = new JournalStreamService(arguments -> {
            throw new IOException("start failed");
        }, () -> emitter);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        assertEquals(List.of("event:error\ndata: Journalstream mislukt\n\n"), List.copyOf(events));
    }

    @Test
    void sendsAnOversizedLineAsOneEventAndContinues() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        var process = processWithOutput("x".repeat(16_385) + "\nvolgende\n", 0);
        service = new JournalStreamService(arguments -> process, () -> emitter);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        assertEquals(List.of("event:start\ndata: Journalstream gestart\n\n",
                "event:line\ndata: " + "x".repeat(16_385) + "\n\n",
                "event:line\ndata: volgende\n\n",
                "event:exit\ndata: 0\n\n"), List.copyOf(events));
        verify(process).destroyForcibly();
    }

    @Test
    void preservesSurrogatePairsInLongLines() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        var process = processWithOutput("x".repeat(16_383) + "😀\n", 0);
        service = new JournalStreamService(arguments -> process, () -> emitter);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        assertTrue(events.contains("event:line\ndata: " + "x".repeat(16_383) + "😀\n\n"));
    }

    @Test
    void waitsForEmitterInitializationBeforeReadingOutputOrSendingHeartbeats() throws Exception {
        var emitter = spy(new SseEmitter(0L));
        var process = processWithOutput("regel\n", 0);
        service = new JournalStreamService(arguments -> process, () -> emitter, 10);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).send(any(SseEmitter.SseEventBuilder.class));
        Thread.sleep(100);
        verify(process, never()).getInputStream();
        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));
        service.shutdown();
        verify(process, timeout(2000)).destroyForcibly();
    }

    @Test
    void closingDuringStartDoesNotScheduleAHeartbeat() throws Exception {
        var emitter = mock(SseEmitter.class);
        var callback = new AtomicReference<Runnable>();
        doAnswer(invocation -> {
            callback.set(invocation.getArgument(0));
            return null;
        }).when(emitter).onCompletion(any());
        doAnswer(invocation -> {
            SseEmitter.SseEventBuilder event = invocation.getArgument(0);
            event.build().forEach(ResponseBodyEmitter.DataWithMediaType::getData);
            callback.get().run();
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        var process = processWithOutput("regel\n", 0);
        service = new JournalStreamService(arguments -> process, () -> emitter, 1);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        verify(process).destroyForcibly();
        verify(process, never()).getInputStream();
        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void springInitializationReleasesTheStream() throws Exception {
        var process = processWithOutput("regel\n", 7);
        service = new JournalStreamService(arguments -> process, () -> new SseEmitter(0L));
        var mvc = MockMvcBuilders.standaloneSetup(new StreamController(service)).build();

        var result = mvc.perform(get("/journal")).andExpect(request().asyncStarted()).andReturn();
        result.getAsyncResult(2000);
        mvc.perform(asyncDispatch(result))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("event:line\ndata: regel")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("event:exit\ndata: 7")));
        verify(process, timeout(2000)).destroyForcibly();
    }

    @Test
    void logsOnlyBoundedStderrButDrainsTheRest() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(JournalStreamService.class);
        var logged = new StringBuilder();
        var enoughLogged = new CountDownLatch(1);
        var appender = new AppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getFormattedMessage().startsWith("journalctl stderr: ")) {
                    logged.append(event.getArgumentArray()[0]);
                    if (logged.length() >= 8192) {
                        enoughLogged.countDown();
                    }
                }
            }
        };
        appender.start();
        boolean additive = logger.isAdditive();
        logger.setAdditive(false);
        logger.addAppender(appender);
        try {
            var process = processWithOutput("", 9);
            var drained = new CountDownLatch(1);
            var stderr = new ByteArrayInputStream("e".repeat(20_000).getBytes(StandardCharsets.UTF_8)) {
                @Override
                public synchronized int read(byte[] bytes, int offset, int length) {
                    int count = super.read(bytes, offset, length);
                    if (count == -1) {
                        drained.countDown();
                    }
                    return count;
                }
            };
            when(process.getErrorStream()).thenReturn(stderr);
            var emitter = readyEmitter();
            service = new JournalStreamService(arguments -> process, () -> emitter);
            service.streamButtonListenerLog();

            assertTrue(enoughLogged.await(2, TimeUnit.SECONDS));
            assertTrue(drained.await(2, TimeUnit.SECONDS));
            verify(emitter, timeout(2000)).complete();
            assertEquals(8192, logged.length());
            assertEquals(0, stderr.available());
        } finally {
            logger.detachAppender(appender);
            logger.setAdditive(additive);
            appender.stop();
        }
    }

    @Test
    void shutdownContinuesWhenAnEmitterCannotComplete() throws Exception {
        var started = new CountDownLatch(2);
        var processes = new ConcurrentLinkedQueue<Process>();
        service = new JournalStreamService(arguments -> {
            var process = mock(Process.class);
            when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
            when(process.destroyForcibly()).thenReturn(process);
            processes.add(process);
            started.countDown();
            return process;
        }, () -> {
            var emitter = mock(SseEmitter.class);
            doThrow(new IllegalStateException("completion failed")).when(emitter).complete();
            return emitter;
        });
        service.streamButtonListenerLog();
        service.streamButtonListenerLog();
        assertTrue(started.await(2, TimeUnit.SECONDS));

        service.shutdown();
        for (var process : processes) {
            verify(process, timeout(2000)).destroyForcibly();
        }
    }

    @Test
    void registrationFailureAfterCloseDoesNotReleaseTwoPermits() throws Exception {
        var failedEmitter = mock(SseEmitter.class);
        var callback = new AtomicReference<Runnable>();
        doAnswer(invocation -> {
            callback.set(invocation.getArgument(0));
            return null;
        }).when(failedEmitter).onCompletion(any());
        doAnswer(invocation -> {
            callback.get().run();
            throw new IllegalStateException("registration failed");
        }).when(failedEmitter).onTimeout(any());
        var created = new AtomicInteger();
        var process = processWithOutput("", 0);
        service = new JournalStreamService(arguments -> process,
                () -> created.getAndIncrement() == 0 ? failedEmitter : new SseEmitter(0L));

        assertThrows(IllegalStateException.class, () -> service.streamButtonListenerLog());
        for (int i = 0; i < 4; i++) {
            service.streamButtonListenerLog();
        }
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.streamButtonListenerLog()).getStatusCode());
    }

    @RestController
    @AllArgsConstructor(access = AccessLevel.PACKAGE)
    static class StreamController {
        private final JournalStreamService service;

        @GetMapping("/journal")
        SseEmitter stream() {
            return service.streamButtonListenerLog();
        }
    }

    @Test
    void continuesBeyondPreviousTotalOutputLimits() throws Exception {
        var emitter = mock(SseEmitter.class);
        var events = recordEvents(emitter);
        var process = processWithOutput(("x".repeat(450) + "\n").repeat(10_001), 0);
        service = new JournalStreamService(arguments -> process, () -> emitter);

        service.streamButtonListenerLog();
        verify(emitter, timeout(15000)).complete();
        assertEquals(10_001, events.stream().filter(event -> event.startsWith("event:line")).count());
        assertTrue(events.contains("event:exit\ndata: 0\n\n"));
        verify(process).destroyForcibly();
    }

    @Test
    void sharesTheStreamLimitAndDestroysProcessesAtShutdown() throws Exception {
        var started = new CountDownLatch(4);
        var processes = new ConcurrentLinkedQueue<Process>();
        service = new JournalStreamService(arguments -> {
            var output = new PipedOutputStream();
            var process = mock(Process.class);
            when(process.getInputStream()).thenReturn(new PipedInputStream(output));
            when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
            when(process.destroyForcibly()).thenAnswer(invocation -> {
                output.close();
                return process;
            });
            processes.add(process);
            started.countDown();
            return process;
        }, JournalStreamServiceTest::readyEmitter);

        for (int i = 0; i < 2; i++) {
            service.streamButtonListenerLog();
            service.streamCdRipLog();
        }
        assertTrue(started.await(2, TimeUnit.SECONDS));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.streamButtonListenerLog()).getStatusCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.streamCdRipLog()).getStatusCode());
        service.shutdown();
        for (var process : processes) {
            verify(process, timeout(2000)).destroyForcibly();
        }
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.streamButtonListenerLog()).getStatusCode());
    }

    @Test
    void destroysAProcessThatStartsAfterShutdown() throws Exception {
        var entered = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var process = processWithOutput("", 0);
        var emitter = mock(SseEmitter.class);
        service = new JournalStreamService(arguments -> {
            entered.countDown();
            try {
                if (!proceed.await(2, TimeUnit.SECONDS)) {
                    throw new IOException("start timed out");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException(exception);
            }
            return process;
        }, () -> emitter);

        service.streamButtonListenerLog();
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        service.shutdown();
        proceed.countDown();
        verify(process, timeout(2000)).destroyForcibly();
        verify(emitter, never()).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void stopsProcessWhenSendingToTheClientFails() throws Exception {
        var emitter = mock(SseEmitter.class);
        doThrow(new IOException("disconnected")).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        var process = processWithOutput("regel\n", 0);
        service = new JournalStreamService(arguments -> process, () -> emitter);

        service.streamButtonListenerLog();
        verify(emitter, timeout(2000)).complete();
        verify(process).destroyForcibly();
    }

    @Test
    void heartbeatDetectsAnIdleDisconnectedClient() throws Exception {
        var emitter = mock(SseEmitter.class);
        var output = new PipedOutputStream();
        var process = mock(Process.class);
        when(process.getInputStream()).thenReturn(new PipedInputStream(output));
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.destroyForcibly()).thenAnswer(invocation -> {
            output.close();
            return process;
        });
        doAnswer(invocation -> {
            SseEmitter.SseEventBuilder event = invocation.getArgument(0);
            if (event.build().stream().anyMatch(part -> part.getData().toString().contains("heartbeat"))) {
                throw new IOException("disconnected");
            }
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        service = new JournalStreamService(arguments -> process, () -> emitter, 10);

        service.streamButtonListenerLog();
        verify(process, timeout(2000)).destroyForcibly();
        verify(emitter, timeout(2000).atLeastOnce()).complete();
    }

    @Test
    void timeoutAndAsyncErrorDestroyTheProcess() throws Exception {
        var output = new PipedOutputStream();
        var process = mock(Process.class);
        when(process.getInputStream()).thenReturn(new PipedInputStream(output));
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.destroyForcibly()).thenAnswer(invocation -> {
            output.close();
            return process;
        });
        var emitter = mock(SseEmitter.class);
        recordEvents(emitter);
        service = new JournalStreamService(arguments -> process, () -> emitter);
        service.streamButtonListenerLog();
        var timeoutCallback = ArgumentCaptor.forClass(Runnable.class);
        @SuppressWarnings("unchecked")
        var errorCallback = (ArgumentCaptor<Consumer<Throwable>>) (ArgumentCaptor<?>)
                ArgumentCaptor.forClass(Consumer.class);
        verify(emitter).onTimeout(timeoutCallback.capture());
        verify(emitter).onError(errorCallback.capture());
        verify(emitter, timeout(2000)).send(any(SseEmitter.SseEventBuilder.class));

        timeoutCallback.getValue().run();
        errorCallback.getValue().accept(new IOException("client gone"));
        verify(process, timeout(2000)).destroyForcibly();
        verify(emitter, timeout(2000)).complete();
    }

    private static Process processWithOutput(String output, int exitCode) throws Exception {
        var process = mock(Process.class);
        when(process.getInputStream()).thenReturn(new ByteArrayInputStream(output.getBytes(StandardCharsets.UTF_8)));
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.waitFor()).thenReturn(exitCode);
        when(process.destroyForcibly()).thenReturn(process);
        return process;
    }

    private static SseEmitter readyEmitter() {
        var emitter = mock(SseEmitter.class);
        try {
            recordEvents(emitter);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
        return emitter;
    }

    private static ConcurrentLinkedQueue<String> recordEvents(SseEmitter emitter) throws Exception {
        var events = new ConcurrentLinkedQueue<String>();
        doAnswer(invocation -> {
            SseEmitter.SseEventBuilder event = invocation.getArgument(0);
            var text = new StringBuilder();
            for (ResponseBodyEmitter.DataWithMediaType part : event.build()) {
                text.append(part.getData());
            }
            events.add(text.toString());
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        return events;
    }
}
