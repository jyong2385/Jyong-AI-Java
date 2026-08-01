package com.jyong.ai.streaming.sse;

import com.jyong.ai.streaming.StreamCancellation;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiSseParserTests {

    @Test
    void combinesLfDataLinesAndIgnoresSseMetadata() throws Exception {
        List<SseEvent> events = new ArrayList<>();

        boolean completed = parser().parse(resource("sse-lf.txt"), events::add, new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).extracting(SseEvent::getData)
                .containsExactly("first fragment\nsecond fragment", "next event");
    }

    @Test
    void acceptsCrLfEventBoundaries() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        byte[] crlfBytes = new String(bytes("sse-crlf.txt"), StandardCharsets.UTF_8)
                .replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);

        assertThat(crlfBytes).containsSequence((byte) '\r', (byte) '\n');
        boolean completed = parser().parse(new ByteArrayInputStream(crlfBytes), events::add,
                new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).extracting(SseEvent::getData)
                .containsExactly("CRLF event", "second CRLF event");
    }

    @Test
    void reconstructsLinesSplitAcrossNetworkReads() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        byte[] bytes = "data: split\ndata: payload\n\ndata: [DONE]\n\n"
                .getBytes(StandardCharsets.UTF_8);

        boolean completed = parser().parse(new OneByteAtATimeInputStream(bytes), events::add,
                new StreamCancellation());

        assertThat(completed).isTrue();
        assertThat(events).extracting(SseEvent::getData).containsExactly("split\npayload");
    }

    @Test
    void stopsAtDoneAndClosesTheInputStream() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        CloseTrackingInputStream input = new CloseTrackingInputStream(bytes("sse-done.txt"));

        boolean completed = parser().parse(input, events::add, new StreamCancellation());

        assertThat(completed).isTrue();
        assertThat(events).extracting(SseEvent::getData).containsExactly("alpha");
        assertThat(input.closed).isTrue();
    }

    @Test
    void reportsPrematureEofWithoutDoneAndClosesTheInputStream() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        CloseTrackingInputStream input = new CloseTrackingInputStream(bytes("sse-premature-eof.txt"));

        boolean completed = parser().parse(input, events::add, new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).isEmpty();
        assertThat(input.closed).isTrue();
    }

    @Test
    void doesNotTreatDoneWithoutAnEventTerminatorAsCompletion() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        CloseTrackingInputStream input = new CloseTrackingInputStream("data: [DONE]\n"
                .getBytes(StandardCharsets.UTF_8));

        boolean completed = parser().parse(input, events::add, new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).isEmpty();
        assertThat(input.closed).isTrue();
    }

    @Test
    void ignoresMalformedAndNonDataFieldsWithoutInterpretingPayload() throws Exception {
        List<SseEvent> events = new ArrayList<>();

        boolean completed = parser().parse(resource("sse-malformed.txt"), events::add,
                new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).extracting(SseEvent::getData).containsExactly("valid payload");
    }

    @Test
    void stopsWhenCancelledAndClosesTheInputStream() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        StreamCancellation cancellation = new StreamCancellation();
        CloseTrackingInputStream input = new CloseTrackingInputStream(
                "data: first\n\ndata: second\n\n".getBytes(StandardCharsets.UTF_8));

        boolean completed = parser().parse(input, event -> {
            events.add(event);
            cancellation.cancel();
        }, cancellation);

        assertThat(completed).isFalse();
        assertThat(events).extracting(SseEvent::getData).containsExactly("first");
        assertThat(input.closed).isTrue();
    }

    @Test
    void stopsWhenTheReadingThreadIsInterruptedAndClosesTheInputStream() throws Exception {
        CloseTrackingInputStream input = new CloseTrackingInputStream(
                "data: ignored\\n\\n".getBytes(StandardCharsets.UTF_8));
        Thread.currentThread().interrupt();

        try {
            boolean completed = parser().parse(input, event -> {
                throw new AssertionError("已中断时不应发送事件");
            }, new StreamCancellation());

            assertThat(completed).isFalse();
            assertThat(input.closed).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void closesTheInputStreamWhenEventConsumerFails() {
        CloseTrackingInputStream input = new CloseTrackingInputStream(
                "data: first\n\n".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> parser().parse(input, event -> {
            throw new IllegalStateException("observer unavailable");
        }, new StreamCancellation())).isInstanceOf(IllegalStateException.class)
                .hasMessage("observer unavailable");
        assertThat(input.closed).isTrue();
    }

    @Test
    void acceptsDataFieldWithoutColonAsAnEmptyValue() throws Exception {
        List<SseEvent> events = new ArrayList<>();
        byte[] bytes = "data\n\n: end\n".getBytes(StandardCharsets.UTF_8);

        boolean completed = parser().parse(new ByteArrayInputStream(bytes), events::add,
                new StreamCancellation());

        assertThat(completed).isFalse();
        assertThat(events).extracting(SseEvent::getData).containsExactly("");
    }

    @Test
    void closesTheInputStreamAndPropagatesNonCancellationReadFailures() {
        FailingInputStream input = new FailingInputStream();

        assertThatThrownBy(() -> parser().parse(input, event -> { }, new StreamCancellation()))
                .isInstanceOf(IOException.class).hasMessage("read failed");
        assertThat(input.closed).isTrue();
    }

    @Test
    void cancellationClosesABlockedReadAndEndsParsingPromptly() throws Exception {
        BlockingInputStream input = new BlockingInputStream();
        StreamCancellation cancellation = new StreamCancellation();
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<Boolean> result = executor.submit(
                    () -> parser().parse(input, event -> { }, cancellation));
            assertThat(input.awaitReadStarted()).isTrue();

            cancellation.cancel();

            assertThat(result.get(1, TimeUnit.SECONDS)).isFalse();
            assertThat(input.closed).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    private OpenAiSseParser parser() {
        return new OpenAiSseParser();
    }

    private InputStream resource(String file) throws IOException {
        return new ClassPathResource("test-data/streaming-chat/" + file).getInputStream();
    }

    private byte[] bytes(String file) throws IOException {
        try (InputStream input = resource(file)) {
            return StreamUtils.copyToByteArray(input);
        }
    }

    private static class OneByteAtATimeInputStream extends InputStream {
        private final byte[] bytes;
        private int position;

        private OneByteAtATimeInputStream(byte[] bytes) {
            this.bytes = Arrays.copyOf(bytes, bytes.length);
        }

        @Override
        public int read() {
            return position < bytes.length ? bytes[position++] & 0xff : -1;
        }
    }

    private static class CloseTrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        private CloseTrackingInputStream(byte[] bytes) {
            super(bytes);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    private static class FailingInputStream extends InputStream {
        private boolean closed;

        @Override
        public int read() throws IOException {
            throw new IOException("read failed");
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static class BlockingInputStream extends InputStream {
        private final CountDownLatch readStarted = new CountDownLatch(1);
        private boolean closed;

        @Override
        public synchronized int read() throws IOException {
            readStarted.countDown();
            while (!closed) {
                try {
                    wait();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("read interrupted", exception);
                }
            }
            throw new IOException("stream closed");
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }

        private boolean awaitReadStarted() throws InterruptedException {
            return readStarted.await(1, TimeUnit.SECONDS);
        }
    }
}
