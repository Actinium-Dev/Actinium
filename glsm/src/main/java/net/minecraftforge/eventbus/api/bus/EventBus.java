package net.minecraftforge.eventbus.api.bus;

import net.minecraftforge.eventbus.api.event.MutableEvent;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;

public final class EventBus<T extends MutableEvent> {
    private volatile Consumer<T>[] listeners = new Consumer[0];

    public synchronized void addListener(Consumer<T> listener) {
        final Consumer<T>[] next = Arrays.copyOf(listeners, listeners.length + 1);
        next[next.length - 1] = Objects.requireNonNull(listener);
        listeners = next;
    }

    private EventBus() {
    }

    public static <T extends MutableEvent> EventBus<T> create(Class<T> eventType) {
        return new EventBus<>();
    }

    public boolean hasListeners() {
        return listeners.length != 0;
    }

    public void post(T event) {
        var snapshot = listeners;
        for (Consumer<T> tConsumer : snapshot) {
            tConsumer.accept(event);
        }
    }

}
