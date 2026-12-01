package com.dhj.actinium.render.entity;

import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

/** Indexes the protocol's bounded integer IDs without hashing or a secondary value store. */
final class EntityDataMapImpl<V> extends AbstractMap<Integer, V> implements EntityDataMap<V> {
    private static final int MAX_ID = 254;
    private static final Object[] EMPTY = new Object[0];

    private Object[] entries = EMPTY;
    private int size;
    private int modifications;
    // The reserved roll ID leaves a large gap above ordinary IDs in every entity.
    private long occupied0;
    private long occupied1;
    private long occupied2;
    private long occupied3;
    private Set<Entry<Integer, V>> entrySet;
    private Collection<V> values;

    @Override
    @SuppressWarnings("unchecked")
    public V get(int id) {
        return id >= 0 && id < entries.length ? (V) entries[id] : null;
    }

    @Override
    public V get(Object key) {
        if (!(key instanceof Integer)) return null;
        return get(((Integer) key).intValue());
    }

    @Override
    public boolean containsKey(Object key) {
        if (!(key instanceof Integer)) return false;
        final int id = (Integer) key;
        return id >= 0 && id < entries.length && (occupied(id >>> 6) & (1L << (id & 63))) != 0;
    }

    @Override
    public boolean containsValue(Object value) {
        for (int id = nextId(0); id >= 0; id = nextId(id + 1)) {
            if (Objects.equals(value, entries[id])) return true;
        }
        return false;
    }

    @Override
    public V put(Integer key, V value) {
        final int id = key;
        if (id < 0 || id > MAX_ID) throw new IllegalArgumentException("Entity data ID outside protocol range: " + id);
        if (id >= entries.length) {
            final int capacity = Math.min(MAX_ID + 1, Math.max(id + 1, Math.max(8, entries.length * 2)));
            entries = Arrays.copyOf(entries, capacity);
        }
        final V previous = get(id);
        final boolean present = (occupied(id >>> 6) & (1L << (id & 63))) != 0;
        entries[id] = value;
        if (!present) {
            size++;
            modifications++;
            markOccupied(id);
        }
        return previous;
    }

    @Override
    public V remove(Object key) {
        if (!(key instanceof Integer)) return null;
        final int id = (Integer) key;
        if (id < 0 || id >= entries.length) return null;
        final V previous = get(id);
        if ((occupied(id >>> 6) & (1L << (id & 63))) != 0) removeAt(id);
        return previous;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    @Override
    public void clear() {
        if (size == 0) return;
        Arrays.fill(entries, null);
        size = 0;
        modifications++;
        occupied0 = occupied1 = occupied2 = occupied3 = 0;
    }

    @Override
    public Set<Entry<Integer, V>> entrySet() {
        if (entrySet == null) entrySet = new Entries();
        return entrySet;
    }

    @Override
    public Collection<V> values() {
        if (values == null) values = new Values();
        return values;
    }

    private void removeAt(int id) {
        entries[id] = null;
        size--;
        modifications++;
        final long mask = ~(1L << (id & 63));
        switch (id >>> 6) {
            case 0 -> occupied0 &= mask;
            case 1 -> occupied1 &= mask;
            case 2 -> occupied2 &= mask;
            case 3 -> occupied3 &= mask;
        }
    }

    private int nextId(int start) {
        if (start > MAX_ID) return -1;
        int word = start >>> 6;
        long occupied = occupied(word) & (-1L << (start & 63));
        while (true) {
            if (occupied != 0) return (word << 6) + Long.numberOfTrailingZeros(occupied);
            if (++word == 4) return -1;
            occupied = occupied(word);
        }
    }

    private void markOccupied(int id) {
        final long bit = 1L << (id & 63);
        switch (id >>> 6) {
            case 0 -> occupied0 |= bit;
            case 1 -> occupied1 |= bit;
            case 2 -> occupied2 |= bit;
            case 3 -> occupied3 |= bit;
        }
    }

    private long occupied(int word) {
        return switch (word) {
            case 0 -> occupied0;
            case 1 -> occupied1;
            case 2 -> occupied2;
            case 3 -> occupied3;
            default -> throw new IndexOutOfBoundsException("Entity data occupancy word: " + word);
        };
    }

    private abstract class IndexedIterator<E> implements Iterator<E> {
        private int expectedModifications = modifications;
        private int next = nextId(0);
        private int previous = -1;

        @Override
        public boolean hasNext() {
            return next >= 0;
        }

        final int nextIndex() {
            checkModifications();
            if (next < 0) throw new NoSuchElementException();
            final int id = next;
            next = nextId(id + 1);
            previous = id;
            return id;
        }

        @Override
        public void remove() {
            checkModifications();
            if (previous < 0) throw new IllegalStateException("No entity data entry to remove");
            removeAt(previous);
            expectedModifications = modifications;
            previous = -1;
        }

        private void checkModifications() {
            if (expectedModifications != modifications) throw new ConcurrentModificationException();
        }
    }

    private final class ValueIterator extends IndexedIterator<V> {
        @Override
        public V next() {
            return EntityDataMapImpl.this.get(nextIndex());
        }
    }

    private final class EntryIterator extends IndexedIterator<Entry<Integer, V>> {
        @Override
        public Entry<Integer, V> next() {
            return new IndexedEntry(nextIndex());
        }
    }

    private final class IndexedEntry implements Entry<Integer, V> {
        private final Integer id;

        private IndexedEntry(int id) {
            this.id = id;
        }

        @Override
        public Integer getKey() {
            return id;
        }

        @Override
        public V getValue() {
            return EntityDataMapImpl.this.get(id.intValue());
        }

        @Override
        public V setValue(V value) {
            return put(id, value);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Map.Entry<?, ?> entry
                && id.equals(entry.getKey()) && Objects.equals(getValue(), entry.getValue());
        }

        @Override
        public int hashCode() {
            return id.hashCode() ^ Objects.hashCode(getValue());
        }

        @Override
        public String toString() {
            return id + "=" + getValue();
        }
    }

    private final class Entries extends AbstractSet<Entry<Integer, V>> {
        @Override
        public Iterator<Entry<Integer, V>> iterator() {
            return new EntryIterator();
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public boolean contains(Object value) {
            return value instanceof Map.Entry<?, ?> entry && containsKey(entry.getKey())
                && Objects.equals(get(entry.getKey()), entry.getValue());
        }

        @Override
        public boolean remove(Object value) {
            if (!contains(value)) return false;
            EntityDataMapImpl.this.remove(((Map.Entry<?, ?>) value).getKey());
            return true;
        }

        @Override
        public void clear() {
            EntityDataMapImpl.this.clear();
        }
    }

    private final class Values extends AbstractCollection<V> {
        @Override
        public Iterator<V> iterator() {
            return new ValueIterator();
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public boolean contains(Object value) {
            return containsValue(value);
        }

        @Override
        public void clear() {
            EntityDataMapImpl.this.clear();
        }
    }
}
