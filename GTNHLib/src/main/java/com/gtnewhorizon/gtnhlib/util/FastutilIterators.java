package com.gtnewhorizon.gtnhlib.util;

import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;

/**
 * Selects typed entry iterators through interfaces shared by supported fastutil versions.
 */
public final class FastutilIterators {

    private FastutilIterators() {
    }

    /**
     * Uses fast iteration when available and otherwise preserves the entry set's normal iteration behavior.
     * The iterator may reuse its entry; consume its key and value before advancing or removing it.
     */
    public static <K, V> ObjectIterator<Reference2ReferenceMap.Entry<K, V>> fastIterator(Reference2ReferenceMap<K, V> map) {
        ObjectSet<Reference2ReferenceMap.Entry<K, V>> entries = map.reference2ReferenceEntrySet();
        if (entries instanceof Reference2ReferenceMap.FastEntrySet<K, V> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns reference-key entries; consume each entry before advancing or removing it.
     */
    public static <K, V> ObjectIterator<Reference2ObjectMap.Entry<K, V>> fastIterator(Reference2ObjectMap<K, V> map) {
        ObjectSet<Reference2ObjectMap.Entry<K, V>> entries = map.reference2ObjectEntrySet();
        if (entries instanceof Reference2ObjectMap.FastEntrySet<K, V> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns object-key entries; consume each entry before advancing or removing it.
     */
    public static <K, V> ObjectIterator<Object2ObjectMap.Entry<K, V>> fastIterator(Object2ObjectMap<K, V> map) {
        ObjectSet<Object2ObjectMap.Entry<K, V>> entries = map.object2ObjectEntrySet();
        if (entries instanceof Object2ObjectMap.FastEntrySet<K, V> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns entries with primitive int values; consume entries before advancing or removing them.
     */
    public static <K> ObjectIterator<Object2IntMap.Entry<K>> fastIterator(Object2IntMap<K> map) {
        ObjectSet<Object2IntMap.Entry<K>> entries = map.object2IntEntrySet();
        if (entries instanceof Object2IntMap.FastEntrySet<K> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns entries with primitive boolean values; consume entries before advancing or removing them.
     */
    public static <K> ObjectIterator<Object2BooleanMap.Entry<K>> fastIterator(Object2BooleanMap<K> map) {
        ObjectSet<Object2BooleanMap.Entry<K>> entries = map.object2BooleanEntrySet();
        if (entries instanceof Object2BooleanMap.FastEntrySet<K> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns entries with primitive long values; consume entries before advancing or removing them.
     */
    public static <K> ObjectIterator<Object2LongMap.Entry<K>> fastIterator(Object2LongMap<K> map) {
        ObjectSet<Object2LongMap.Entry<K>> entries = map.object2LongEntrySet();
        if (entries instanceof Object2LongMap.FastEntrySet<K> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns entries with primitive int keys; consume entries before advancing or removing them.
     */
    public static <V> ObjectIterator<Int2ObjectMap.Entry<V>> fastIterator(Int2ObjectMap<V> map) {
        ObjectSet<Int2ObjectMap.Entry<V>> entries = map.int2ObjectEntrySet();
        if (entries instanceof Int2ObjectMap.FastEntrySet<V> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns primitive int entries; consume entries before advancing or removing them.
     */
    public static ObjectIterator<Int2IntMap.Entry> fastIterator(Int2IntMap map) {
        ObjectSet<Int2IntMap.Entry> entries = map.int2IntEntrySet();
        if (entries instanceof Int2IntMap.FastEntrySet fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns primitive int/boolean entries; consume entries before advancing or removing them.
     */
    public static ObjectIterator<Int2BooleanMap.Entry> fastIterator(Int2BooleanMap map) {
        ObjectSet<Int2BooleanMap.Entry> entries = map.int2BooleanEntrySet();
        if (entries instanceof Int2BooleanMap.FastEntrySet fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns primitive int/long entries; consume entries before advancing or removing them.
     */
    public static ObjectIterator<Int2LongMap.Entry> fastIterator(Int2LongMap map) {
        ObjectSet<Int2LongMap.Entry> entries = map.int2LongEntrySet();
        if (entries instanceof Int2LongMap.FastEntrySet fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns entries with primitive long keys; consume entries before advancing or removing them.
     */
    public static <V> ObjectIterator<Long2ObjectMap.Entry<V>> fastIterator(Long2ObjectMap<V> map) {
        ObjectSet<Long2ObjectMap.Entry<V>> entries = map.long2ObjectEntrySet();
        if (entries instanceof Long2ObjectMap.FastEntrySet<V> fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }

    /**
     * Returns primitive long/byte entries; consume entries before advancing or removing them.
     */
    public static ObjectIterator<Long2ByteMap.Entry> fastIterator(Long2ByteMap map) {
        ObjectSet<Long2ByteMap.Entry> entries = map.long2ByteEntrySet();
        if (entries instanceof Long2ByteMap.FastEntrySet fastEntries) {
            return fastEntries.fastIterator();
        }
        return entries.iterator();
    }
}
