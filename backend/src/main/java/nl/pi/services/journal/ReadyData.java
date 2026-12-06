package nl.pi.services.journal;

import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.util.concurrent.CountDownLatch;

final class ReadyData extends ResponseBodyEmitter.DataWithMediaType {
    private final CountDownLatch ready;

    ReadyData(Object data, MediaType mediaType, CountDownLatch ready) {
        super(data, mediaType);
        this.ready = ready;
    }

    @Override
    public Object getData() {
        ready.countDown();
        return super.getData();
    }
}
