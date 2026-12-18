package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Hands render-thread dispatch a selection snapshot without calling addons under the registry lock. */
final class WorldRenderRegistrations {
    private final Map<String, Entry> entries = new HashMap<>();
    private Selection selection = new Selection(null, CloseReason.DEACTIVATED);
    private boolean shutdown;
    private volatile long revision;

    synchronized Registration register(String id, WorldRenderProvider provider) {
        checkOpen();
        if (Objects.requireNonNull(id, "id").isBlank()) {
            throw new IllegalArgumentException("World rendering provider id must not be blank");
        }
        Entry entry = new Entry(id, Objects.requireNonNull(provider, "provider"));
        if (entries.putIfAbsent(id, entry) != null) {
            throw new IllegalArgumentException("World rendering provider already registered: " + id);
        }
        return () -> unregister(entry);
    }

    synchronized void activate(String id) {
        checkOpen();
        Entry entry = entries.get(Objects.requireNonNull(id, "id"));
        if (entry == null) {
            throw new IllegalArgumentException("Unknown world rendering provider: " + id);
        }
        select(entry, CloseReason.REPLACED);
    }

    synchronized void deactivate() {
        select(null, CloseReason.DEACTIVATED);
    }

    private synchronized void unregister(Entry entry) {
        if (entries.get(entry.id()) != entry) {
            return;
        }
        entries.remove(entry.id());
        if (selection.entry() == entry) {
            select(null, CloseReason.UNREGISTERED);
        }
    }

    synchronized void reject(Selection rejected) {
        if (selection == rejected) {
            select(null, CloseReason.DEACTIVATED);
        }
    }

    synchronized void shutdown() {
        shutdown = true;
        entries.clear();
        select(null, CloseReason.SHUTDOWN);
    }

    synchronized Selection selection() {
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

    private void select(Entry entry, CloseReason releaseReason) {
        if (selection.entry() != entry) {
            selection = new Selection(entry, releaseReason);
            revision++;
        }
    }

    record Entry(String id, WorldRenderProvider provider) {
    }

    record Selection(Entry entry, CloseReason releaseReason) {
    }
}
