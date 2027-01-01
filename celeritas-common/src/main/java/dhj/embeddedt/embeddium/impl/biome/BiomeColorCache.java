package dhj.embeddedt.embeddium.impl.biome;

import dhj.embeddedt.embeddium.impl.common.util.MathUtil;
import dhj.embeddedt.embeddium.impl.util.color.BoxBlur;
import dhj.embeddedt.embeddium.impl.util.color.BoxBlur.ColorBuffer;
import dhj.embeddedt.embeddium.impl.util.position.PositionalSupplier;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;

import java.util.Arrays;

/** A single snapshot owner may query the cache, including after a deferred mesh handoff. */
public abstract class BiomeColorCache<BIOME, RESOLVER> {
    private static final int NEIGHBOR_BLOCK_RADIUS = 2;
    protected static final int VOLUME_WIDTH = 16 + NEIGHBOR_BLOCK_RADIUS * 2;
    private final PositionalSupplier<BIOME> biomeData;
    private final Reference2ReferenceOpenHashMap<RESOLVER, ResolverSlices> slices = new Reference2ReferenceOpenHashMap<>();
    private final int blendRadius, sourceWidth, outputWidth;
    private final ColorBuffer scratch;
    private ColorBuffer source;
    private int minX, minY, minZ;
    private long populateStamp = 1;

    public BiomeColorCache(PositionalSupplier<BIOME> biomeData, int blendRadius) {
        this(biomeData, blendRadius, false);
    }

    /** Only callers that bound tint queries to the block volume can discard the filter border. */
    protected BiomeColorCache(PositionalSupplier<BIOME> biomeData, int blendRadius, boolean volumeOnly) {
        this.biomeData = biomeData;
        this.blendRadius = MathUtil.clamp(blendRadius, 0, 14);
        this.sourceWidth = VOLUME_WIDTH + this.blendRadius * 2;
        this.outputWidth = volumeOnly ? VOLUME_WIDTH : this.sourceWidth;
        this.scratch = this.blendRadius == 0 ? null : new ColorBuffer(sourceWidth, outputWidth);
    }

    public void update(SectionPos origin) {
        int margin = (this.outputWidth - 16) / 2;
        this.minX = origin.minX() - margin;
        this.minY = origin.minY() - NEIGHBOR_BLOCK_RADIUS;
        this.minZ = origin.minZ() - margin;
        this.populateStamp++;
    }

    public int getColor(RESOLVER resolver, int blockX, int blockY, int blockZ) {
        int x = MathUtil.clamp(blockX, minX, minX + outputWidth - 1) - minX;
        int y = MathUtil.clamp(blockY, minY, minY + VOLUME_WIDTH - 1) - minY;
        int z = MathUtil.clamp(blockZ, minZ, minZ + outputWidth - 1) - minZ;
        ResolverSlices layers = slices.get(resolver);
        if (layers == null) {
            layers = new ResolverSlices();
            slices.put(resolver, layers);
        }
        Slice layer = layers.layers[y];
        if (layer == null) {
            layers.layers[y] = layer = new Slice(outputWidth);
        }
        if (layer.stamp != populateStamp) {
            if (blendRadius > 0) {
                populateBlended(resolver, minY + y, layers, layer.colors);
            }
            layer.postProcess = shouldPostProcessColors(resolver);
            if (blendRadius == 0 || layer.postProcess) {
                Arrays.fill(layer.ready, 0L);
            }
            layer.stamp = populateStamp;
        }
        if (blendRadius > 0 && !layer.postProcess) {
            return layer.colors.get(x, z);
        }

        int index = z * outputWidth + x;
        int word = index >>> 6;
        long bit = 1L << (index & 63);
        if ((layer.ready[word] & bit) == 0) {
            int worldX = minX + x, worldY = minY + y, worldZ = minZ + z;
            int color = blendRadius == 0 ? sample(resolver, worldX, worldY, worldZ) : layer.colors.get(x, z);
            if (layer.postProcess) {
                color = postProcessColor(resolver, worldX, worldY, worldZ, color);
            }
            layer.colors.set(x, z, color);
            layer.ready[word] |= bit;
            return color;
        }
        return layer.colors.get(x, z);
    }

    private int sample(RESOLVER resolver, int x, int y, int z) {
        return resolveColor(resolver, biomeData.getAt(x, y, z), x, y, z);
    }

    protected abstract int resolveColor(RESOLVER resolver, BIOME biome, int worldX, int worldY, int worldZ);

    /** Index of a requested output column, shared by every height and resolver of this snapshot. */
    protected final int columnIndex(int worldX, int worldZ) {
        return (worldZ - minZ) * outputWidth + (worldX - minX);
    }

    protected boolean shouldPostProcessColors() {
        return false;
    }

    /** A resolver can bypass the per-position tracking when its adjustment is disabled. */
    protected boolean shouldPostProcessColors(RESOLVER resolver) {
        return shouldPostProcessColors();
    }

    /** Called once per requested position, after filtering, including on uniform layers. */
    protected int postProcessColor(RESOLVER resolver, int worldX, int worldY, int worldZ, int color) {
        return color;
    }

    private void populateBlended(RESOLVER resolver, int worldY, ResolverSlices layers, ColorBuffer output) {
        int border = (sourceWidth - outputWidth) / 2;
        if (border == 0) {
            if (!fill(resolver, worldY, output, minX, minZ)) BoxBlur.blur(output, scratch, blendRadius);
            return;
        }

        // A modded resolver can request another tint while we are still populating this input.
        ColorBuffer input = source != null ? source : new ColorBuffer(sourceWidth, sourceWidth);
        source = null;
        try {
            if (fill(resolver, worldY, input, minX - border, minZ - border)) {
                output.copyFrom(input, border, border);
                return;
            }

            // Resolver callbacks still run at every input position. Only identical fully sampled
            // layers can reuse the numerical filter, before any height-dependent post-processing.
            ColorBuffer previous = layers.blendInput;
            if (layers.blendStamp == populateStamp && input.contentEquals(previous)) {
                output.copyFrom(layers.blendOutput, 0, 0);
                return;
            }

            BoxBlur.blurInterior(input, scratch, output, blendRadius);
            if (layers.blendOutput == null) {
                layers.blendOutput = new ColorBuffer(outputWidth, outputWidth);
            }
            layers.blendOutput.copyFrom(output, 0, 0);
            layers.blendInput = input;
            layers.blendStamp = populateStamp;
            input = previous;
        } finally {
            if (input != null) source = input;
        }
    }

    private boolean fill(RESOLVER resolver, int worldY, ColorBuffer input, int startX, int startZ) {
        int firstSeenColor = 0;
        boolean uniform = true;
        for (int z = 0; z < sourceWidth; z++) {
            for (int x = 0; x < sourceWidth; x++) {
                int color = sample(resolver, startX + x, worldY, startZ + z);
                // Preserve the legacy treatment of leading zero colors when deciding whether to blur.
                if (firstSeenColor == 0) {
                    firstSeenColor = color;
                } else if (firstSeenColor != color) {
                    uniform = false;
                }
                input.set(x, z, color);
            }
        }
        return uniform;
    }

    private static final class ResolverSlices {
        final Slice[] layers = new Slice[VOLUME_WIDTH];
        ColorBuffer blendInput;
        ColorBuffer blendOutput;
        long blendStamp;
    }

    private static final class Slice {
        final ColorBuffer colors;
        final long[] ready;
        long stamp;
        boolean postProcess;

        Slice(int width) {
            colors = new ColorBuffer(width, width);
            ready = new long[(width * width + 63) >>> 6];
        }
    }
}
