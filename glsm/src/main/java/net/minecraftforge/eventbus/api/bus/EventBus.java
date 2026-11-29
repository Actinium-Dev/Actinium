package net.minecraftforge.eventbus.api.bus;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraftforge.eventbus.api.event.MutableEvent;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public final class EventBus<T extends MutableEvent> {
    private volatile List<Consumer<T>> listeners = List.of();

    public synchronized void addListener(Consumer<T> listener) {
        List<Consumer<T>> next = new ObjectArrayList<>(listeners);
        next.add(Objects.requireNonNull(listener));
        listeners = List.copyOf(next);
    }

    private EventBus() {
    }

    public static <T extends MutableEvent> EventBus<T> create(Class<T> eventType) {
        return new EventBus<>();
    }

    public boolean hasListeners() {
        return !listeners.isEmpty();
    }

    public void post(T event) {
        for (Consumer<T> listener : listeners) {
            listener.accept(event);
        }
    }

}
