package com.dhj.actinium.render;

import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherInstanceWriterTest {
    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    @Test
    void matchesBothTypeWritersAcrossMovingAndResizedWindows() {
        WeatherColumns columns = new WeatherColumns();
        TestSampler sampler = new TestSampler(null, 62, true);
        WeatherInstanceWriter.TemperatureRule rule = (temperature, height) -> temperature - (height - 64) * 0.002F;

        columns.update(sampler, -13, -7, 5, 0);
        long counts = compareWithTypeWriters(columns, sampler, rule, -13, 70, -7, 73, 5);
        assertTrue((counts >>> 32) > 0);
        assertTrue((int) counts > (counts >>> 32));

        columns.update(sampler, -12, -9, 5, 1);
        compareWithTypeWriters(columns, sampler, rule, -12, 71, -9, 74, 5);
        columns.update(sampler, -12, -9, 10, 2);
        compareWithTypeWriters(columns, sampler, rule, -12, 68, -9, 63, 10);
        compareWithTypeWriters(columns, sampler, rule, -10, 68, -11, 72, 10);
    }

    @Test
    void matchesAnEntireRainOrSnowSegmentAndAnEmptyWindow() {
        for (Biome biome : new Biome[] {Biomes.PLAINS, Biomes.ICE_PLAINS, Biomes.DESERT}) {
            WeatherColumns columns = new WeatherColumns();
            TestSampler sampler = new TestSampler(biome, 60, false);
            columns.update(sampler, 3, -4, 5, 0);

            long counts = compareWithTypeWriters(columns, sampler, (temperature, height) -> temperature,
                3, 64, -4, 65, 5);
            if (biome == Biomes.PLAINS) {
                assertEquals((int) counts, (int) (counts >>> 32));
                assertTrue((int) counts > 0);
            } else if (biome == Biomes.ICE_PLAINS) {
                assertEquals(0, counts >>> 32);
                assertTrue((int) counts > 0);
            } else {
                assertEquals(0, counts);
            }
        }
    }

    @Test
    void preservesTheTemperatureThresholdAndHeightClipping() {
        WeatherColumns columns = new WeatherColumns();
        TestSampler sampler = new TestSampler(Biomes.PLAINS, 62, true);
        columns.update(sampler, -7, 11, 5, 0);

        long counts = compareWithTypeWriters(columns, sampler,
            (temperature, height) -> (height & 1) == 0 ? 0.15F : Math.nextDown(0.15F),
            -7, 68, 11, 75, 5);

        assertTrue((counts >>> 32) > 0);
        assertTrue((int) counts > (counts >>> 32));
        assertTrue((int) counts < 11 * 11);
        assertEquals(0, compareWithTypeWriters(columns, sampler, (temperature, height) -> temperature,
            -7, 20, 11, 20, 5));
    }

    @Test
    void readsLightOnceForEachWrittenColumn() {
        WeatherColumns columns = new WeatherColumns();
        TestSampler sampler = new TestSampler(null, 62, true);
        columns.update(sampler, -3, 5, 5, 0);
        WeatherInstanceWriter writer = new WeatherInstanceWriter(columns, (temperature, height) -> temperature);

        long counts = writer.writeRainAndSnow(buffer(11 * 11 * 2), sampler, -3, 68, 5, 75, 5);

        assertEquals((int) counts, sampler.lightReads);
    }

    private static long compareWithTypeWriters(WeatherColumns columns, WeatherSampler sampler,
                                              WeatherInstanceWriter.TemperatureRule rule,
                                              int x, int y, int z, int cameraY, int radius) {
        int diameter = radius * 2 + 1;
        ByteBuffer expected = buffer(diameter * diameter);
        WeatherInstanceWriter legacy = new WeatherInstanceWriter(columns, rule);
        int rain = legacy.write(expected, sampler, x, y, z, cameraY, radius, true, 0);
        int total = legacy.write(expected, sampler, x, y, z, cameraY, radius, false, rain);
        AtomicInteger temperatureReads = new AtomicInteger();
        WeatherInstanceWriter combined = new WeatherInstanceWriter(columns, (temperature, height) -> {
            temperatureReads.incrementAndGet();
            return rule.atHeight(temperature, height);
        });
        ByteBuffer actual = buffer(diameter * diameter * 2);

        long counts = combined.writeRainAndSnow(actual, sampler, x, y, z, cameraY, radius);

        assertEquals(rain, (int) (counts >>> 32));
        assertEquals(total, (int) counts);
        assertEquals(total, temperatureReads.get());
        assertEquals(0, actual.position());
        assertEquals(expected.limit(total * WeatherInstanceWriter.STRIDE),
            actual.limit(total * WeatherInstanceWriter.STRIDE), "every instance byte must match the type writers");
        return counts;
    }

    private static ByteBuffer buffer(int instances) {
        return ByteBuffer.allocateDirect(instances * WeatherInstanceWriter.STRIDE).order(ByteOrder.nativeOrder());
    }

    private static final class TestSampler implements WeatherSampler {
        private final Biome fixedBiome;
        private final int groundHeight;
        private final boolean variedHeight;
        private int lightReads;

        private TestSampler(Biome fixedBiome, int groundHeight, boolean variedHeight) {
            this.fixedBiome = fixedBiome;
            this.groundHeight = groundHeight;
            this.variedHeight = variedHeight;
        }

        @Override
        public Biome biome(int x, int z) {
            if (fixedBiome != null) {
                return fixedBiome;
            }
            return switch (Math.floorMod(x * 3 + z * 5, 3)) {
                case 0 -> Biomes.PLAINS;
                case 1 -> Biomes.ICE_PLAINS;
                default -> Biomes.DESERT;
            };
        }

        @Override
        public int precipitationHeight(int x, int z) {
            return groundHeight + (variedHeight ? Math.floorMod(x * 11 + z * 13, 17) : 0);
        }

        @Override
        public int combinedLight(int x, int y, int z) {
            lightReads++;
            return ((Math.floorMod(x + y, 16) * 16) << 16) | (Math.floorMod(z - y, 16) * 16);
        }
    }
}
