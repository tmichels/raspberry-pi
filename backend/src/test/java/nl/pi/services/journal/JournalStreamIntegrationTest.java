package nl.pi.services.journal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(JournalStreamIntegrationTest.StreamTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class JournalStreamIntegrationTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private StreamFixture fixture;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void processesAnEventBufferedBeforeSpringInitializesTheEmitter() throws Exception {
        fixture.waitForBufferedStart = true;
        assertStreamCompletes();
    }

    @Test
    void processesAnEventSentAfterSpringInitializesTheEmitter() throws Exception {
        fixture.blockProcessStart = true;
        assertStreamCompletes();
    }

    private void assertStreamCompletes() throws Exception {
        String longLine = "x".repeat(16_383) + "😀" + "y".repeat(20_000);
        var process = mock(Process.class);
        when(process.getInputStream()).thenAnswer(invocation -> {
            fixture.outputRead.countDown();
            return new ByteArrayInputStream((longLine + "\r\n\nlaatste").getBytes(StandardCharsets.UTF_8));
        });
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.waitFor()).thenReturn(7);
        when(process.destroyForcibly()).thenReturn(process);
        fixture.process = process;

        var result = mvc.perform(get("/api/commands/journal/button-listener").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andReturn();
        assertEquals(0L, fixture.emitter.get().getTimeout());
        fixture.allowProcessStart.countDown();
        result.getAsyncResult(5000);
        var response = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse();
        assertEquals("event:start\ndata: Journalstream gestart\n\n"
                        + "event:line\ndata: " + longLine + "\n\n"
                        + "event:line\ndata: \n\n"
                        + "event:line\ndata: laatste\n\n"
                        + "event:exit\ndata: 7\n\n",
                response.getContentAsString(StandardCharsets.UTF_8));
        verify(process, timeout(2000)).destroyForcibly();
    }

    @TestConfiguration
    static class StreamTestConfiguration {
        @Bean
        StreamFixture streamFixture() {
            return new StreamFixture();
        }

        @Bean
        @Primary
        JournalStreamService testJournalStreamService(StreamFixture fixture) {
            return new JournalStreamService(command -> {
                try {
                    if (fixture.blockProcessStart && !fixture.allowProcessStart.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("Processtart wachtte te lang");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException(exception);
                }
                return fixture.process;
            }, () -> {
                var emitter = new TrackingEmitter(fixture.startSent);
                fixture.emitter.set(emitter);
                return emitter;
            }) {
                @Override
                public SseEmitter streamButtonListenerLog() {
                    var emitter = super.streamButtonListenerLog();
                    if (fixture.waitForBufferedStart) {
                        try {
                            if (!fixture.startSent.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Start-event niet gebufferd");
                            }
                            assertFalse(fixture.outputRead.await(150, TimeUnit.MILLISECONDS),
                                    "Uitvoer wordt gelezen voordat Spring de emitter initialiseert");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }
                    return emitter;
                }
            };
        }
    }

    static class StreamFixture {
        private final CountDownLatch startSent = new CountDownLatch(1);
        private final CountDownLatch outputRead = new CountDownLatch(1);
        private final CountDownLatch allowProcessStart = new CountDownLatch(1);
        private final AtomicReference<SseEmitter> emitter = new AtomicReference<>();
        private volatile boolean waitForBufferedStart;
        private volatile boolean blockProcessStart;
        private volatile Process process;
    }

    static class TrackingEmitter extends SseEmitter {
        private final CountDownLatch startSent;

        TrackingEmitter(CountDownLatch startSent) {
            super(0L);
            this.startSent = startSent;
        }

        @Override
        public void send(SseEventBuilder event) throws IOException {
            super.send(event);
            startSent.countDown();
        }
    }
}
