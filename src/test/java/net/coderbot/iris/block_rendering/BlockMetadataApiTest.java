package net.coderbot.iris.block_rendering;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.shaderpack.materialmap.BlockEntry;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.shaderpack.materialmap.PropertiesTokenizer;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockMetadataApiTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        Bootstrap.register();
    }

    @Test
    void stateRulesSnapshotJdkAndPrimitiveMetadataBeforeResolving() {
        BlockStateConditionalIdMap map = new BlockStateConditionalIdMap();
        Set<Integer> metadata = new HashSet<>(Set.of(2));
        map.addCondition(Blocks.FURNACE, metadata, Map.of("facing", "north"), 100);
        metadata.clear();
        metadata.add(3);
        IntSet primitive = new IntOpenHashSet(new int[]{4});
        map.addCondition(Blocks.FURNACE, primitive, Map.of("facing", "north"), 200);
        primitive.clear();
        primitive.add(5);

        IBlockState north = Blocks.FURNACE.getDefaultState().withProperty(BlockFurnace.FACING, EnumFacing.NORTH);
        assertEquals(100, map.resolve(Blocks.FURNACE, 2, north));
        assertEquals(-1, map.resolve(Blocks.FURNACE, 3, north));
        assertEquals(200, map.resolve(Blocks.FURNACE, 4, north));
        assertEquals(-1, map.resolve(Blocks.FURNACE, 5, north));
        assertEquals(-1, map.resolve(Blocks.FURNACE, 2, north.withProperty(BlockFurnace.FACING, EnumFacing.SOUTH)));
    }

    @Test
    void stateRulesPreserveNullRejectionAndTheEmptyPredicateNoOp() {
        BlockStateConditionalIdMap map = new BlockStateConditionalIdMap();
        Set<Integer> missing = null;
        assertDoesNotThrow(() -> map.addCondition(Blocks.FURNACE, missing, Map.of(), 100));
        assertTrue(map.isEmpty());
        assertThrows(NullPointerException.class,
            () -> map.addCondition(Blocks.FURNACE, missing, Map.of("facing", "north"), 100));
        Set<Integer> metadata = new HashSet<>();
        metadata.add(null);
        assertThrows(NullPointerException.class,
            () -> map.addCondition(Blocks.FURNACE, metadata, Map.of("facing", "north"), 100));
    }

    @Test
    void blockEntryConstructorsKeepBorrowedSetsIncludingTheirNullValues() {
        NamespacedId id = new NamespacedId("minecraft", "furnace");
        Set<Integer> metadata = new HashSet<>(Set.of(2));
        List<BlockEntry> entries = List.of(new BlockEntry(id, metadata),
            new BlockEntry(id, metadata, Map.of("facing", "north")),
            new BlockEntry(id, metadata, Map.of(), Map.of("mode", new PropertiesTokenizer.NbtValue("active", true))));
        metadata.add(null);
        metadata.add(3);
        for (BlockEntry entry : entries) {
            assertSame(metadata, entry.getMetas());
            assertTrue(entry.getMetas().contains(null));
            assertTrue(entry.getMetas().contains(3));
        }
        assertNull(new BlockEntry(id, null).getMetas());
    }

    @Test
    void recordKeepsItsJdkSetReferenceWhileParserOwnsReadOnlyPrimitiveMetadata() {
        NamespacedId id = new NamespacedId("minecraft", "furnace");
        Set<Integer> metadata = new HashSet<>(Set.of(2));
        var identifier = new PropertiesTokenizer.ParsedBlockIdentifier(id, metadata, Map.of(), Map.of());
        metadata.add(null);
        assertSame(metadata, identifier.metas());
        assertTrue(identifier.metas().contains(null));
        assertNull(new PropertiesTokenizer.ParsedBlockIdentifier(id, null, Map.of(), Map.of()).metas());

        var parsed = PropertiesTokenizer.parseBlockIdentifier("minecraft:furnace:2,3");
        IntSet primitive = (IntSet) parsed.metas();
        assertEquals(new IntOpenHashSet(new int[]{2, 3}), primitive);
        assertThrows(UnsupportedOperationException.class, () -> primitive.add(4));
        var iterator = primitive.intIterator();
        iterator.nextInt();
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertEquals(new IntOpenHashSet(new int[]{2, 3}), parsed.metas());
    }
}
