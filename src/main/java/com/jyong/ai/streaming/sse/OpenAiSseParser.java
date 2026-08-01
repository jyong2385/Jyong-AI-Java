package com.jyong.ai.streaming.sse;

import com.jyong.ai.streaming.StreamCancellation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 逐帧读取 UTF-8 Server-Sent Events 的通用解析器。
 *
 * <p>类名保留 OpenAI-compatible 调用场景的语义，但实现仅识别 SSE 行和 {@code [DONE]} 终止标记；
 * JSON 解码与上游错误对象识别由调用方负责。方法始终关闭传入流，避免取消、回调异常和提前 EOF 时泄漏连接。
 * 线程中断只在读取前和事件边界被检查；解除阻塞读取必须调用 {@link StreamCancellation#cancel()}。</p>
 */
public final class OpenAiSseParser {

    /**
     * 解析输入流中的 SSE 帧。
     *
     * @return 收到 {@code data: [DONE]} 时返回 {@code true}；取消、线程中断或提前 EOF 时返回 {@code false}
     */
    public boolean parse(InputStream input, Consumer<SseEvent> eventConsumer,
                         StreamCancellation cancellation) throws IOException {
        Objects.requireNonNull(input, "input 不能为空");
        Objects.requireNonNull(eventConsumer, "eventConsumer 不能为空");
        Objects.requireNonNull(cancellation, "cancellation 不能为空");

        cancellation.register(input);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            if (shouldStop(cancellation)) {
                return false;
            }
            StringBuilder data = new StringBuilder();
            String line;
            while (!shouldStop(cancellation) && (line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (dispatch(data, eventConsumer, cancellation)) {
                        return true;
                    }
                    continue;
                }
                if (line.charAt(0) == ':') {
                    continue;
                }
                int separator = line.indexOf(':');
                if (!"data".equals(line) && (separator <= 0 || !"data".equals(line.substring(0, separator)))) {
                    continue;
                }
                String value = separator < 0 ? "" : line.substring(separator + 1);
                if (value.startsWith(" ")) {
                    value = value.substring(1);
                }
                data.append(value).append('\n');
            }
            if (shouldStop(cancellation)) {
                return false;
            }
            return false;
        } catch (IOException exception) {
            if (shouldStop(cancellation)) {
                return false;
            }
            throw exception;
        } finally {
            cancellation.unregister(input);
        }
    }

    private boolean dispatch(StringBuilder data, Consumer<SseEvent> eventConsumer,
                             StreamCancellation cancellation) {
        if (data.length() == 0 || shouldStop(cancellation)) {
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

    private boolean shouldStop(StreamCancellation cancellation) {
        return cancellation.isCancelled() || Thread.currentThread().isInterrupted();
    }
}
