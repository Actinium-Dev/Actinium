package com.gtnewhorizons.angelica.glsm.threading;

import java.util.Arrays;

public final class ThreadRegistry<T extends ThreadRegistry.Owned> {
    public abstract static class Owned {
        private final Thread owner = Thread.currentThread();

        public final boolean ownedByCurrentThread() {
            return owner == Thread.currentThread();
        }
    }

    private final T[] empty;
    private volatile T[] entries;
    private volatile ThreadLocal<T> local = new ThreadLocal<>();

    public ThreadRegistry(T[] empty) {
        this.empty = empty;
        entries = empty;
    }

    public T current() {
        final T[] snapshot = entries;
        if (snapshot.length == 1 && snapshot[0].ownedByCurrentThread()) return snapshot[0];
        return local.get();
    }

    public synchronized T register(T entry) {
        final Owned owned = entry;
        if (!owned.ownedByCurrentThread()) {
            throw new IllegalStateException("Entry from thread " + owned.owner.getName() + " registered on " + Thread.currentThread().getName());
        }
        if (local.get() != null) {
            throw new IllegalStateException("Thread " + Thread.currentThread().getName() + " already has a registered entry");
        }
        local.set(entry);
        final T[] previous = entries;
        final T[] next = Arrays.copyOf(previous, previous.length + 1);
        next[previous.length] = entry;
        entries = next;
        return entry;
    }

    public synchronized T release() {
        final T entry = local.get();
        if (entry == null) return null;
        local.remove();
        if (!remove(entry)) throw new IllegalStateException("Missing registered entry for " + Thread.currentThread().getName());
        return entry;
    }

    public synchronized boolean remove(T entry) {
        final T[] previous = entries;
        for (int i = 0; i < previous.length; i++) {
            if (previous[i] != entry) continue;
            final T[] next = Arrays.copyOf(previous, previous.length - 1);
            System.arraycopy(previous, i + 1, next, i, previous.length - i - 1);
            entries = next;
            return true;
        }
        return false;
    }

    public T[] snapshot() {
        return entries;
    }

    public int size() {
        return entries.length;
    }

    public synchronized void clear() {
        local = new ThreadLocal<>();
        entries = empty;
    }
}
