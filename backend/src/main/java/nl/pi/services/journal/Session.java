package nl.pi.services.journal;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

final class Session {
    final SseEmitter emitter;
    final AtomicBoolean closed = new AtomicBoolean();
    final CountDownLatch ready = new CountDownLatch(1);
    private Process process;
    private ScheduledFuture<?> heartbeat;

    Session(SseEmitter emitter) {
        this.emitter = emitter;
    }

    synchronized boolean setProcess(Process process) {
        if (closed.get()) {
            process.destroyForcibly();
            return false;
        }
        this.process = process;
        return true;
    }

    synchronized void close() {
        if (closed.compareAndSet(false, true)) {
            ready.countDown();
            if (heartbeat != null) {
                heartbeat.cancel(false);
            }
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    synchronized void setHeartbeat(ScheduledFuture<?> heartbeat) {
        if (closed.get()) {
            heartbeat.cancel(false);
        } else {
            this.heartbeat = heartbeat;
        }
    }
}
