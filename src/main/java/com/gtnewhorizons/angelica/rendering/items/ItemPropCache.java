package com.gtnewhorizons.angelica.rendering.items;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import net.minecraft.client.renderer.block.model.IBakedModel;

import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Retains item meshes by model identity and the resolved colors of their quads.
 */
public final class ItemPropCache<V> {
    private static final int[] NO_COLORS = new int[0];
    private final IntSupplier capacity;
    private final Supplier<V> factory;
    private final Consumer<V> disposer;
    private final Object2ObjectLinkedOpenHashMap<Key, V> entries = new Object2ObjectLinkedOpenHashMap<>(64, 0.75F);
    private final Key lookup = new Key(null, NO_COLORS);
    private int modifications;

    /**
     * @param capacity entry limit, read on every insert
     * @param factory creates the value an {@link #insert} returns
     * @param disposer releases an evicted value, or {@code null} when the value owns no resource
     */
    public ItemPropCache(IntSupplier capacity, Supplier<V> factory, Consumer<V> disposer) {
        this.capacity = capacity;
        this.factory = factory;
        this.disposer = disposer;
    }

    /**
     * Returns the value captured for this model and these per quad colours.
     *
     * @param colors per quad tint of the render, compared by value
     * @return the cached value, or {@code null} when this render was never captured
     */
    public V get(IBakedModel model, int[] colors) {
        if (this.entries.isEmpty()) {
            return null;
        }
        final Key previousLast = this.entries.lastKey();
        final V value = this.entries.getAndMoveToLast(this.lookup.set(model, colors));
        if (this.entries.lastKey() != previousLast) this.modifications++;
        return value;
    }

    /**
     * Stores a new entry and returns the value the factory created for it.
     *
     * @param colors per quad tint of the render; the cache copies the array, so the caller may
     *               reuse it
     */
    public V insert(IBakedModel model, int[] colors) {
        final V value = this.factory.get();
        final Key key = new Key(model, Arrays.copyOf(colors, colors.length));
        final boolean inserted = !this.entries.containsKey(key);
        final Key previousLast = this.entries.isEmpty() ? null : this.entries.lastKey();
        this.entries.putAndMoveToLast(key, value);
        if (inserted || this.entries.lastKey() != previousLast) this.modifications++;
        if (inserted) {
            final Key eldest = this.entries.firstKey();
            if (this.entries.size() > this.capacity.getAsInt()) {
                final V eldestValue = this.entries.get(eldest);
                this.dispose(eldestValue);
                if (!this.entries.isEmpty() && this.entries.firstKey() == eldest) {
                    this.entries.removeFirst();
                    this.modifications++;
                } else if (this.entries.containsKey(eldest)) {
                    this.entries.remove(eldest);
                    this.modifications++;
                }
            }
        }
        return value;
    }

    /** Drops every entry, releasing the values through the disposer. */
    public void clear() {
        final int expectedModifications = this.modifications;
        for (var iterator = this.entries.values().iterator(); iterator.hasNext(); ) {
            if (this.modifications != expectedModifications) {
                throw new ConcurrentModificationException("Item cache changed while releasing values");
            }
            this.dispose(iterator.next());
        }
        this.modifications++;
        this.entries.clear();
        this.lookup.set(null, NO_COLORS);
    }

    public int size() {
        return this.entries.size();
    }

    private void dispose(V value) {
        if (this.disposer != null) {
            this.disposer.accept(value);
        }
    }

    /** Compares the model by identity and retains the complete resolved color array. */
    private static final class Key {
        private IBakedModel model;
        private int[] colors;
        private int hash;

        private Key(IBakedModel model, int[] colors) {
            set(model, colors);
        }

        private Key set(IBakedModel model, int[] colors) {
            this.model = model;
            this.colors = colors;
            this.hash = System.identityHashCode(model) * 31 + Arrays.hashCode(colors);
            return this;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Key)) {
                return false;
            }
            final Key other = (Key) obj;
            return this.model == other.model && Arrays.equals(this.colors, other.colors);
        }
    }
}
