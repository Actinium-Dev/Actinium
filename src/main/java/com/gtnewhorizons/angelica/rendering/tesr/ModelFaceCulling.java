package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEXTURE_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Removes complete model faces whose nearest-filtered texture samples all have zero alpha. */
public final class ModelFaceCulling {
    private static final long DEFAULT_BUDGET = 32L * 1024 * 1024;
    private static final int TEXTURE_ENTRY_BYTES = 512, SOURCE_ENTRY_BYTES = 64, SELECTION_ENTRY_BYTES = 128;
    /** Keeps the selected geometry and its removed-face count together without per-submission allocation. */
    public record Selection(TemplateBuffer template, int culledFaces) {}

    /** Supplies tracked texture metadata and a cold copy of level-zero alpha. */
    interface TextureAccess {
        /** Finds the texture object's current identity, including reused GL names. */
        TextureInfo info(int texture);

        /** Returns one alpha byte per texel in the texture's level-zero row order. */
        byte[] readAlpha(TextureInfo info);
    }

    private static final class TextureAccessImpl implements TextureAccess {
        @Override
        public TextureInfo info(int texture) {
            return TextureInfoCache.INSTANCE.getInfo(texture);
        }

        @Override
        public byte[] readAlpha(TextureInfo info) {
            final int texels = Math.multiplyExact(info.getWidth(), info.getHeight());
            final var context = GLStateManager.ctx();
            final PixelStoreState pack = GLStateManager.isCachingEnabled() ? context.pixelPackState : readPackState();
            final int pbo = context.boundPixelPackBuffer;
            final int binding = RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D);
            final ByteBuffer rgba = memAlloc(Math.multiplyExact(texels, 4));
            try {
                PixelStoreState.applyDiff(pack, PixelStoreState.DEFAULT, true);
                RENDER_BACKEND.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
                RENDER_BACKEND.bindTexture(GL11.GL_TEXTURE_2D, info.getId());
                RENDER_BACKEND.getTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
                final byte[] alpha = new byte[texels];
                for (int i = 0; i < texels; i++) alpha[i] = rgba.get(i * 4 + 3);
                return alpha;
            } finally {
                try {
                    RENDER_BACKEND.bindTexture(GL11.GL_TEXTURE_2D, binding);
                    RENDER_BACKEND.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo);
                    PixelStoreState.applyDiff(PixelStoreState.DEFAULT, pack, true);
                } finally {
                    memFree(rgba);
                }
            }
        }

        private static PixelStoreState readPackState() {
            return new PixelStoreState(RENDER_BACKEND.getInteger(GL11.GL_PACK_ALIGNMENT),
                RENDER_BACKEND.getInteger(GL11.GL_PACK_ROW_LENGTH), RENDER_BACKEND.getInteger(GL11.GL_PACK_SKIP_ROWS),
                RENDER_BACKEND.getInteger(GL11.GL_PACK_SKIP_PIXELS), RENDER_BACKEND.getInteger(GL12.GL_PACK_IMAGE_HEIGHT),
                RENDER_BACKEND.getInteger(GL12.GL_PACK_SKIP_IMAGES), RENDER_BACKEND.getBoolean(GL11.GL_PACK_SWAP_BYTES),
                RENDER_BACKEND.getBoolean(GL11.GL_PACK_LSB_FIRST));
        }
    }

    private static final class TextureEntry {
        final TextureInfo info;
        final int generation, stamp, target, baseLevel, wrapS, wrapT;
        final boolean generatedMipmaps;
        final int width, height;
        byte[] alpha;
        final Reference2ObjectOpenHashMap<TemplateBuffer, Selection> selections = new Reference2ObjectOpenHashMap<>();

        TextureEntry(TextureInfo info) {
            this.info = info;
            generation = info.getUploadGeneration();
            stamp = info.getChangeStamp();
            target = info.getTarget();
            baseLevel = info.getBaseLevel();
            generatedMipmaps = info.isGenerateMipmap();
            if (info.getTarget() == GL11.GL_TEXTURE_2D) {
                wrapS = info.getWrapS();
                wrapT = info.getWrapT();
                width = info.getWidth();
                height = info.getHeight();
            } else {
                wrapS = wrapT = width = height = 0;
            }
        }

        boolean current(TextureInfo current) {
            return current == info && generation == current.getUploadGeneration() && stamp == current.getChangeStamp()
                && target == current.getTarget()
                && baseLevel == current.getBaseLevel() && generatedMipmaps == current.isGenerateMipmap()
                && (info.getTarget() != GL11.GL_TEXTURE_2D || (wrapS == current.getWrapS() && wrapT == current.getWrapT()));
        }

        private boolean eligible(TextureInfo info) {
            if (info.getTarget() != GL11.GL_TEXTURE_2D || info.isWrittenOutsideUploads() || baseLevel != 0
                || generatedMipmaps || width <= 0 || height <= 0 || !supportedWrap(wrapS) || !supportedWrap(wrapT)
                || info.getMinFilter() != GL11.GL_NEAREST || info.getMagFilter() != GL11.GL_NEAREST) return false;
            final int format = info.getInternalFormat();
            return format == GL11.GL_RGBA || format == GL11.GL_RGBA8 || format == GL21.GL_SRGB8_ALPHA8;
        }
    }

    private final TextureAccess textures;
    private final Consumer<TemplateBuffer> retiredVariant;
    private final long budget;
    private final Int2ObjectLinkedOpenHashMap<TextureEntry> entries = new Int2ObjectLinkedOpenHashMap<>();
    private final Reference2ObjectLinkedOpenHashMap<TemplateBuffer, Selection> originals = new Reference2ObjectLinkedOpenHashMap<>();
    private long readbacks;
    private int variants;
    private int culledFaces;

    /** Retires derived geometry when a source texture or template changes. */
    public ModelFaceCulling(Consumer<TemplateBuffer> retiredVariant) {
        this(DEFAULT_BUDGET, retiredVariant);
    }

    /** Sets the resident CPU budget, including estimated cache-entry metadata and allocated vertex arrays. */
    public ModelFaceCulling(long budgetBytes, Consumer<TemplateBuffer> retiredVariant) {
        this(new TextureAccessImpl(), retiredVariant, budgetBytes);
    }

    ModelFaceCulling(TextureAccess textures, Consumer<TemplateBuffer> retiredVariant) {
        this(textures, retiredVariant, DEFAULT_BUDGET);
    }

    ModelFaceCulling(TextureAccess textures, Consumer<TemplateBuffer> retiredVariant, long budgetBytes) {
        if (budgetBytes <= 0) throw new IllegalArgumentException("Model face cache budget must be positive");
        this.textures = textures;
        this.retiredVariant = retiredVariant;
        budget = budgetBytes;
    }

    /**
     * Selects a cached variant. The caller establishes static cutout material, identity texture
     * coordinates and a render path without a shader pack before setting {@code eligible}.
     */
    public Selection select(TemplateBuffer source, int texture, boolean eligible) {
        if (!eligible || texture <= 0 || source.drawMode != GL11.GL_QUADS || (source.vertexCount & 3) != 0
            || source.vertexCount == 0) return original(source, null);
        final TextureInfo info = textures.info(texture);
        if (info == null) return original(source, null);
        TextureEntry entry = entries.get(texture);
        if (entry == null || !entry.current(info)) {
            if (entry != null) {
                entries.remove(texture);
                release(entry);
            }
            entry = new TextureEntry(info);
            final long texels = (long) entry.width * entry.height;
            final boolean readAlpha = entry.eligible(info)
                && texels <= budget - TEXTURE_ENTRY_BYTES - SOURCE_ENTRY_BYTES - SELECTION_ENTRY_BYTES;
            if (!makeRoom(TEXTURE_ENTRY_BYTES + (readAlpha ? texels : 0), null)) return original(source, null);
            if (readAlpha) {
                entry.alpha = textures.readAlpha(info);
                if (entry.alpha.length != Math.multiplyExact(entry.width, entry.height)) {
                    throw new IllegalArgumentException("Texture alpha does not match level-zero dimensions: " + info.getId());
                }
                readbacks++;
            }
            entries.put(texture, entry);
        }
        if (entry.alpha == null) return original(source, entry);
        Selection selection = entry.selections.get(source);
        if (selection == null) {
            final Selection original = original(source, entry);
            selection = cull(source, original, entry, budget - entryBytes(entry) - SELECTION_ENTRY_BYTES);
            if (!makeRoom(SELECTION_ENTRY_BYTES + (selection.culledFaces == 0 ? 0 : selection.template.allocatedBytes()), entry)) {
                selection = original;
                if (!makeRoom(SELECTION_ENTRY_BYTES, entry)) {
                    invalidate(texture);
                    return original;
                }
            }
            entry.selections.put(source, selection);
            if (selection.culledFaces != 0) {
                variants++;
                culledFaces += selection.culledFaces;
            }
        }
        return selection;
    }

    private Selection original(TemplateBuffer source, TextureEntry protectedEntry) {
        Selection original = originals.get(source);
        if (original == null) {
            original = new Selection(source, 0);
            if (makeRoom(SOURCE_ENTRY_BYTES, protectedEntry)) originals.put(source, original);
        }
        return original;
    }

    private boolean makeRoom(long additionalBytes, TextureEntry protectedEntry) {
        long used = cacheUsageBytes();
        while (used + additionalBytes > budget) {
            final var iterator = entries.values().iterator();
            TextureEntry victim = null;
            while (iterator.hasNext()) {
                final TextureEntry candidate = iterator.next();
                if (candidate != protectedEntry) {
                    victim = candidate;
                    iterator.remove();
                    break;
                }
            }
            if (victim != null) {
                used -= entryBytes(victim);
                release(victim);
            } else if (!originals.isEmpty()) {
                originals.removeFirst();
                used -= SOURCE_ENTRY_BYTES;
            } else return false;
        }
        return true;
    }

    private static Selection cull(TemplateBuffer source, Selection original, TextureEntry texture, long maximumBytes) {
        if (maximumBytes < 0) return original;
        long[] removedMask = null;
        int removed = 0;
        final int faceInts = 4 * VERTEX_SIZE;
        final int faces = source.vertexCount / 4;
        for (int face = 0; face < faces; face++) {
            if (transparentRectangle(source.data, face * faceInts, texture)) {
                if (removedMask == null) removedMask = new long[(faces + 63) >>> 6];
                removedMask[face >>> 6] |= 1L << (face & 63);
                removed++;
            }
        }
        if (removed == 0) return original;
        final int vertices = source.vertexCount - removed * 4;
        if ((long) vertices * VERTEX_SIZE * Integer.BYTES > maximumBytes) return original;
        final int[] kept = new int[vertices * VERTEX_SIZE];
        int write = 0;
        for (int face = 0; face < faces; face++) {
            if ((removedMask[face >>> 6] & (1L << (face & 63))) == 0) {
                System.arraycopy(source.data, face * faceInts, kept, write, faceInts);
                write += faceInts;
            }
        }
        return new Selection(new TemplateBuffer(kept, vertices, source.drawMode), removed);
    }

    private static boolean transparentRectangle(int[] data, int face, TextureEntry texture) {
        float minU = Float.POSITIVE_INFINITY, minV = Float.POSITIVE_INFINITY;
        float maxU = Float.NEGATIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
        for (int vertex = 0; vertex < 4; vertex++) {
            final int offset = face + vertex * VERTEX_SIZE + TEXTURE_INDEX;
            final float u = Float.intBitsToFloat(data[offset]);
            final float v = Float.intBitsToFloat(data[offset + 1]);
            if (!Float.isFinite(u) || !Float.isFinite(v) || u < 0 || u > 1 || v < 0 || v > 1) return false;
            minU = Math.min(minU, u);
            maxU = Math.max(maxU, u);
            minV = Math.min(minV, v);
            maxV = Math.max(maxV, v);
        }
        if (minU == maxU || minV == maxV) return false;
        int corners = 0;
        for (int vertex = 0; vertex < 4; vertex++) {
            final int offset = face + vertex * VERTEX_SIZE + TEXTURE_INDEX;
            final float u = Float.intBitsToFloat(data[offset]);
            final float v = Float.intBitsToFloat(data[offset + 1]);
            if ((u != minU && u != maxU) || (v != minV && v != maxV)) return false;
            final int bit = 1 << ((u == maxU ? 1 : 0) | (v == maxV ? 2 : 0));
            if ((corners & bit) != 0) return false;
            corners |= bit;
        }
        final int x0 = (int) Math.floor((double) Math.nextDown(minU) * texture.width);
        final int x1 = (int) Math.floor((double) Math.nextUp(maxU) * texture.width);
        final int y0 = (int) Math.floor((double) Math.nextDown(minV) * texture.height);
        final int y1 = (int) Math.floor((double) Math.nextUp(maxV) * texture.height);
        for (int y = y0; y <= y1; y++) {
            final int row = texel(y, texture.height, texture.wrapT) * texture.width;
            for (int x = x0; x <= x1; x++) {
                if (texture.alpha[row + texel(x, texture.width, texture.wrapS)] != 0) return false;
            }
        }
        return true;
    }

    private static boolean supportedWrap(int wrap) {
        return wrap == GL11.GL_REPEAT || wrap == GL12.GL_CLAMP_TO_EDGE || wrap == GL14.GL_MIRRORED_REPEAT;
    }

    private static int texel(int coordinate, int size, int wrap) {
        if (wrap == GL12.GL_CLAMP_TO_EDGE) return Math.clamp(coordinate, 0, size - 1);
        if (wrap == GL11.GL_REPEAT) return Math.floorMod(coordinate, size);
        final int period = Math.floorMod(coordinate, size * 2);
        return period < size ? period : size * 2 - period - 1;
    }

    /** Drops copies and variants belonging to a deleted or modified texture. */
    public void invalidate(int texture) {
        final TextureEntry entry = entries.remove(texture);
        if (entry != null) release(entry);
    }

    /** Releases every derived variant of a retired captured template. */
    public void invalidate(TemplateBuffer source) {
        originals.remove(source);
        final var iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            final TextureEntry entry = iterator.next();
            final Selection selection = entry.selections.remove(source);
            if (selection != null) release(selection);
            if (entry.selections.isEmpty()) {
                iterator.remove();
                release(entry);
            }
        }
    }

    /** Clears resource-generation state and retires all derived geometry. */
    public void clear() {
        final var iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            final TextureEntry entry = iterator.next();
            iterator.remove();
            release(entry);
        }
        originals.clear();
    }

    private void release(TextureEntry entry) {
        for (Selection selection : entry.selections.values()) release(selection);
    }

    private void release(Selection selection) {
        if (selection.culledFaces == 0) return;
        variants--;
        culledFaces -= selection.culledFaces;
        retiredVariant.accept(selection.template);
    }

    /** Bytes retained by alpha texels and derived templates' source and software scratch arrays. */
    public long cachedBytes() {
        long bytes = 0;
        for (TextureEntry entry : entries.values()) {
            if (entry.alpha != null) bytes += entry.alpha.length;
            for (Selection selection : entry.selections.values()) {
                if (selection.culledFaces != 0) bytes += selection.template.allocatedBytes();
            }
        }
        return bytes;
    }

    /** Budget usage includes fixed metadata allowances and scratch allocated since the last cold insertion. */
    public long cacheUsageBytes() {
        long bytes = (long) originals.size() * SOURCE_ENTRY_BYTES;
        for (TextureEntry entry : entries.values()) bytes += entryBytes(entry);
        return bytes;
    }

    private static long entryBytes(TextureEntry entry) {
        long bytes = TEXTURE_ENTRY_BYTES + (entry.alpha == null ? 0 : entry.alpha.length)
            + (long) entry.selections.size() * SELECTION_ENTRY_BYTES;
        for (Selection selection : entry.selections.values()) {
            if (selection.culledFaces != 0) bytes += selection.template.allocatedBytes();
        }
        return bytes;
    }

    /** Number of resident templates with at least one removed face. */
    public int variantCount() { return variants; }

    /** Total removed faces represented by resident variants. */
    public int culledFaces() { return culledFaces; }

    /** Successful cold texture copies since this helper was created. */
    public long readbackCount() { return readbacks; }
}
