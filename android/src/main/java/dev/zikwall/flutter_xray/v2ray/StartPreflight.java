package dev.zikwall.flutter_xray.v2ray;

import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/**
 * One outstanding package lookup per engine. Start, cancel and completion run
 * on the platform thread. The worker never mutates the connection or starts a service.
 */
final class StartPreflight<T> {
    interface Lookup<T> { T run(); }
    interface Reply<T> {
        void ready(T value);
        void failed(RuntimeException error);
        void cancelled();
    }

    private final Executor worker;
    private final Executor platform;
    private FutureTask<Void> task;
    private Reply<T> pending;

    StartPreflight(Executor worker, Executor platform) {
        this.worker = worker;
        this.platform = platform;
    }

    boolean busy() {
        return pending != null;
    }

    void submit(Lookup<T> lookup, Reply<T> reply) {
        if (busy()) {
            throw new IllegalStateException("A VPN start is pending");
        }
        pending = reply;
        task = new FutureTask<>(() -> {
            T value;
            try {
                value = lookup.run();
            } catch (RuntimeException error) {
                platform.execute(() -> {
                    if (take(reply)) reply.failed(error);
                });
                return null;
            }
            platform.execute(() -> {
                if (take(reply)) reply.ready(value);
            });
            return null;
        });
        try {
            worker.execute(task);
        } catch (RuntimeException error) {
            if (take(reply)) reply.failed(error);
        }
    }

    void cancel() {
        if (pending == null) return;
        Reply<T> reply = pending;
        task.cancel(true);
        take(reply);
        reply.cancelled();
    }

    private boolean take(Reply<T> reply) {
        if (pending != reply) return false;
        task = null;
        pending = null;
        return true;
    }
}
