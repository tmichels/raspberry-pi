package nl.pi.services.journal;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

final class ReadyEvent implements SseEmitter.SseEventBuilder {
    private final SseEmitter.SseEventBuilder delegate;
    private final CountDownLatch ready;

    ReadyEvent(SseEmitter.SseEventBuilder delegate, CountDownLatch ready) {
        this.delegate = delegate;
        this.ready = ready;
    }

    @Override public SseEmitter.SseEventBuilder id(String id) { delegate.id(id); return this; }
    @Override public SseEmitter.SseEventBuilder name(String name) { delegate.name(name); return this; }
    @Override public SseEmitter.SseEventBuilder reconnectTime(long time) { delegate.reconnectTime(time); return this; }
    @Override public SseEmitter.SseEventBuilder comment(String comment) { delegate.comment(comment); return this; }
    @Override public SseEmitter.SseEventBuilder data(Object data) { delegate.data(data); return this; }
    @Override public SseEmitter.SseEventBuilder data(Object data, MediaType type) {
        delegate.data(data, type);
        return this;
    }

    @Override
    public Set<ResponseBodyEmitter.DataWithMediaType> build() {
        var parts = new LinkedHashSet<ResponseBodyEmitter.DataWithMediaType>();
        for (var part : delegate.build()) {
            parts.add(new ReadyData(part.getData(), part.getMediaType(), ready));
        }
        return parts;
    }
}
