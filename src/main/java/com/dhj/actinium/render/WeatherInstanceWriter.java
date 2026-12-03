package com.dhj.actinium.render;

import com.gtnewhorizons.angelica.glsm.ffp.WeatherInstancedAttribs;

import java.nio.ByteBuffer;

/**
 * Writes cached precipitation columns into rain and snow segments using the world's temperature rule.
 */
public final class WeatherInstanceWriter {

    /** Byte offset of the {@code vec4 columnSpan} attribute, from the shared glsm layout. */
    public static final int OFFSET_COLUMN_SPAN = WeatherInstancedAttribs.OFFSET_COLUMN_SPAN;

    /** Byte offset of the {@code vec4 jitter} attribute, from the shared glsm layout. */
    public static final int OFFSET_JITTER = WeatherInstancedAttribs.OFFSET_JITTER;

    /** Byte offset of the {@code vec4 params} attribute, from the shared glsm layout. */
    public static final int OFFSET_PARAMS = WeatherInstancedAttribs.OFFSET_PARAMS;

    /** Byte distance between two instances, from the shared glsm layout. */
    public static final int STRIDE = WeatherInstancedAttribs.STRIDE;

    /** Vanilla threshold on the height adjusted temperature: at or above it the column rains. */
    private static final float RAIN_TEMPERATURE = 0.15F;

    /** Packed light of a fully lit block, used to lerp the snow lightmap towards daylight. */
    private static final int FULL_DAYLIGHT = 15728880;

    /**
     * Vanilla temperature adjustment for the precipitation height.
     *
     * <p>The column temperature is sampled at the column bottom, but vanilla decides rain against
     * snow with the temperature the biome provider reports for the height the precipitation lands
     * on. Dimensions and dimension mods override that adjustment, so it has to come from the world
     * rather than from a constant.</p>
     */
    @FunctionalInterface
    public interface TemperatureRule {

        /**
         * Returns the temperature used for the rain decision.
         *
         * @param temperature temperature sampled at the column bottom
         * @param height      precipitation height of the column
         * @return the height adjusted temperature
         */
        float atHeight(float temperature, int height);
    }

    /**
     * Receives every cached column of the window that needs weather geometry.
     *
     * <p>The vanilla fallback and the instance writer must draw the same columns, so the selection
     * lives here once and both consumers only decide how to emit a column.</p>
     */
    interface ColumnVisitor {

        /**
         * Accepts one drawable column.
         *
         * @param slot   ring slot of the column in the cache
         * @param x      block x of the column
         * @param z      block z of the column
         * @param bottom y the quad starts at, clamped to the window
         * @param top    y the quad ends at, clamped to the window
         * @param lightY y the column light is sampled at, which is not the quad bottom: vanilla
         *               samples the higher of the precipitation height and the camera block height
         * @param rain   whether the column rains instead of snowing
         */
        void column(int slot, int x, int z, int bottom, int top, int lightY, boolean rain);
    }

    private final WeatherColumns columns;
    private final TemperatureRule temperatureRule;

    /**
     * Creates a writer over one column cache.
     *
     * @param columns         cache holding the sampled columns
     * @param temperatureRule world rule that decides rain against snow
     */
    public WeatherInstanceWriter(WeatherColumns columns, TemperatureRule temperatureRule) {
        this.columns = columns;
        this.temperatureRule = temperatureRule;
    }

    /**
     * Writes the instance data of one precipitation type into the buffer.
     *
     * <p>The buffer is written at absolute offsets starting at {@code firstInstance}, so the caller
     * can append the snow segment after the rain segment without moving the buffer position. A
     * buffer too small for the written instances fails with an index out of bounds, which keeps a
     * sizing mistake from silently dropping weather.</p>
     *
     * @param target        direct buffer sized for the instance capacity
     * @param sampler       world reads for the column light
     * @param centerX       block x of the camera, centre of the window
     * @param centerY       block y of the camera, the window is clamped around it
     * @param centerZ       block z of the camera, centre of the window
     * @param cameraBlockY  interpolated camera block y, the height the column light is sampled at
     * @param radius        column radius of the window
     * @param wantRain      whether the rain segment or the snow segment is written
     * @param firstInstance index the first written instance goes to
     * @return the index after the last written instance, which is the rain instance count after the
     *         rain pass and the total instance count after the snow pass
     */
    public int write(ByteBuffer target, WeatherSampler sampler, int centerX, int centerY, int centerZ,
                     int cameraBlockY, int radius, boolean wantRain, int firstInstance) {
        final ColumnWriter writer = new ColumnWriter(target, sampler, centerX, centerZ, wantRain, firstInstance);
        forEachColumn(centerX, centerY, centerZ, cameraBlockY, radius, writer);
        return writer.nextInstance;
    }

