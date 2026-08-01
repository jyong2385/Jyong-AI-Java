package com.jyong.ai.streaming;

import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class StreamCancellationTests {

    @Test
    void cancellationClosesTheRegisteredResource() {
        CloseTrackingResource resource = new CloseTrackingResource();
        StreamCancellation cancellation = new StreamCancellation();

        cancellation.register(resource);
        cancellation.cancel();

        assertThat(cancellation.isCancelled()).isTrue();
        assertThat(resource.closed).isTrue();
    }

    @Test
    void registeringAfterCancellationClosesTheResourceImmediately() {
        CloseTrackingResource resource = new CloseTrackingResource();
        StreamCancellation cancellation = new StreamCancellation();

        cancellation.cancel();
        cancellation.register(resource);

        assertThat(resource.closed).isTrue();
    }

    private static class CloseTrackingResource implements Closeable {
        private boolean closed;

        @Override
        public void close() throws IOException {
            closed = true;
        }
    }
}
