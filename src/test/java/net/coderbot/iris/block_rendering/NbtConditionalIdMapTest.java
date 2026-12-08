package net.coderbot.iris.block_rendering;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.shaderpack.materialmap.PropertiesTokenizer;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NbtConditionalIdMapTest {
    @Test
    void requiresBothMetadataAndNbtAndContinuesToLaterRules() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        map.addCondition("machine", condition("active"), 100, IntSets.singleton(2));
        map.addCondition("machine", condition("active"), 200, IntSets.singleton(3));

        assertEquals(100, map.resolve("machine", nbt("active"), 2));
        assertEquals(200, map.resolve("machine", nbt("active"), 3));
        assertEquals(-1, map.resolve("machine", nbt("active"), 4));
        assertEquals(-1, map.resolve("machine", nbt("inactive"), 2));
        assertEquals(-1, map.resolve("unknown", nbt("active"), 2));
    }

    @Test
    void emptyMetadataSetMatchesAnyMetadataAndUnrestrictedRulesKeepTheirOrder() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        map.addCondition("machine", condition("active"), 100, IntSets.singleton(2));
        map.addCondition("machine", condition("active"), 300, IntSets.EMPTY_SET);

        assertEquals(100, map.resolve("machine", nbt("active"), 2));
        assertEquals(300, map.resolve("machine", nbt("active"), 4096));
        assertEquals(-1, map.resolve("machine", nbt("inactive"), 4096));
    }

    @Test
    void entityAndItemNbtOnlyResolutionDoesNotImposeMetadata() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        map.addCondition("entity", condition("active"), 100, IntSets.singleton(2));
        map.addCondition("item", condition("active"), 200);

        assertEquals(100, map.resolve("entity", nbt("active")));
        assertEquals(-1, map.resolve("entity", nbt("inactive")));
        assertEquals(200, map.resolve("item", nbt("active")));
    }

    @Test
    void metadataSetIsCapturedWhenRuleIsRegistered() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        IntSet metadata = new IntOpenHashSet(IntSets.singleton(2));
        map.addCondition("machine", condition("active"), 100, metadata);
        metadata.clear();
        metadata.add(3);

        assertEquals(100, map.resolve("machine", nbt("active"), 2));
        assertEquals(-1, map.resolve("machine", nbt("active"), 3));
    }

    @Test
    void jdkMetadataInputsKeepTheirSnapshotAndRuleOrder() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        Set<Integer> metadata = new HashSet<>(Set.of(2));
        map.addCondition("machine", condition("active"), 100, metadata);
        map.addCondition("machine", condition("active"), 200, Set.of(3));
        metadata.clear();
        metadata.add(4);

        assertEquals(100, map.resolve("machine", nbt("active"), 2));
        assertEquals(200, map.resolve("machine", nbt("active"), 3));
        assertEquals(-1, map.resolve("machine", nbt("active"), 4));
        assertEquals(-1, map.resolve("machine", nbt("inactive"), 2));
    }

    @Test
    void jdkMetadataInputsRejectNullSetsAndElements() {
        NbtConditionalIdMap<String> map = new NbtConditionalIdMap<>();
        Set<Integer> missing = null;
        assertThrows(NullPointerException.class,
            () -> map.addCondition("machine", condition("active"), 100, missing));
        Set<Integer> metadata = new HashSet<>();
        metadata.add(2);
        metadata.add(null);
        assertThrows(NullPointerException.class,
            () -> map.addCondition("machine", condition("active"), 100, metadata));

        map.addCondition("machine", condition("active"), 200, Set.of(2));
        assertEquals(200, map.resolve("machine", nbt("active"), 2));
    }

    @Test
    void readOnlyMetadataViewRejectsPrimitiveIteratorRemoval() {
        IntSet metadata = new IntLinkedOpenHashSet(new int[]{2, 3});
        IntSet readOnly = ReadOnlyIntSets.view(metadata);
        var iterator = readOnly.intIterator();
        assertEquals(2, iterator.nextInt());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertEquals(new IntOpenHashSet(new int[]{2, 3}), metadata);
        assertEquals(new IntOpenHashSet(new int[]{2, 3}), readOnly);
    }

    private static Map<String, PropertiesTokenizer.NbtValue> condition(String value) {
        return Map.of("mode", new PropertiesTokenizer.NbtValue(value, true));
    }

    private static NBTTagCompound nbt(String value) {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("mode", value);
        return nbt;
    }
}
