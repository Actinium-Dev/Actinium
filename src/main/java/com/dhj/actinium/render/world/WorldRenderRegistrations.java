package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.Registration;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Hands render-thread dispatch a selection snapshot without calling addons under the registry lock. */
final class WorldRenderRegistrations<P> {
    private final Map<String, Entry<P>> entries = new HashMap<>();
    private Selection<P> selection = new Selection<>(null, CloseReason.DEACTIVATED);
    private boolean shutdown;
    private volatile long revision;

    synchronized Registration register(String id, P provider) {
        checkOpen();
        if (Objects.requireNonNull(id, "id").isBlank()) {
            throw new IllegalArgumentException("World rendering provider id must not be blank");
        }
        Entry<P> entry = new Entry<>(id, Objects.requireNonNull(provider, "provider"));
        if (entries.putIfAbsent(id, entry) != null) {
            throw new IllegalArgumentException("World rendering provider already registered: " + id);
        }
        return () -> unregister(entry);
    }

    synchronized void activate(String id) {
        checkOpen();
        Entry<P> entry = entries.get(Objects.requireNonNull(id, "id"));
        if (entry == null) {
            throw new IllegalArgumentException("Unknown world rendering provider: " + id);
        }
        select(entry, CloseReason.REPLACED);
    }

    synchronized void deactivate() {
        select(null, CloseReason.DEACTIVATED);
    }

    private synchronized void unregister(Entry<P> entry) {
        if (entries.get(entry.id()) != entry) {
            return;
        }
        entries.remove(entry.id());
        if (selection.entry() == entry) {
            select(null, CloseReason.UNREGISTERED);
        }
    }

    synchronized void reject(Selection<P> rejected) {
        if (selection == rejected) {
            select(null, CloseReason.DEACTIVATED);
        }
    }

    synchronized void shutdown() {
        shutdown = true;
        entries.clear();
        select(null, CloseReason.SHUTDOWN);
    }

    synchronized Selection<P> selection() {
        return selection;
    }

    long revision() {
        return revision;
    }

    private void checkOpen() {
        if (shutdown) {
            throw new IllegalStateException("World rendering has been shut down");
        }
    }

    private void select(Entry<P> entry, CloseReason releaseReason) {
        if (selection.entry() != entry) {
            selection = new Selection<>(entry, releaseReason);
            revision++;
        }
    }

    record Entry<P>(String id, P provider) {
    }

    record Selection<P>(Entry<P> entry, CloseReason releaseReason) {
    }
}
