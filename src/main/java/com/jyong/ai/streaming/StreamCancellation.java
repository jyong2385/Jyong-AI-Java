package com.jyong.ai.streaming;

import java.io.Closeable;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 流式调用的跨线程取消控制句柄。
 *
 * <p>取消会立即关闭当前已注册资源，从而解除可能正在阻塞的网络读取。先取消后注册的资源也会被立即关闭，
 * 避免取消与建立上游连接之间的竞态重新占用连接。</p>
 */
public final class StreamCancellation {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<Closeable> registeredResource = new AtomicReference<>();

    /**
     * 注册当前会阻塞流处理的资源。一个流只应同时注册一个当前资源。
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
