package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.content.trains.entity.Train;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** 每个运行时只在构造时登记回调。按依赖顺序释放，单项失败仍继续其余清理。 */
public final class ComponentLifecycle {
    private final List<Consumer<Train>> retired = new ArrayList<>();
    private final List<Consumer<ServerPlayer>> disconnected = new ArrayList<>();
    private final List<Consumer<ServerLevel>> unloaded = new ArrayList<>();
    private final List<Runnable> begin = new ArrayList<>();
    private final List<Runnable> finish = new ArrayList<>();
    private final List<Runnable> shutdown = new ArrayList<>();
    private boolean sealed;
    private boolean closed;

    ComponentLifecycle() {}

    private <T> void register(List<T> handlers, T handler) {
        if (sealed) throw new IllegalStateException("Train component registration has ended");
        handlers.add(handler);
    }

    public void onDetach(Consumer<Train> handler) { register(retired, handler); }
    public void onLogout(Consumer<ServerPlayer> handler) { register(disconnected, handler); }
    public void onUnload(Consumer<ServerLevel> handler) { register(unloaded, handler); }
    public void onBeginTick(Runnable handler) { register(begin, handler); }
    public void onFinishTick(Runnable handler) { register(finish, handler); }
    public void onShutdown(Runnable handler) { register(shutdown, handler); }

    void seal() { sealed = true; }

    void beginTick() {
        for (int i = 0; i < begin.size(); i++) begin.get(i).run();
    }

    void finishTick() {
        runAll(finish, Runnable::run);
    }

    void detach(Train train) {
        runAll(retired, handler -> handler.accept(train));
    }

    void logout(ServerPlayer player) {
        if (!closed) runAll(disconnected, handler -> handler.accept(player));
    }

    void unload(ServerLevel level) {
        if (!closed) runAll(unloaded, handler -> handler.accept(level));
    }

    void close() {
        if (closed) return;
        closed = true;
        runAll(shutdown, Runnable::run);
    }

    private static <T> void runAll(List<T> handlers, Consumer<T> invoke) {
        RuntimeException failure = null;
        for (int i = 0; i < handlers.size(); i++) {
            try {
                invoke.accept(handlers.get(i));
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else if (failure != exception) failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
    }
}