    /**
     * Writes both precipitation types in one window traversal, preserving row major order within each segment.
     *
     * @param target staging buffer with room for twice the window's maximum instance count
     * @param sampler world reads for the column light
     * @param centerX camera block x
     * @param centerY camera block y used to clip the columns
     * @param centerZ camera block z
     * @param cameraBlockY interpolated camera block y used for light sampling
     * @param radius column radius of the window
     * @return rain count in the high 32 bits and total instance count in the low 32 bits
     */
    public long writeRainAndSnow(ByteBuffer target, WeatherSampler sampler, int centerX, int centerY, int centerZ,
                                 int cameraBlockY, int radius) {
        int diameter = radius * 2 + 1;
        int snowStart = diameter * diameter;
        SplitColumnWriter writer = new SplitColumnWriter(target, sampler, centerX, centerZ, snowStart);
        forEachColumn(centerX, centerY, centerZ, cameraBlockY, radius, writer);
        int snowCount = writer.nextSnow - snowStart;
        if (snowCount > 0) {
            target.put(writer.nextRain * STRIDE, target, snowStart * STRIDE, snowCount * STRIDE);
        }
        return ((long) writer.nextRain << 32) | (writer.nextRain + snowCount);
    }

    /**
     * Visits every cached column of the window that needs a quad, in row major window order.
     *
     * @param centerX      block x of the camera, centre of the window
     * @param centerY      block y of the camera, the window is clamped around it
     * @param centerZ      block z of the camera, centre of the window
     * @param cameraBlockY interpolated camera block y, the height the column light is sampled at
     * @param radius       column radius of the window
     * @param visitor      receives the columns that survive the selection
     */
    void forEachColumn(int centerX, int centerY, int centerZ, int cameraBlockY, int radius,
                       ColumnVisitor visitor) {
        for (int z = centerZ - radius; z <= centerZ + radius; z++) {
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                if (!columns.covers(x, z)) continue;
                final int slot = columns.slotAt(x, z);
                if (!columns.precipitatesAtSlot(slot)) continue;

                final int precipitationHeight = columns.heightAtSlot(slot);
                final int bottom = Math.max(centerY - radius, precipitationHeight);
                final int top = Math.max(centerY + radius, precipitationHeight);
                if (bottom == top) continue;

                final int lightY = Math.max(precipitationHeight, cameraBlockY);
                final float temperature = temperatureRule.atHeight(
                        columns.temperatureAtSlot(slot, bottom), precipitationHeight);
                visitor.column(slot, x, z, bottom, top, lightY, temperature >= RAIN_TEMPERATURE);
            }
        }
    }

    /**
     * Writes the columns of one precipitation type into the instance buffer.
     */
    private final class ColumnWriter implements ColumnVisitor {

        private final ByteBuffer target;
        private final WeatherSampler sampler;
        private final int centerX;
        private final int centerZ;
        private final boolean wantRain;
        private int nextInstance;

        private ColumnWriter(ByteBuffer target, WeatherSampler sampler, int centerX, int centerZ,
                             boolean wantRain, int firstInstance) {
            this.target = target;
            this.sampler = sampler;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.wantRain = wantRain;
            this.nextInstance = firstInstance;
        }

        @Override
        public void column(int slot, int x, int z, int bottom, int top, int lightY, boolean rain) {
            if (rain != wantRain) return;

            writeColumn(target, sampler, nextInstance++, centerX, centerZ, slot, x, z, bottom, top, lightY, rain);
        }
    }

    private final class SplitColumnWriter implements ColumnVisitor {
        private final ByteBuffer target;
        private final WeatherSampler sampler;
        private final int centerX;
        private final int centerZ;
        private int nextRain;
        private int nextSnow;

        private SplitColumnWriter(ByteBuffer target, WeatherSampler sampler, int centerX, int centerZ, int snowStart) {
            this.target = target;
            this.sampler = sampler;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.nextSnow = snowStart;
        }

        @Override
        public void column(int slot, int x, int z, int bottom, int top, int lightY, boolean rain) {
            int instance = rain ? nextRain++ : nextSnow++;
            writeColumn(target, sampler, instance, centerX, centerZ, slot, x, z, bottom, top, lightY, rain);
        }
    }

    private void writeColumn(ByteBuffer target, WeatherSampler sampler, int instance, int centerX, int centerZ,
                             int slot, int x, int z, int bottom, int top, int lightY, boolean rain) {
        final int combinedLight = columns.lightAtSlot(sampler, slot, x, z, lightY);
        final int brightness = rain ? combinedLight : (combinedLight * 3 + FULL_DAYLIGHT) / 4;
        final float jitter = columns.jitterAtSlot(slot, 0);
        WeatherInstancedAttribs.putColumn(target, instance, x - centerX, z - centerZ, bottom, top,
            rain ? 0.0F : jitter,
            rain ? 0.0F : columns.jitterAtSlot(slot, 1),
            rain ? 0.0F : columns.jitterAtSlot(slot, 2),
            rain ? 0.0F : columns.jitterAtSlot(slot, 3),
            brightness, rain ? columns.hashAtSlot(slot) : 0,
            rain ? WeatherInstancedAttribs.RAIN_SCROLL_BASE + jitter : 1.0F,
            WeatherInstancedAttribs.SOURCE_VANILLA, 1.0F, 1.0F, 1.0F, 1.0F,
            rain ? WeatherInstancedAttribs.RAIN_PERIOD : WeatherInstancedAttribs.SNOW_PERIOD,
            rain ? 0.0F : WeatherInstancedAttribs.SNOW_U_DRIFT,
            rain ? 0.0F : WeatherInstancedAttribs.SNOW_V_DRIFT,
            rain ? WeatherInstancedAttribs.RAIN_FADE : WeatherInstancedAttribs.SNOW_FADE);
    }
}
