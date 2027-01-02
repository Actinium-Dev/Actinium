package dhj.embeddedt.embeddium.impl.biome;

import dhj.embeddedt.embeddium.impl.util.color.BoxBlur;
import dhj.embeddedt.embeddium.impl.util.color.BoxBlur.ColorBuffer;
import dhj.embeddedt.embeddium.impl.util.position.PositionalSupplier;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BiomeColorCacheTest {
    private static final Object BIOME = new Object();
    private static final Integer RESOLVER = 1;

    private static final SectionPos SECTION = new SectionPos(6, 4, 12);

    private static long key(int x, int y, int z) {
        return ((long) x << 40) ^ ((long) y << 20) ^ z;
    }

    private static BiomeColorCache<Object, Integer> createCoordinateCache(int blendRadius, PositionalSupplier<Object> biomes) {
        return new BiomeColorCache<>(biomes, blendRadius) {
            @Override
            protected int resolveColor(Integer resolver, Object biome, int relativeX, int relativeY, int relativeZ) {
                return (relativeX * 31) + (relativeY * 7) + relativeZ;
            }
        };
    }

    @Test
    void defaultHookIsIdentity() {
        var cache = createCoordinateCache(0, (x, y, z) -> BIOME);
        cache.update(SECTION);

        assertEquals(100 * 31 + 70 * 7 + 200, cache.getColor(RESOLVER, 100, 70, 200));
        assertEquals(105 * 31 + 70 * 7 + 200, cache.getColor(RESOLVER, 105, 70, 200));
        assertEquals(96 * 31 + 70 * 7 + 200, cache.getColor(RESOLVER, 96, 70, 200));
    }

    @Test
    void postProcessHookTransformsCachedColor() {
        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, 0) {
            @Override
            protected int resolveColor(Integer resolver, Object biome, int relativeX, int relativeY, int relativeZ) {
                return (relativeX * 31) + (relativeY * 7) + relativeZ;
            }

            @Override
            protected boolean shouldPostProcessColors() {
                return true;
            }

            @Override
            protected int postProcessColor(Integer resolver, int worldX, int worldY, int worldZ, int color) {
                return color ^ 0x00FF0000;
            }
        };
        cache.update(SECTION);

        assertEquals((100 * 31 + 70 * 7 + 200) ^ 0x00FF0000, cache.getColor(RESOLVER, 100, 70, 200));
        assertEquals((110 * 31 + 70 * 7 + 200) ^ 0x00FF0000, cache.getColor(RESOLVER, 110, 70, 200));
    }

    @Test
    void postProcessRunsAfterBlur() {
        Long2IntMap postProcessInputs = new Long2IntOpenHashMap();

        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, 2) {
            @Override
            protected int resolveColor(Integer resolver, Object biome, int relativeX, int relativeY, int relativeZ) {
                int red = Math.floorMod(relativeX, 4) < 2 ? 255 : 0;
                return 0xFF000000 | (red << 16);
            }

            @Override
            protected boolean shouldPostProcessColors() {
                return true;
            }

            @Override
            protected int postProcessColor(Integer resolver, int worldX, int worldY, int worldZ, int color) {
                postProcessInputs.put(key(worldX, worldY, worldZ), color);
                return color ^ 0x00FF0000;
            }
        };
        cache.update(SECTION);

        int probeX = 100, probeY = 70, probeZ = 200;
        int rawColor = 0xFF000000 | (255 << 16);

        int cachedColor = cache.getColor(RESOLVER, probeX, probeY, probeZ);

        assertTrue(postProcessInputs.containsKey(key(probeX, probeY, probeZ)));
        int colorSeenByHook = postProcessInputs.get(key(probeX, probeY, probeZ));
        assertNotEquals(rawColor, colorSeenByHook);
        assertEquals(colorSeenByHook ^ 0x00FF0000, cachedColor);
        assertNotEquals(rawColor ^ 0x00FF0000, cachedColor);
    }

    @Test
    void postProcessRunsOnUniformColorSlice() {
        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, 2) {
            @Override
            protected int resolveColor(Integer resolver, Object biome, int relativeX, int relativeY, int relativeZ) {
                return 0xFF00FF00;
            }

            @Override
            protected boolean shouldPostProcessColors() {
                return true;
            }

            @Override
            protected int postProcessColor(Integer resolver, int worldX, int worldY, int worldZ, int color) {
                return color ^ 0x000000FF;
            }
        };
        cache.update(SECTION);

        assertEquals(0xFF00FFFF, cache.getColor(RESOLVER, 100, 70, 200));
        assertEquals(0xFF00FFFF, cache.getColor(RESOLVER, 95, 75, 195));
    }

    @Test
    void unblendedPositionsAreResolvedOncePerIdentityHeightAndSnapshot() {
        var cache = new BiomeColorCache<Object, String>((x, y, z) -> BIOME, 0, true) {
            int calls;

            @Override
            protected int resolveColor(String resolver, Object biome, int x, int y, int z) {
                return calls++;
            }
        };
        cache.update(SECTION);
        String first = new String("grass");
        String second = new String("grass");
        assertEquals(0, cache.getColor(first, 94, 62, 190));
        assertEquals(0, cache.getColor(first, 94, 62, 190));
        assertEquals(1, cache.getColor(second, 94, 62, 190));
        assertEquals(2, cache.getColor(first, 94, 63, 190));
        assertEquals(3, cache.getColor(first, 113, 62, 209));
        assertEquals(4, cache.calls);
        cache.update(SECTION);
        assertEquals(4, cache.getColor(first, 94, 62, 190));
        assertEquals(5, cache.getColor(first, 113, 62, 209));
    }

    @Test
    void croppedBlurMatchesTheFullFilterAcrossAllSupportedRadiiAndSectionEdges() {
        var origin = new SectionPos(-3, 5, -1);
        for (int radius = 1; radius <= 14; radius++) {
            int size = 20 + 2 * radius;
            var reference = new ColorBuffer(size, size);
            var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, radius, true) {
                @Override
                protected int resolveColor(Integer resolver, Object biome, int x, int y, int z) {
                    return x * 0x915241 + y * 0x478545 + z * 0x1759a3;
                }
            };
            cache.update(origin);
            int startX = origin.minX() - 2, startZ = origin.minZ() - 2;
            int y = origin.maxY();
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    reference.set(x, z, cache.resolveColor(RESOLVER, BIOME, startX + x - radius, y, startZ + z - radius));
                }
            }
            BoxBlur.blur(reference, new ColorBuffer(size, size), radius);
            for (int z = 0; z < 20; z++) {
                for (int x = 0; x < 20; x++) {
                    assertEquals(reference.get(x + radius, z + radius), cache.getColor(RESOLVER, startX + x, y, startZ + z));
                }
            }
        }
    }

    @Test
    void repeatedInputsKeepResolverOrderAndHeightDependentPostProcessing() {
        int radius = 4;
        int size = 20 + 2 * radius;
        LongArrayList calls = new LongArrayList();
        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, radius, true) {
            int revision;

            @Override
            protected int resolveColor(Integer resolver, Object biome, int x, int y, int z) {
                calls.add(key(x, y, z));
                return layerColor(resolver, x, y, z, revision);
            }

            @Override
            protected boolean shouldPostProcessColors() {
                return true;
            }

            @Override
            protected int postProcessColor(Integer resolver, int x, int y, int z, int color) {
                return color ^ (y << 8);
            }
        };

        int startX = SECTION.minX() - 2;
        int startZ = SECTION.minZ() - 2;
        int firstY = SECTION.minY();
        Integer[] resolvers = {RESOLVER, 2, RESOLVER, RESOLVER};
        int[] heights = {firstY, firstY, firstY + 1, firstY + 2};
        for (int revision = 0; revision < 2; revision++) {
            cache.revision = revision;
            cache.update(SECTION);
            // The first resolver has the same non-uniform input at two heights, even when
            // another resolver is populated between them. The third height changes its input.
            for (int layer = 0; layer < heights.length; layer++) {
                Integer resolver = resolvers[layer];
                int y = heights[layer];
                calls.clear();
                ColorBuffer reference = filteredReference(radius, resolver, startX, y, startZ, revision);

                for (int z = 0; z < 20; z++) {
                    for (int x = 0; x < 20; x++) {
                        int expected = reference.get(x + radius, z + radius) ^ (y << 8);
                        assertEquals(expected, cache.getColor(resolver, startX + x, y, startZ + z));
                        assertEquals(expected, cache.getColor(resolver, startX + x, y, startZ + z));
                    }
                }

                assertEquals(size * size, calls.size());
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        assertEquals(key(startX + x - radius, y, startZ + z - radius), calls.getLong(z * size + x));
                    }
                }
            }
        }
    }

    @Test
    void nestedResolverQueriesKeepTheOuterInputIndependent() {
        int radius = 2;
        int firstY = SECTION.minY();
        int startX = SECTION.minX() - 2;
        int startZ = SECTION.minZ() - 2;
        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, radius, true) {
            boolean nested;
            int nestedColor;

            @Override
            protected int resolveColor(Integer resolver, Object biome, int x, int y, int z) {
                if (y == firstY + 1 && !nested) {
                    nested = true;
                    nestedColor = getColor(resolver, startX, firstY + 2, startZ);
                }
                return layerColor(resolver, x, y, z, 0);
            }
        };
        cache.update(SECTION);
        for (int y = firstY; y <= firstY + 3; y++) {
            ColorBuffer reference = filteredReference(radius, RESOLVER, startX, y, startZ, 0);
            for (int z = 0; z < 20; z++) {
                for (int x = 0; x < 20; x++) {
                    assertEquals(reference.get(x + radius, z + radius), cache.getColor(RESOLVER, startX + x, y, startZ + z));
                }
            }
        }
        assertTrue(cache.nested);
        assertEquals(cache.getColor(RESOLVER, startX, firstY + 2, startZ), cache.nestedColor);
    }

    private static ColorBuffer filteredReference(int radius, Integer resolver, int startX, int y, int startZ, int revision) {
        int size = 20 + 2 * radius;
        ColorBuffer reference = new ColorBuffer(size, size);
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                reference.set(x, z, layerColor(resolver, startX + x - radius, y, startZ + z - radius, revision));
            }
        }
        BoxBlur.blur(reference, new ColorBuffer(size, size), radius);
        return reference;
    }

    private static int layerColor(Integer resolver, int x, int y, int z, int revision) {
        int color = (x * 0x915241) ^ (z * 0x1759a3);
        return color ^ (resolver * 0x478545) ^ ((y & 2) * 0x362c1d) ^ (revision * 0x532802);
    }

    @Test
    void leadingZeroAndConstantAlphaColorsKeepTheLegacyUnfilteredResult() {
        int radius = 2;
        int firstOutputZ = SECTION.minZ() - 2;
        int tint = 0x50708090;
        var cache = new BiomeColorCache<Object, Integer>((x, y, z) -> BIOME, radius, true) {
            @Override
            protected int resolveColor(Integer resolver, Object biome, int x, int y, int z) {
                return z <= firstOutputZ ? 0 : tint;
            }
        };
        cache.update(SECTION);
        for (int y : new int[] {SECTION.minY(), SECTION.maxY()}) {
            assertEquals(0, cache.getColor(RESOLVER, SECTION.minX() - 2, y, firstOutputZ));
            assertEquals(tint, cache.getColor(RESOLVER, SECTION.maxX() + 2, y, firstOutputZ + 1));
        }
    }
}
