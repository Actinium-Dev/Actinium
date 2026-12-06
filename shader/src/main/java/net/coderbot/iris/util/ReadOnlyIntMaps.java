package net.coderbot.iris.util;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.Int2BooleanLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.AbstractObjectIterator;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Primitive map views that also reject writes through their entries.
 */
public final class ReadOnlyIntMaps {
    private ReadOnlyIntMaps() {
    }

    /**
     * Retains the source's iteration order in an isolated boolean snapshot.
     */
    public static Int2BooleanMap booleanSnapshot(Int2BooleanMap source) {
        Int2BooleanLinkedOpenHashMap snapshot = new Int2BooleanLinkedOpenHashMap(source);
        snapshot.defaultReturnValue(source.defaultReturnValue());
        return new BooleanMapImpl(snapshot);
    }

    /**
     * Exposes subsequent changes to the delegate while rejecting writes through this view.
     */
    public static <V> Int2ObjectMap<V> objectView(Int2ObjectMap<V> delegate) {
        return new ObjectMapImpl<>(delegate);
    }

    /**
     * Copies non-null values in insertion order and rejects writes through entries.
     */
    public static <V> Int2ObjectMap<V> objectSnapshot(Int2ObjectMap<V> source) {
        Int2ObjectMap<V> snapshot = new Int2ObjectLinkedOpenHashMap<>(source.size());
        for (var iterator = FastutilIterators.fastIterator(source); iterator.hasNext(); ) {
            var entry = iterator.next();
            snapshot.put(entry.getIntKey(), Objects.requireNonNull(entry.getValue()));
        }
        return objectView(snapshot);
    }

    private static <E> ObjectSet<E> readOnlyEntries(ObjectSet<E> delegate, Function<E, E> wrap) {
        return ObjectSets.unmodifiable(new AbstractObjectSet<>() {
            @Override
            public ObjectIterator<E> iterator() {
                ObjectIterator<E> iterator = delegate.iterator();
                return new AbstractObjectIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return iterator.hasNext();
                    }

                    @Override
                    public E next() {
                        return wrap.apply(iterator.next());
                    }
                };
            }

            @Override
            public int size() {
                return delegate.size();
            }

            @Override
            public boolean contains(Object value) {
                return delegate.contains(value);
            }
        });
    }

    private static final class BooleanMapImpl extends Int2BooleanMaps.UnmodifiableMap {
        private static final long serialVersionUID = 1L;

        private BooleanMapImpl(Int2BooleanMap delegate) {
            super(delegate);
        }

        @Override
        public boolean defaultReturnValue() {
            return map.defaultReturnValue();
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public ObjectSet<Map.Entry<Integer, Boolean>> entrySet() {
            return (ObjectSet) int2BooleanEntrySet();
        }

        @Override
        public Boolean putIfAbsent(Integer key, Boolean value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean remove(Object key, Object value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Boolean replace(Integer key, Boolean value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean replace(Integer key, Boolean oldValue, Boolean newValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceAll(BiFunction<? super Integer, ? super Boolean, ? extends Boolean> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Boolean computeIfAbsent(Integer key, Function<? super Integer, ? extends Boolean> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Boolean computeIfPresent(Integer key, BiFunction<? super Integer, ? super Boolean, ? extends Boolean> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Boolean compute(Integer key, BiFunction<? super Integer, ? super Boolean, ? extends Boolean> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Boolean merge(Integer key, Boolean value, BiFunction<? super Boolean, ? super Boolean, ? extends Boolean> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public IntSet keySet() {
            if (keys == null) {
                keys = ReadOnlyIntSets.view(map.keySet());
            }
            return keys;
        }

        @Override
        public ObjectSet<Int2BooleanMap.Entry> int2BooleanEntrySet() {
            if (entries == null) {
                entries = readOnlyEntries(map.int2BooleanEntrySet(), BooleanEntryImpl::new);
            }
            return entries;
        }
    }

    private static final class BooleanEntryImpl implements Int2BooleanMap.Entry {
        private final Int2BooleanMap.Entry delegate;

        private BooleanEntryImpl(Int2BooleanMap.Entry delegate) {
            this.delegate = delegate;
        }

        @Override
        public Integer getKey() {
            return getIntKey();
        }

        @Override
        public int getIntKey() {
            return delegate.getIntKey();
        }

        @Override
        public Boolean getValue() {
            return getBooleanValue();
        }

        @Override
        public boolean getBooleanValue() {
            return delegate.getBooleanValue();
        }

        @Override
        public boolean setValue(boolean value) {
            throw new UnsupportedOperationException();
        }

        @Override
        @Deprecated
        public Boolean setValue(Boolean value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean equals(Object other) {
            return delegate.equals(other);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    private static final class ObjectMapImpl<V> extends Int2ObjectMaps.UnmodifiableMap<V> {
        private static final long serialVersionUID = 1L;
        private final Int2ObjectMap<V> delegate;

        private ObjectMapImpl(Int2ObjectMap<V> delegate) {
            super(delegate);
            this.delegate = delegate;
        }

        @Override
        public V defaultReturnValue() {
            return delegate.defaultReturnValue();
        }

        @Override
        public V put(Integer key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public ObjectSet<Map.Entry<Integer, V>> entrySet() {
            return (ObjectSet) int2ObjectEntrySet();
        }

        @Override
        public V putIfAbsent(Integer key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean remove(Object key, Object value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V replace(Integer key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean replace(Integer key, V oldValue, V newValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceAll(BiFunction<? super Integer, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V computeIfAbsent(Integer key, Function<? super Integer, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V computeIfPresent(Integer key, BiFunction<? super Integer, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V compute(Integer key, BiFunction<? super Integer, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V merge(Integer key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public IntSet keySet() {
            if (keys == null) {
                keys = ReadOnlyIntSets.view(map.keySet());
            }
            return keys;
        }

        @Override
        public ObjectSet<Int2ObjectMap.Entry<V>> int2ObjectEntrySet() {
            if (entries == null) {
                entries = readOnlyEntries(delegate.int2ObjectEntrySet(), ObjectEntryImpl::new);
            }
            return entries;
        }
    }

    private static final class ObjectEntryImpl<V> implements Int2ObjectMap.Entry<V> {
        private final Int2ObjectMap.Entry<V> delegate;

        private ObjectEntryImpl(Int2ObjectMap.Entry<V> delegate) {
            this.delegate = delegate;
        }

        @Override
        public Integer getKey() {
            return getIntKey();
        }

        @Override
        public int getIntKey() {
            return delegate.getIntKey();
        }

        @Override
        public V getValue() {
            return delegate.getValue();
        }

        @Override
        public V setValue(V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean equals(Object other) {
            return delegate.equals(other);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
