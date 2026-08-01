package com.jyong.ai.streaming;

import java.io.Closeable;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 流式调用的跨线程取消控制句柄。
 *
 * <p>取消会立即关闭当前已注册资源，从而解除响应 body 上可能正在阻塞的网络读取；先取消后注册的资源
 * 也会被立即关闭。DNS、连接建立和等待响应头阶段尚不存在可注册的 {@link Closeable}，因此不能由本句柄
 * 即时中止；连接建立和等待响应头分别依赖客户端连接超时和流式读取超时，DNS 解析由 JVM/操作系统
 * resolver 控制，不能由本项目保证即时取消或严格超时。</p>
 */
public final class StreamCancellation {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<Closeable> registeredResource = new AtomicReference<>();

    /**
     * 注册当前会阻塞流处理的资源。一个流只应同时注册一个当前资源；通常在响应 body 建立后调用。
     */
    public void register(Closeable resource) {
        Objects.requireNonNull(resource, "resource 不能为空");
        if (cancelled.get()) {
            closeQuietly(resource);
            return;
        }
        Closeable previous = registeredResource.getAndSet(resource);
        if (previous != null && previous != resource) {
            closeQuietly(previous);
        }
        if (cancelled.get() && registeredResource.compareAndSet(resource, null)) {
            closeQuietly(resource);
        }
    }

    /**
     * 取消流并关闭当前资源；重复调用保持幂等。
     */
    public void cancel() {
        cancelled.set(true);
        Closeable resource = registeredResource.getAndSet(null);
        if (resource != null) {
            closeQuietly(resource);
        }
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * 在资源自然关闭后清除登记，避免控制句柄长期引用已关闭响应。
     */
    public void unregister(Closeable resource) {
        registeredResource.compareAndSet(resource, null);
    }

    private void closeQuietly(Closeable resource) {
        try {
            resource.close();
        } catch (IOException ignored) {
            // 取消已生效；关闭失败不能阻塞调用方，也不能暴露上游细节。
        }
    }
}
