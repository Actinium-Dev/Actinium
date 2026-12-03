package com.gtnewhorizon.gtnhlib.util;

import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMaps;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntMaps;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongMaps;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMaps;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanMaps;
import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastutilIteratorsTest {

    private static <K, V, E> void assertMutable(Map<K, V> map, Supplier<ObjectIterator<E>> iterate,
                                                Function<E, K> readKey, Function<E, V> readValue) {
        ObjectIterator<E> iterator = iterate.get();
        E reused = null;
        int visited = 0;
        while (iterator.hasNext()) {
            E entry = iterator.next();
            if (reused != null) assertSame(reused, entry);
            reused = entry;
            K key = readKey.apply(entry);
            V value = readValue.apply(entry);
            assertTrue(map.containsKey(key));
            assertEquals(map.get(key), value);
            iterator.remove();
            assertFalse(map.containsKey(key));
            visited++;
        }
        assertEquals(2, visited);
        assertTrue(map.isEmpty());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    private static <K, V, E> void assertSingleton(Map<K, V> map, Supplier<ObjectIterator<E>> iterate,
                                                  Function<E, K> readKey, Function<E, V> readValue) {
        ObjectIterator<E> iterator = iterate.get();
        assertTrue(iterator.hasNext());
        E entry = iterator.next();
        K key = readKey.apply(entry);
        V value = readValue.apply(entry);
        assertTrue(map.containsKey(key));
        assertEquals(map.get(key), value);
        assertFalse(iterator.hasNext());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertEquals(value, map.get(key));
        assertEquals(1, map.size());
    }

    private static void assertEmpty(Map<?, ?> map, Supplier<? extends ObjectIterator<?>> iterate) {
        ObjectIterator<?> iterator = iterate.get();
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertTrue(map.isEmpty());
    }

    @Test
    void object2ObjectEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Object2ObjectOpenHashMap<String, String>();
        mutable.put("one", "first");
        mutable.put("two", "second");
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Object2ObjectMap.Entry::getKey, Object2ObjectMap.Entry::getValue);

        var singleton = Object2ObjectMaps.singleton("one", "first");
        assertFalse(singleton.object2ObjectEntrySet() instanceof Object2ObjectMap.FastEntrySet<?, ?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Object2ObjectMap.Entry::getKey, Object2ObjectMap.Entry::getValue);

        Object2ObjectMap<?, ?> empty = Object2ObjectMaps.EMPTY_MAP;
        Object emptyEntries = empty.object2ObjectEntrySet();
        assertFalse(emptyEntries instanceof Object2ObjectMap.FastEntrySet<?, ?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void object2IntEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Object2IntOpenHashMap<String>();
        mutable.put("one", 13);
        mutable.put("two", 29);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Object2IntMap.Entry::getKey, Object2IntMap.Entry::getIntValue);

        var singleton = Object2IntMaps.singleton("one", 13);
        assertFalse(singleton.object2IntEntrySet() instanceof Object2IntMap.FastEntrySet<?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Object2IntMap.Entry::getKey, Object2IntMap.Entry::getIntValue);

        Object2IntMap<?> empty = Object2IntMaps.EMPTY_MAP;
        Object emptyEntries = empty.object2IntEntrySet();
        assertFalse(emptyEntries instanceof Object2IntMap.FastEntrySet<?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void object2BooleanEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Object2BooleanOpenHashMap<String>();
        mutable.put("one", true);
        mutable.put("two", false);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Object2BooleanMap.Entry::getKey, Object2BooleanMap.Entry::getBooleanValue);

        var singleton = Object2BooleanMaps.singleton("one", true);
        assertFalse(singleton.object2BooleanEntrySet() instanceof Object2BooleanMap.FastEntrySet<?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Object2BooleanMap.Entry::getKey, Object2BooleanMap.Entry::getBooleanValue);

        Object2BooleanMap<?> empty = Object2BooleanMaps.EMPTY_MAP;
        Object emptyEntries = empty.object2BooleanEntrySet();
        assertFalse(emptyEntries instanceof Object2BooleanMap.FastEntrySet<?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void object2LongEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Object2LongOpenHashMap<String>();
        mutable.put("one", 3000000001L);
        mutable.put("two", 7000000003L);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Object2LongMap.Entry::getKey, Object2LongMap.Entry::getLongValue);

        var singleton = Object2LongMaps.singleton("one", 3000000001L);
        assertFalse(singleton.object2LongEntrySet() instanceof Object2LongMap.FastEntrySet<?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Object2LongMap.Entry::getKey, Object2LongMap.Entry::getLongValue);

        Object2LongMap<?> empty = Object2LongMaps.EMPTY_MAP;
        Object emptyEntries = empty.object2LongEntrySet();
        assertFalse(emptyEntries instanceof Object2LongMap.FastEntrySet<?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void reference2ObjectEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Reference2ObjectOpenHashMap<String, String>();
        mutable.put(new String("same"), "first");
        mutable.put(new String("same"), "second");
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Reference2ObjectMap.Entry::getKey, Reference2ObjectMap.Entry::getValue);

        var singleton = Reference2ObjectMaps.singleton(new String("same"), "first");
        assertFalse(singleton.reference2ObjectEntrySet() instanceof Reference2ObjectMap.FastEntrySet<?, ?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Reference2ObjectMap.Entry::getKey, Reference2ObjectMap.Entry::getValue);

        Reference2ObjectMap<?, ?> empty = Reference2ObjectMaps.EMPTY_MAP;
        Object emptyEntries = empty.reference2ObjectEntrySet();
        assertFalse(emptyEntries instanceof Reference2ObjectMap.FastEntrySet<?, ?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void reference2ReferenceEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Reference2ReferenceOpenHashMap<String, String>();
        mutable.put(new String("same"), new String("first"));
        mutable.put(new String("same"), new String("second"));
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Reference2ReferenceMap.Entry::getKey, Reference2ReferenceMap.Entry::getValue);

        var singleton = Reference2ReferenceMaps.singleton(new String("same"), new String("first"));
        assertFalse(singleton.reference2ReferenceEntrySet() instanceof Reference2ReferenceMap.FastEntrySet<?, ?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Reference2ReferenceMap.Entry::getKey, Reference2ReferenceMap.Entry::getValue);

        Reference2ReferenceMap<?, ?> empty = Reference2ReferenceMaps.EMPTY_MAP;
        Object emptyEntries = empty.reference2ReferenceEntrySet();
        assertFalse(emptyEntries instanceof Reference2ReferenceMap.FastEntrySet<?, ?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void int2ObjectEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Int2ObjectOpenHashMap<String>();
        mutable.put(13, "first");
        mutable.put(29, "second");
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Int2ObjectMap.Entry::getIntKey, Int2ObjectMap.Entry::getValue);

        var singleton = Int2ObjectMaps.singleton(13, "first");
        assertFalse(singleton.int2ObjectEntrySet() instanceof Int2ObjectMap.FastEntrySet<?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Int2ObjectMap.Entry::getIntKey, Int2ObjectMap.Entry::getValue);

        Int2ObjectMap<?> empty = Int2ObjectMaps.EMPTY_MAP;
        Object emptyEntries = empty.int2ObjectEntrySet();
        assertFalse(emptyEntries instanceof Int2ObjectMap.FastEntrySet<?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void int2IntEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Int2IntOpenHashMap();
        mutable.put(13, 41);
        mutable.put(29, 53);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Int2IntMap.Entry::getIntKey, Int2IntMap.Entry::getIntValue);

        var singleton = Int2IntMaps.singleton(13, 41);
        assertFalse(singleton.int2IntEntrySet() instanceof Int2IntMap.FastEntrySet);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Int2IntMap.Entry::getIntKey, Int2IntMap.Entry::getIntValue);

        Int2IntMap empty = Int2IntMaps.EMPTY_MAP;
        Object emptyEntries = empty.int2IntEntrySet();
        assertFalse(emptyEntries instanceof Int2IntMap.FastEntrySet);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void int2BooleanEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Int2BooleanOpenHashMap();
        mutable.put(13, true);
        mutable.put(29, false);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Int2BooleanMap.Entry::getIntKey, Int2BooleanMap.Entry::getBooleanValue);

        var singleton = Int2BooleanMaps.singleton(13, true);
        assertFalse(singleton.int2BooleanEntrySet() instanceof Int2BooleanMap.FastEntrySet);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Int2BooleanMap.Entry::getIntKey, Int2BooleanMap.Entry::getBooleanValue);

        Int2BooleanMap empty = Int2BooleanMaps.EMPTY_MAP;
        Object emptyEntries = empty.int2BooleanEntrySet();
        assertFalse(emptyEntries instanceof Int2BooleanMap.FastEntrySet);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void int2LongEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Int2LongOpenHashMap();
        mutable.put(13, 3000000001L);
        mutable.put(29, 7000000003L);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Int2LongMap.Entry::getIntKey, Int2LongMap.Entry::getLongValue);

        var singleton = Int2LongMaps.singleton(13, 3000000001L);
        assertFalse(singleton.int2LongEntrySet() instanceof Int2LongMap.FastEntrySet);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Int2LongMap.Entry::getIntKey, Int2LongMap.Entry::getLongValue);

        Int2LongMap empty = Int2LongMaps.EMPTY_MAP;
        Object emptyEntries = empty.int2LongEntrySet();
        assertFalse(emptyEntries instanceof Int2LongMap.FastEntrySet);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void long2ObjectEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Long2ObjectOpenHashMap<String>();
        mutable.put(3000000001L, "first");
        mutable.put(7000000003L, "second");
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Long2ObjectMap.Entry::getLongKey, Long2ObjectMap.Entry::getValue);

        var singleton = Long2ObjectMaps.singleton(3000000001L, "first");
        assertFalse(singleton.long2ObjectEntrySet() instanceof Long2ObjectMap.FastEntrySet<?>);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Long2ObjectMap.Entry::getLongKey, Long2ObjectMap.Entry::getValue);

        Long2ObjectMap<?> empty = Long2ObjectMaps.EMPTY_MAP;
        Object emptyEntries = empty.long2ObjectEntrySet();
        assertFalse(emptyEntries instanceof Long2ObjectMap.FastEntrySet<?>);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }

    @Test
    void long2ByteEntriesSupportFastRemovalAndNormalFallback() {
        var mutable = new Long2ByteOpenHashMap();
        mutable.put(3000000001L, (byte) 5);
        mutable.put(7000000003L, (byte) 9);
        assertEquals(2, mutable.size());
        assertMutable(mutable, () -> FastutilIterators.fastIterator(mutable), Long2ByteMap.Entry::getLongKey, Long2ByteMap.Entry::getByteValue);

        var singleton = Long2ByteMaps.singleton(3000000001L, (byte) 5);
        assertFalse(singleton.long2ByteEntrySet() instanceof Long2ByteMap.FastEntrySet);
        assertSingleton(singleton, () -> FastutilIterators.fastIterator(singleton), Long2ByteMap.Entry::getLongKey, Long2ByteMap.Entry::getByteValue);

        Long2ByteMap empty = Long2ByteMaps.EMPTY_MAP;
        assertFalse(empty.long2ByteEntrySet() instanceof Long2ByteMap.FastEntrySet);
        assertEmpty(empty, () -> FastutilIterators.fastIterator(empty));
    }
}
