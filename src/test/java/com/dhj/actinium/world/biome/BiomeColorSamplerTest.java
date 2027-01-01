package com.dhj.actinium.world.biome;

import com.dhj.actinium.world.EmptyBlockAccess;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.BiomeColorHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BiomeColorSamplerTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void liveQueriesKeepTheHeightAndDivideOnlyAfterSummingTheEntireWindow() {
        var pos = new BlockPos(-32, 99, 17);
        int[] calls = {0};
        BiomeColorHelper.ColorResolver resolver = (biome, at) -> {
            calls[0]++;
            // The column deficit cancels the row surplus only if no intermediate rounding occurs.
            int blue = (at.getX() == pos.getX() ? 0 : 1) + (at.getZ() == pos.getZ() ? 1 : 0);
            return (at.getX() == pos.getX() ? 255 << 16 : 0) | at.getY() << 8 | blue;
        };
        for (int radius : new int[] {0, 1, 7, 14}) {
            int diameter = radius * 2 + 1;
            int expected = (255 / diameter) << 16 | pos.getY() << 8 | 1;
            calls[0] = 0;
            assertEquals(expected, BiomeColorSampler.getColor(EmptyBlockAccess.INSTANCE, pos, resolver, radius));
            assertEquals(diameter * diameter, calls[0]);
        }
    }

    @Test
    void liveNoiseFollowsTheRequestedPositionAcrossRadiiAndResolverChanges() {
        var world = EmptyBlockAccess.INSTANCE;
        for (var pos : new BlockPos[] {BlockPos.ORIGIN, new BlockPos(-22, 32, 71), new BlockPos(-22, 50, 71)}) {
            for (var resolver : new BiomeColorHelper.ColorResolver[] {
                    BiomeColorHelper.GRASS_COLOR, BiomeColorHelper.FOLIAGE_COLOR, BiomeColorHelper.WATER_COLOR}) {
                int raw = resolver.getColorAtPos(world.getBiome(pos), pos);
                int expected = BiomeColorNoise.applyForResolver(resolver, pos.getX(), pos.getY(), pos.getZ(), raw);
                assertEquals(expected, BiomeColorSampler.getColor(world, pos, resolver, 0));
                assertEquals(expected & 0xFFFFFF, BiomeColorSampler.getColor(world, pos, resolver, 3));
            }
        }
    }

    @Test
    void aFailedResolverCannotPublishPartialResults() {
        for (int radius : new int[] {0, 3}) {
            var cache = new BiomeColorCache((x, y, z) -> null, radius);
            cache.update(new SectionPos(0, 4, 0));
            boolean[] fail = {true};
            BiomeColorHelper.ColorResolver resolver = (biome, at) -> {
                if (fail[0] && at.getX() == 5 && at.getZ() == 1) {
                    fail[0] = false;
                    throw new IllegalStateException("interrupted sample");
                }
                return fail[0] ? 0x00345678 : 0x00765432;
            };
            assertThrows(IllegalStateException.class, () -> cache.getColor(resolver, 5, 65, 1));
            assertEquals(0x00765432, cache.getColor(resolver, 5, 65, 1));
            assertEquals(0x00765432, cache.getColor(resolver, 0, 65, 0));
        }
    }

    @Test
    void nestedLiveQueryDoesNotMoveTheOuterCursor() {
        var pos = new BlockPos(25, 99, -13);
        BiomeColorHelper.ColorResolver outer = (biome, at) -> {
            BlockPos before = at.toImmutable();
            BiomeColorSampler.getColor(EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN, (inner, sample) -> 0, 1);
            assertEquals(before, at);
            return 0x0080A050;
        };
        assertEquals(0x0080A050, BiomeColorSampler.getColor(EmptyBlockAccess.INSTANCE, pos, outer, 2));
    }

    @Test
    void nestedSliceQueryKeepsTheOuterFilterInputAndCursor() {
        var cache = new BiomeColorCache((x, y, z) -> null, 2);
        cache.update(new SectionPos(0, 4, 0));
        BiomeColorHelper.ColorResolver inner = (biome, at) -> 0x00FF0000;
        BiomeColorHelper.ColorResolver outer = (biome, at) -> {
            if (at.getX() == 2 && at.getZ() == 2) {
                assertEquals(0x00FF0000, cache.getColor(inner, 3, 70, 5));
                assertEquals(new BlockPos(2, 70, 2), at);
            }
            return 0x0000FF00;
        };
        assertEquals(0x0000FF00, cache.getColor(outer, 0, 70, 0));
    }
}
