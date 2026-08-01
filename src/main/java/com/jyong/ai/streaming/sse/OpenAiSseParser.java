package com.jyong.ai.streaming.sse;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 逐帧读取 UTF-8 Server-Sent Events 的通用解析器。
 *
 * <p>类名保留 OpenAI-compatible 调用场景的语义，但实现仅识别 SSE 行和 {@code [DONE]} 终止标记；
 * JSON 解码与上游错误对象识别由调用方负责。方法始终关闭传入流，避免取消、回调异常和提前 EOF 时泄漏连接。</p>
 */
public final class OpenAiSseParser {

    /**
     * 解析输入流中的 SSE 帧。
     *
     * @return 收到 {@code data: [DONE]} 时返回 {@code true}；取消、线程中断或提前 EOF 时返回 {@code false}
     */
    public boolean parse(InputStream input, Consumer<SseEvent> eventConsumer,
                         BooleanSupplier cancellationRequested) throws IOException {
        Objects.requireNonNull(input, "input 不能为空");
        Objects.requireNonNull(eventConsumer, "eventConsumer 不能为空");
        Objects.requireNonNull(cancellationRequested, "cancellationRequested 不能为空");

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder data = new StringBuilder();
            String line;
            while (!shouldStop(cancellationRequested) && (line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (dispatch(data, eventConsumer, cancellationRequested)) {
                        return true;
                    }
                    continue;
                }
                if (line.charAt(0) == ':') {
                    continue;
                }
                int separator = line.indexOf(':');
                if (separator <= 0 || !"data".equals(line.substring(0, separator))) {
                    continue;
                }
                String value = line.substring(separator + 1);
                if (value.startsWith(" ")) {
                    value = value.substring(1);
                }
                data.append(value).append('\n');
            }
            if (shouldStop(cancellationRequested)) {
                return false;
            }
            return dispatch(data, eventConsumer, cancellationRequested);
        }
    }

    private boolean dispatch(StringBuilder data, Consumer<SseEvent> eventConsumer,
                             BooleanSupplier cancellationRequested) {
        if (data.length() == 0 || shouldStop(cancellationRequested)) {
            data.setLength(0);
            return false;
        }
        data.setLength(data.length() - 1);
        String payload = data.toString();
        data.setLength(0);
        if ("[DONE]".equals(payload)) {
            return true;
        }
        eventConsumer.accept(new SseEvent(payload));
        return false;
    }

    private boolean shouldStop(BooleanSupplier cancellationRequested) {
        return cancellationRequested.getAsBoolean() || Thread.currentThread().isInterrupted();
    }
}
