package com.dhj.actinium.render.entity;

import org.junit.jupiter.api.Test;

import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityDataMapTest {
    @Test
    void primitiveReadsShareUpdatesFromTheBoxedMapAndItsViews() {
        final EntityDataMap<String> entries = new EntityDataMapImpl<>();
        final Map<Integer, String> boxed = entries;
        assertNull(entries.get(0));
        boxed.put(0, "flags");
        boxed.put(254, "roll");
        assertEquals("flags", entries.get(0));
        assertEquals("roll", entries.get(254));
        boxed.replaceAll((id, value) -> value + " changed");
        assertEquals("flags changed", entries.get(0));
        assertEquals("roll changed", entries.get(254));
        boxed.keySet().remove(0);
        assertNull(entries.get(0));
        boxed.clear();
        assertNull(entries.get(254));
        assertNull(entries.get(-1));
        assertNull(entries.get(255));
    }

    @Test
    void nullEntryReplacementPreservesIterationAndRemovalUpdatesPresence() {
        final Map<Integer, String> entries = new EntityDataMapImpl<>();
        for (int id : new int[] {0, 64, 128, 192, 254}) {
            entries.put(id, null);
            final Iterator<Map.Entry<Integer, String>> iterator = entries.entrySet().iterator();
            final Map.Entry<Integer, String> entry = iterator.next();
            assertTrue(entries.containsKey(id));
            assertTrue(entries.containsValue(null));
            assertNull(entries.put(id, null));
            assertNull(entry.setValue("replacement"));
            assertEquals("replacement", entry.setValue(null));
            assertEquals(1, entries.size());
            assertFalse(iterator.hasNext());
            iterator.remove();
            assertTrue(entries.isEmpty());
            assertFalse(entries.containsKey(id));
            assertFalse(entries.containsValue(null));
            assertFalse(entries.entrySet().contains(new SimpleEntry<>(id, null)));
            entries.put(id, null);
            assertTrue(entries.values().remove(null));
            assertFalse(entries.containsKey(id));
            entries.put(id, null);
            assertTrue(entries.keySet().remove(id));
            assertTrue(entries.isEmpty());
        }
    }

    @Test
    void preservesReplacementNullValuesAndSparseProtocolIdsAcrossGrowth() {
        final Map<Integer, String> entries = new EntityDataMapImpl<>();
        assertNull(entries.get(0));
        assertNull(entries.put(0, "flags"));
        assertNull(entries.put(254, "roll"));
        assertNull(entries.put(130, null));
        assertEquals("flags", entries.put(0, "changed flags"));
        assertEquals(3, entries.size());
        assertEquals("changed flags", entries.get(0));
        assertEquals("roll", entries.get(254));
        assertTrue(entries.containsKey(130));
        assertTrue(entries.containsValue(null));
        assertNull(entries.get(130));
        assertNull(entries.remove(130));
        assertFalse(entries.containsKey(130));
        assertFalse(entries.containsValue(null));
        assertEquals("roll", entries.remove(254));
        assertEquals(1, entries.size());
        entries.clear();
        assertTrue(entries.isEmpty());
        entries.put(7, "registered again");
        assertEquals("registered again", entries.get(7));
        assertEquals(1, entries.size());
    }

    @Test
    void cachedViewsRemainBackedAndSupportIteratorRemovalAndEntryReplacement() {
        final Map<Integer, String> entries = new EntityDataMapImpl<>();
        final Collection<String> values = entries.values();
        final Set<Map.Entry<Integer, String>> pairs = entries.entrySet();
        final Set<Integer> keys = entries.keySet();
        entries.put(5, "first");
        entries.put(254, "last");
        assertEquals(2, values.size());
        assertTrue(pairs.contains(new SimpleEntry<>(5, "first")));
        assertFalse(pairs.contains(new SimpleEntry<>(5, "other")));

        final Iterator<Map.Entry<Integer, String>> iterator = pairs.iterator();
        final Map.Entry<Integer, String> entry = iterator.next();
        final Integer firstId = entry.getKey();
        final String firstValue = entry.getValue();
        assertEquals(firstValue, entry.setValue("replacement"));
        assertEquals("replacement", entries.get(firstId));
        assertEquals(new SimpleEntry<>(firstId, "replacement"), entry);
        assertEquals(new SimpleEntry<>(firstId, "replacement").hashCode(), entry.hashCode());
        iterator.remove();
        assertFalse(keys.contains(firstId));
        final String remaining = iterator.next().getValue();
        assertFalse(iterator.hasNext());
        assertTrue(values.remove(remaining));
        assertTrue(entries.isEmpty());

        entries.put(1, null);
        assertTrue(pairs.remove(new SimpleEntry<>(1, null)));
        entries.put(9, "key removal");
        assertTrue(keys.remove(9));
        entries.put(10, "value clear");
        values.clear();
        assertTrue(entries.isEmpty());
        entries.put(11, "entry clear");
        pairs.clear();
        assertTrue(values.isEmpty());
    }

    @Test
    void iteratorsRejectStructuralChangesAndInvalidRemovalOrder() {
        final Map<Integer, String> entries = new EntityDataMapImpl<>();
        entries.put(1, "first");
        entries.put(254, "last");
        final Iterator<String> values = entries.values().iterator();
        assertThrows(IllegalStateException.class, values::remove);
        assertTrue(values.hasNext());
        values.next();
        values.remove();
        assertThrows(IllegalStateException.class, values::remove);
        entries.put(2, "inserted");
        assertThrows(ConcurrentModificationException.class, values::next);
        final Iterator<Map.Entry<Integer, String>> pairs = entries.entrySet().iterator();
        entries.clear();
        assertThrows(ConcurrentModificationException.class, pairs::next);
        assertThrows(NoSuchElementException.class, entries.values().iterator()::next);
    }

    @Test
    void mapDefaultsAndViewsMatchTheOrdinaryMapForValidProtocolKeys() {
        final Map<Integer, String> actual = new EntityDataMapImpl<>();
        final Map<Integer, String> expected = new HashMap<>();
        final Random random = new Random(0xaca1122);
        for (int i = 0; i < 1000; i++) {
            final int id = random.nextInt(255);
            final String value = i % 7 == 0 ? null : "value" + random.nextInt(20);
            switch (random.nextInt(7)) {
                case 0 -> assertEquals(expected.put(id, value), actual.put(id, value));
                case 1 -> assertEquals(expected.remove(id), actual.remove(id));
                case 2 -> assertEquals(expected.putIfAbsent(id, value), actual.putIfAbsent(id, value));
                case 3 -> assertEquals(expected.replace(id, value), actual.replace(id, value));
                case 4 -> assertEquals(expected.compute(id, (key, old) -> value), actual.compute(id, (key, old) -> value));
                case 5 -> assertEquals(expected.computeIfAbsent(id, key -> value), actual.computeIfAbsent(id, key -> value));
                default -> assertEquals(expected.merge(id, "merged", (old, addition) -> old + addition),
                    actual.merge(id, "merged", (old, addition) -> old + addition));
            }
            assertEquals(expected, actual);
            assertEquals(actual, expected);
            assertEquals(expected, new HashMap<>(actual));
            assertEquals(expected.size(), actual.size());
        }
        actual.replaceAll((key, value) -> value == null ? "empty" : value + " changed");
        expected.replaceAll((key, value) -> value == null ? "empty" : value + " changed");
        assertEquals(expected, actual);
        actual.values().removeIf(value -> value.startsWith("merged"));
        expected.values().removeIf(value -> value.startsWith("merged"));
        assertEquals(expected, actual);
        final Map<Integer, String> copied = new EntityDataMapImpl<>();
        copied.putAll(actual);
        assertEquals(actual, copied);
    }

    @Test
    void sparseIterationCrossesEveryProtocolWordAndTracksRemovalsAndNullEntries() {
        final Map<Integer, Integer> entries = new EntityDataMapImpl<>();
        final int[] ids = {0, 63, 64, 127, 128, 191, 192, 254};
        for (int id : ids) entries.put(id, id);
        assertEquals(List.of(0, 63, 64, 127, 128, 191, 192, 254), new ArrayList<>(entries.values()));
        entries.remove(63);
        entries.remove(128);
        entries.put(254, null);
        final ArrayList<Integer> values = new ArrayList<>(entries.values());
        assertEquals(Arrays.asList(0, 64, 127, 191, 192, null), values);
        final Iterator<Integer> iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
        assertTrue(entries.isEmpty());
        assertFalse(entries.values().iterator().hasNext());
        entries.put(127, 127);
        entries.clear();
        entries.put(128, 128);
        assertEquals(List.of(128), new ArrayList<>(entries.values()));
    }

    @Test
    void absentNonProtocolKeysDoNotAliasAnEntry() {
        final Map<Integer, String> entries = new EntityDataMapImpl<>();
        entries.put(0, "flags");
        for (Object key : new Object[] {null, "0", -1, 255, Long.valueOf(0)}) {
            assertNull(entries.get(key));
            assertFalse(entries.containsKey(key));
            assertNull(entries.remove(key));
        }
        assertThrows(IllegalArgumentException.class, () -> entries.put(-1, "invalid"));
        assertThrows(IllegalArgumentException.class, () -> entries.put(255, "terminator"));
        assertEquals(Map.of(0, "flags"), entries);
    }
}
