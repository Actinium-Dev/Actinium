package net.coderbot.iris.util;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.Int2BooleanLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.postprocess.BufferFlipper;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadOnlyIntMapsTest {
    private static Int2BooleanMap booleanMap() {
        Int2BooleanMap source = new Int2BooleanLinkedOpenHashMap();
        source.put(3, false);
        source.put(7, true);
        source.put(9, false);
        return ReadOnlyIntMaps.booleanSnapshot(source);
    }

    private static Int2ObjectMap<String> objectMap() {
        Int2ObjectMap<String> source = new Int2ObjectLinkedOpenHashMap<>();
        source.put(3, "before");
        source.put(7, null);
        source.put(9, "third");
        return ReadOnlyIntMaps.objectView(source);
    }

    private static <V> void assertBoxedMutators(Map<Integer, V> map, V value) {
        assertThrows(UnsupportedOperationException.class, () -> map.put(3, value));
        assertThrows(UnsupportedOperationException.class, () -> map.put(null, null));
        assertThrows(UnsupportedOperationException.class, () -> map.putAll(Map.of(7, value)));
        assertThrows(UnsupportedOperationException.class, () -> map.remove(3));
        assertThrows(UnsupportedOperationException.class, () -> map.remove(3, value));
        assertThrows(UnsupportedOperationException.class, () -> map.putIfAbsent(3, value));
        assertThrows(UnsupportedOperationException.class, () -> map.replace(3, value));
        assertThrows(UnsupportedOperationException.class, () -> map.replace(3, value, value));
        assertThrows(UnsupportedOperationException.class, () -> map.replaceAll((key, old) -> value));
        assertThrows(UnsupportedOperationException.class, () -> map.computeIfAbsent(7, key -> value));
        assertThrows(UnsupportedOperationException.class, () -> map.computeIfPresent(3, (key, old) -> value));
        assertThrows(UnsupportedOperationException.class, () -> map.compute(3, (key, old) -> value));
        assertThrows(UnsupportedOperationException.class, () -> map.merge(3, value, (old, next) -> next));
        assertThrows(UnsupportedOperationException.class, map::clear);
        assertReadOnlyCollection(map.entrySet());
    }

    private static void assertReadOnlyEntries(Set<? extends Map.Entry<?, ?>> entries) {
        assertEntry(entries.iterator().next());
        entries.iterator().forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
        entries.forEach(ReadOnlyIntMapsTest::assertEntry);
        for (Object value : entries.toArray()) {
            assertEntry((Map.Entry<?, ?>) value);
        }
        for (Map.Entry<?, ?> entry : entries.toArray(Map.Entry<?, ?>[]::new)) {
            assertEntry(entry);
        }
        entries.spliterator().forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
        entries.stream().forEach(ReadOnlyIntMapsTest::assertEntry);
        entries.parallelStream().forEach(ReadOnlyIntMapsTest::assertEntry);
        var spliterator = entries.spliterator();
        var split = spliterator.trySplit();
        if (split != null) {
            split.forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
        }
        spliterator.forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
    }

    private static void assertEntry(Map.Entry<?, ?> entry) {
        assertThrows(UnsupportedOperationException.class, () -> entry.setValue(null));
    }

    private static void assertPrimitiveIntIterator(IntSet values) {
        var iterator = values.intIterator();
        iterator.nextInt();
        assertThrows(UnsupportedOperationException.class, iterator::remove);
    }

    private static void assertReadOnlyCollection(Collection<?> values) {
        assertThrows(UnsupportedOperationException.class, () -> values.add(null));
        assertThrows(UnsupportedOperationException.class, () -> values.addAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> values.remove(values.iterator().next()));
        assertThrows(UnsupportedOperationException.class, () -> values.removeAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> values.retainAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> values.removeIf(value -> true));
        Iterator<?> iterator = values.iterator();
        iterator.next();
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, values::clear);
    }

    @Test
    void objectSnapshotCopiesOrderAndRejectsNullValuesAndEntryWrites() {
        Int2ObjectMap<String> source = new Int2ObjectLinkedOpenHashMap<>();
        source.put(11, "first");
        source.put(2, "second");
        Int2ObjectMap<String> snapshot = ReadOnlyIntMaps.objectSnapshot(source);
        assertArrayEquals(source.keySet().toIntArray(), snapshot.keySet().toIntArray());
        source.put(11, "changed");
        source.remove(2);
        assertEquals("first", snapshot.get(11));
        assertEquals("second", snapshot.get(2));
        assertReadOnlyEntries(snapshot.int2ObjectEntrySet());
        assertBoxedMutators(snapshot, "changed");
        source.put(5, null);
        assertThrows(NullPointerException.class, () -> ReadOnlyIntMaps.objectSnapshot(source));
    }

    @Test
    void booleanSnapshotPreservesOrderMissingValuesAndIsolation() {
        Int2BooleanMap source = new Int2BooleanLinkedOpenHashMap();
        source.put(11, false);
        source.put(3, true);
        source.put(0, false);
        Int2BooleanMap snapshot = ReadOnlyIntMaps.booleanSnapshot(source);
        assertArrayEquals(source.keySet().toIntArray(), snapshot.keySet().toIntArray());
        assertTrue(snapshot.containsKey(11));
        assertFalse(snapshot.get(11));
        assertFalse(snapshot.containsKey(99));
        assertFalse(snapshot.get(99));
        source.remove(11);
        source.put(3, false);
        source.put(7, true);
        assertTrue(snapshot.containsKey(11));
        assertTrue(snapshot.get(3));
        assertFalse(snapshot.containsKey(7));
    }

    @Test
    void booleanSnapshotPreservesDefaultReturnValue() {
        Int2BooleanMap source = new Int2BooleanLinkedOpenHashMap();
        source.defaultReturnValue(true);
        source.put(0, false);
        Int2BooleanMap snapshot = ReadOnlyIntMaps.booleanSnapshot(source);
        assertTrue(snapshot.defaultReturnValue());
        assertTrue(snapshot.get(9));
        assertFalse(snapshot.get(0));
    }

    @Test
    void objectViewAndCachedEntriesRemainLive() {
        Int2ObjectMap<String> source = new Int2ObjectLinkedOpenHashMap<>();
        source.put(3, "before");
        Int2ObjectMap<String> view = ReadOnlyIntMaps.objectView(source);
        Set<Int2ObjectMap.Entry<String>> entries = view.int2ObjectEntrySet();
        Int2ObjectMap.Entry<String> entry = entries.iterator().next();
        source.put(3, "after");
        assertEquals("after", view.get(3));
        assertEquals("after", entry.getValue());
        source.put(7, null);
        assertTrue(view.containsKey(7));
        assertNull(view.get(7));
        assertEquals(2, entries.size());
        source.remove(3);
        assertFalse(view.containsKey(3));
        assertEquals(1, entries.size());
    }

    @Test
    void objectViewReadsDefaultReturnValueAndBoxedMissingKeys() {
        Int2ObjectMap<String> source = new Int2ObjectLinkedOpenHashMap<>();
        source.defaultReturnValue("missing");
        source.put(3, "present");
        Int2ObjectMap<String> view = ReadOnlyIntMaps.objectView(source);
        Map<Integer, String> boxed = view;
        assertEquals("missing", view.defaultReturnValue());
        assertEquals("missing", view.get(9));
        assertNull(boxed.get(9));
        source.defaultReturnValue("changed");
        assertEquals("changed", view.defaultReturnValue());
        assertEquals("changed", view.get(9));
        assertEquals(3, boxed.entrySet().iterator().next().getKey());
        assertEquals("present", boxed.entrySet().iterator().next().getValue());
    }

    @Test
    void entryIteratorsSkipAndKeepRemainingEntriesReadOnly() {
        var booleans = booleanMap().int2BooleanEntrySet().iterator();
        assertEquals(1, booleans.skip(1));
        var booleanEntry = booleans.next();
        assertEquals(7, booleanEntry.getKey());
        assertTrue(booleanEntry.getValue());
        assertThrows(UnsupportedOperationException.class, () -> booleanEntry.setValue(false));
        assertThrows(UnsupportedOperationException.class, booleans::remove);
        var objects = objectMap().int2ObjectEntrySet().iterator();
        assertEquals(2, objects.skip(2));
        var objectEntry = objects.next();
        assertEquals(9, objectEntry.getKey());
        assertEquals("third", objectEntry.getValue());
        assertThrows(UnsupportedOperationException.class, () -> objectEntry.setValue("changed"));
        assertThrows(UnsupportedOperationException.class, objects::remove);
    }

    @Test
    void booleanEntriesRejectWritesFromEveryTraversal() {
        Int2BooleanMap view = booleanMap();
        assertThrows(UnsupportedOperationException.class,
            () -> view.int2BooleanEntrySet().iterator().next().setValue(true));
        assertReadOnlyEntries(view.int2BooleanEntrySet());
        FastutilIterators.fastIterator(view).forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
        assertReadOnlyEntries(view.entrySet());
        assertFalse(view.get(3));
    }

    @Test
    void objectEntriesRejectWritesFromEveryTraversal() {
        Int2ObjectMap<String> view = objectMap();
        assertReadOnlyEntries(view.int2ObjectEntrySet());
        FastutilIterators.fastIterator(view).forEachRemaining(ReadOnlyIntMapsTest::assertEntry);
        assertReadOnlyEntries(view.entrySet());
        assertEquals("before", view.get(3));
    }

    @Test
    void booleanPrimitiveMutatorsRejectWrites() {
        Int2BooleanMap view = booleanMap();
        assertThrows(UnsupportedOperationException.class, () -> view.put(3, true));
        assertThrows(UnsupportedOperationException.class, () -> view.remove(3));
        assertThrows(UnsupportedOperationException.class, () -> view.putIfAbsent(3, true));
        assertThrows(UnsupportedOperationException.class, () -> view.remove(3, false));
        assertThrows(UnsupportedOperationException.class, () -> view.replace(3, true));
        assertThrows(UnsupportedOperationException.class, () -> view.replace(3, false, true));
        assertThrows(UnsupportedOperationException.class, () -> view.defaultReturnValue(true));
        assertThrows(UnsupportedOperationException.class, () -> view.computeIfAbsent(13, key -> true));
        assertThrows(UnsupportedOperationException.class, () -> view.computeIfAbsent(7, key -> true));
        assertThrows(UnsupportedOperationException.class, () -> view.computeIfPresent(3, (key, old) -> true));
        assertThrows(UnsupportedOperationException.class, () -> view.compute(3, (key, old) -> true));
        assertThrows(UnsupportedOperationException.class, () -> view.merge(3, true, (old, value) -> value));
        assertBoxedMutators(view, true);
        assertReadOnlyCollection(view.keySet());
        assertPrimitiveIntIterator(view.keySet());
        assertReadOnlyCollection(view.values());
        assertReadOnlyCollection(view.int2BooleanEntrySet());
    }

    @Test
    void objectPrimitiveMutatorsRejectWrites() {
        Int2ObjectMap<String> view = objectMap();
        assertThrows(UnsupportedOperationException.class, () -> view.put(3, "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.remove(3));
        assertThrows(UnsupportedOperationException.class, () -> view.putIfAbsent(3, "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.remove(3, "before"));
        assertThrows(UnsupportedOperationException.class, () -> view.replace(3, "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.replace(3, "before", "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.defaultReturnValue("missing"));
        assertThrows(UnsupportedOperationException.class, () -> view.computeIfAbsent(7, key -> "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.computeIfPresent(3, (key, old) -> "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.compute(3, (key, old) -> "after"));
        assertThrows(UnsupportedOperationException.class, () -> view.merge(3, "after", (old, value) -> value));
        assertBoxedMutators(view, "after");
        assertReadOnlyCollection(view.keySet());
        assertPrimitiveIntIterator(view.keySet());
        assertReadOnlyCollection(view.values());
        assertReadOnlyCollection(view.int2ObjectEntrySet());
    }

    @Test
    void integerSetViewKeepsLiveDelegateAndRejectsBothIteratorMutations() {
        IntSet source = new IntLinkedOpenHashSet(new int[]{3, 7});
        IntSet view = ReadOnlyIntSets.view(source);
        source.add(11);
        assertArrayEquals(source.toIntArray(), view.toIntArray());
        assertReadOnlyCollection(view);
        assertPrimitiveIntIterator(view);
        assertThrows(UnsupportedOperationException.class, () -> view.add(9));
        assertThrows(UnsupportedOperationException.class, () -> view.remove(3));
        assertThrows(UnsupportedOperationException.class, () -> view.rem(3));
        assertThrows(UnsupportedOperationException.class, () -> view.addAll(source));
        assertThrows(UnsupportedOperationException.class, () -> view.removeAll(source));
        assertThrows(UnsupportedOperationException.class, () -> view.retainAll(source));
        assertThrows(UnsupportedOperationException.class,
            () -> view.removeIf((Integer value) -> true));
    }

    @Test
    void bufferFlipSnapshotRetainsOrderAndIsolation() {
        BufferFlipper flipper = new BufferFlipper();
        flipper.flip(0);
        flipper.flip(11);
        flipper.flip(3);
        IntSet snapshot = flipper.snapshot();
        IntSet sourceOrder = new IntLinkedOpenHashSet();
        flipper.getFlippedBuffers().forEachRemaining((Integer value) -> sourceOrder.add(value));
        assertArrayEquals(sourceOrder.toIntArray(), snapshot.toIntArray());
        flipper.flip(11);
        flipper.flip(7);
        assertTrue(snapshot.contains(11));
        assertFalse(snapshot.contains(7));
        assertFalse(flipper.isFlipped(11));
        assertTrue(flipper.isFlipped(7));
        assertReadOnlyCollection(snapshot);
        assertPrimitiveIntIterator(snapshot);
    }
}
