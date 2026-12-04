package com.gtnewhorizons.angelica.rendering.tesr;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.util.Arrays;
import java.util.function.Function;

/** Shares immutable template resources while retaining each caller's independent lifetime. */
final class TemplateMeshRegistry<T extends TemplateMeshRegistry.Resource> {
    /** Backend resources expose their allocation and destruction without requiring a GL context here. */
    interface Resource {
        /** Returns the bytes owned by this resource, including rebuilt attributes. */
        long allocatedBytes();

        /** Releases this resource after its last template owner has retired. */
        void delete();
    }

    /** Captures every input that determines the uploaded vertex and rebuilt attribute buffers. */
    static final class Geometry {
        final int[] data;
        final int[] extended;
        final int vertexCount;
        final int drawMode;
        private final int hash;

        private Geometry(TemplateBuffer template, int[] extended, boolean copy) {
            data = copy ? template.data.clone() : template.data;
            this.extended = extended;
            vertexCount = template.vertexCount;
            drawMode = template.drawMode;
            hash = 31 * (31 * (31 * vertexCount + drawMode) + Arrays.hashCode(data)) + Arrays.hashCode(extended);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) return true;
            if (!(object instanceof Geometry other)) return false;
            return vertexCount == other.vertexCount && drawMode == other.drawMode
                && Arrays.equals(data, other.data) && Arrays.equals(extended, other.extended);
        }
    }

    private static final class Entry<T> {
        final Geometry geometry;
        final T resource;
        int owners;

        Entry(Geometry geometry, T resource) {
            this.geometry = geometry;
            this.resource = resource;
        }
    }

    private static final class Owner<T> {
        final Entry<T> entry;
        long lastUsedMs;

        Owner(Entry<T> entry, long nowMs) {
            this.entry = entry;
            lastUsedMs = nowMs;
        }
    }

    private final Object2ObjectOpenHashMap<Geometry, Entry<T>> entries = new Object2ObjectOpenHashMap<>();
    private final Reference2ObjectOpenHashMap<TemplateBuffer, Owner<T>> owners = new Reference2ObjectOpenHashMap<>();
    private final Function<Geometry, T> build;

    TemplateMeshRegistry(Function<Geometry, T> build) {
        this.build = build;
    }

    /** Looks up an already registered owner without inspecting any geometry arrays. */
    T get(TemplateBuffer template, long nowMs) {
        final Owner<T> owner = owners.get(template);
        if (owner == null) return null;
        owner.lastUsedMs = nowMs;
        return owner.entry.resource;
    }

    /** Registers a cold owner, transferring ownership of its rebuilt attribute bytes to the registry. */
    T acquire(TemplateBuffer template, int[] extended, long nowMs) {
        final T registered = get(template, nowMs);
        if (registered != null) return registered;
        final Geometry lookup = new Geometry(template, extended, false);
        Entry<T> entry = entries.get(lookup);
        if (entry == null) {
            final Geometry geometry = new Geometry(template, extended, true);
            entry = new Entry<>(geometry, build.apply(geometry));
            entries.put(geometry, entry);
        }
        owners.put(template, new Owner<>(entry, nowMs));
        entry.owners++;
        return entry.resource;
    }

    /** Removes one owner, leaving a shared resource available to its remaining owners. */
    void release(TemplateBuffer template) {
        final Owner<T> owner = owners.remove(template);
        if (owner != null) releaseEntry(owner.entry);
    }

    /** Expires individual owners so an active alias keeps the shared resource alive. */
    void sweep(long nowMs, long timeoutMs) {
        final ObjectIterator<Owner<T>> iterator = owners.values().iterator();
        while (iterator.hasNext()) {
            final Owner<T> owner = iterator.next();
            if (nowMs - owner.lastUsedMs <= timeoutMs) continue;
            iterator.remove();
            releaseEntry(owner.entry);
        }
    }

    private void releaseEntry(Entry<T> entry) {
        if (--entry.owners == 0) {
            entries.remove(entry.geometry);
            entry.resource.delete();
        }
    }

    /** Releases each unique resource once and detaches all owners. */
    void clear() {
        owners.clear();
        final ObjectIterator<Entry<T>> iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            final Entry<T> entry = iterator.next();
            iterator.remove();
            entry.resource.delete();
        }
    }

    /** Returns the number of unique uploaded resources. */
    int size() {
        return entries.size();
    }

    /** Counts shared GPU storage once regardless of its number of owners. */
    long allocatedBytes() {
        long bytes = 0;
        for (Entry<T> entry : entries.values()) bytes += entry.resource.allocatedBytes();
        return bytes;
    }
}
