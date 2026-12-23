package com.dhj.actinium.render;

import java.util.Map;
import java.util.LinkedHashMap;

import com.dhj.actinium.compat.batch.celeritasextra.CeleritasExtraBatchCompatibility;
import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.render.terrain.sprite.SpriteUtil;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.rendering.items.ItemModelGeometry;
import com.gtnewhorizons.angelica.rendering.items.ItemTintColors;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.model.BakedItemModel;
import net.minecraftforge.client.model.PerspectiveMapWrapper;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Set;

public final class FastLitItemDisplayListCache {
    private static final int MAX_ENTRIES = Integer.getInteger("actinium.fastLitItemDisplayListCacheSize", 256);
    private static final String BAKED_GUI_ITEM_MODEL = "net.minecraftforge.client.model.BakedItemModel$BakedGuiItemModel";
    private static final String VANILLA_MODEL_WRAPPER_BAKED = "net.minecraftforge.client.model.ModelLoader$VanillaModelWrapper$1";
    private static final String FOAMY_DYNAMIC_ITEM_MODEL = "pl.asie.foamfix.client.FoamyItemLayerModel$DynamicItemModel";
    private static final String FOAMY_STATIC_3D_ITEM_MODEL = "pl.asie.foamfix.client.FoamyItemLayerModel$Static3DItemModel";
    private static final String FOAMY_DYNAMIC_3D_ITEM_MODEL = "pl.asie.foamfix.client.FoamyItemLayerModel$Dynamic3DItemModel";
    private static final int CACHEABLE_QUADS = 0;
    private static final int NON_ITEM_FORMAT = 1;

    private static final Object2ObjectLinkedOpenHashMap<CacheKey, CachedDisplayList> CACHE = new Object2ObjectLinkedOpenHashMap<>(64, 0.75F);
    private static final Object2IntMap<String> unstableModelSamples = new Object2IntOpenHashMap<>();
    private static int hits;
    private static int misses;
    private static int compiles;
    private static int fallbacks;
    private static int disabledFallbacks;
    private static int recordingFallbacks;
    private static int unstableModelFallbacks;
    private static int nonItemFormatFallbacks;
    private static int tintedQuadFallbacks;
    private static int compileFailedFallbacks;
    private static final Object2IntMap<String> nonItemFormatSamples = new Object2IntOpenHashMap<>();
    private static int dynamicVertexFallbacks;
    private static int modifications;
    private static final int[] NO_COLORS = new int[0];
    private static final CacheKey LOOKUP = new CacheKey(null, NO_COLORS);

    private FastLitItemDisplayListCache() {
    }

    public static synchronized CachedDisplayList getOrCompile(RenderItem renderItem, IBakedModel model, List<BakedQuad> quads, int color, ItemStack stack) {
        return getOrCompile(renderItem, model, quads, null, color, stack);
    }

    /** Uses the item cache's stable source before the caller repeats directional queries or flattening. */
    static synchronized CachedDisplayList getOrCompile(RenderItem renderItem, IBakedModel model,
                                                       ItemModelGeometry geometry, int color, ItemStack stack) {
        return getOrCompile(renderItem, model, geometry.quads(), geometry, color, stack);
    }

    private static CachedDisplayList getOrCompile(RenderItem renderItem, IBakedModel model, List<BakedQuad> quads,
                                                  ItemModelGeometry geometry, int color, ItemStack stack) {
        if (MAX_ENTRIES <= 0) {
            recordFallback(FallbackReason.DISABLED, model, null);
            return null;
        }

        if (GLStateManager.isRecordingDisplayList()) {
            recordFallback(FallbackReason.RECORDING, model, null);
            return null;
        }

        if (geometry == null && !isStableModel(model)) {
            recordFallback(FallbackReason.UNSTABLE_MODEL, model, null);
            return null;
        }

        if (geometry == null && (CeleritasExtraBatchCompatibility.active() || PulsarBatchCompatibility.requiresVertexTint())) {
            recordFallback(FallbackReason.DYNAMIC_VERTICES, model, null);
            return null;
        }

        int cacheability = geometry == null ? getCacheability(quads)
            : geometry.itemFormat() ? CACHEABLE_QUADS : NON_ITEM_FORMAT;
        if (cacheability != CACHEABLE_QUADS) {
            recordFallback(FallbackReason.NON_ITEM_FORMAT, model, quads);
            return null;
        }

        int[] colors = geometry == null ? getQuadColors(renderItem.itemColors, quads, color, stack)
            : geometry.layerColors(renderItem.itemColors, color, stack);
        CachedDisplayList cached = getCached(LOOKUP.set(model, colors));
        if (cached != null) {
            hits++;
            return cached;
        }

        misses++;
        cached = geometry == null ? compile(renderItem, quads, color, stack)
            : compile(renderItem, geometry, colors);
        if (cached == null) {
            recordFallback(FallbackReason.COMPILE_FAILED, model, null);
            return null;
        }

        putCached(new CacheKey(model, colors), cached);
        compiles++;
        return cached;
    }

    /**
     * Requires the cache class monitor, also held by delete callbacks during clear.
     */
    static CachedDisplayList getCached(CacheKey key) {
        assert Thread.holdsLock(FastLitItemDisplayListCache.class);
        final CacheKey previousLast = CACHE.isEmpty() ? null : CACHE.lastKey();
        final CachedDisplayList cached = CACHE.getAndMoveToLast(key);
        if (!CACHE.isEmpty() && CACHE.lastKey() != previousLast) modifications++;
        return cached;
    }

    /**
     * Requires the cache class monitor so eviction and resource deletion remain one operation.
     */
    static void putCached(CacheKey key, CachedDisplayList cached) {
        assert Thread.holdsLock(FastLitItemDisplayListCache.class);
        final boolean inserted = !CACHE.containsKey(key);
        final CacheKey previousLast = CACHE.isEmpty() ? null : CACHE.lastKey();
        CACHE.putAndMoveToLast(key, cached);
        if (inserted || CACHE.lastKey() != previousLast) modifications++;
        if (inserted && CACHE.size() > MAX_ENTRIES) {
            final CacheKey eldest = CACHE.firstKey();
            CACHE.get(eldest).delete();
            if (!CACHE.isEmpty() && CACHE.firstKey() == eldest) {
                CACHE.removeFirst();
                modifications++;
            } else if (CACHE.containsKey(eldest)) {
                CACHE.remove(eldest);
                modifications++;
            }
        }
    }

    public static synchronized void clear() {
        final int expectedModifications = modifications;
        for (var iterator = CACHE.values().iterator(); iterator.hasNext(); ) {
            if (modifications != expectedModifications) {
                throw new ConcurrentModificationException("Display-list cache changed while deleting lists");
            }
            iterator.next().delete();
        }
        modifications++;
        CACHE.clear();
        LOOKUP.set(null, NO_COLORS);
    }

    /** Whether the model class guarantees the same quads on every frame, so a captured mesh stays valid. */
    public static boolean isStableModel(IBakedModel model) {
        Class<?> modelClass = model.getClass();
        // Subclasses can override getQuads instead of delegating to the parent.
        while (modelClass == PerspectiveMapWrapper.class) {
            model = ((PerspectiveMapWrapper) model).parent;
            modelClass = model.getClass();
        }
        if (modelClass == SimpleBakedModel.class || modelClass == BakedItemModel.class) {
            return true;
        }
        String modelClassName = modelClass.getName();
        return BAKED_GUI_ITEM_MODEL.equals(modelClassName)
            || VANILLA_MODEL_WRAPPER_BAKED.equals(modelClassName)
            || FOAMY_DYNAMIC_ITEM_MODEL.equals(modelClassName)
            || FOAMY_STATIC_3D_ITEM_MODEL.equals(modelClassName)
            || FOAMY_DYNAMIC_3D_ITEM_MODEL.equals(modelClassName);
    }

    private static int getCacheability(List<BakedQuad> quads) {
        final var size = quads.size();
        final Object[] array = quads instanceof ObjectArrayList<?> arrayList ? arrayList.elements() : null;
        for (int i = 0; i < size; i++) {
            BakedQuad quad = array == null ? quads.get(i) : (BakedQuad) array[i];
            if (!isItemFormat(quad)) {
                return NON_ITEM_FORMAT;
            }

        }

        return CACHEABLE_QUADS;
    }

    /**
     * Resolves the colour the vanilla quad loop multiplies into every vertex of each quad: the item
     * colour table for a tinted quad of a non-empty stack, the given colour otherwise.
     *
     * @return one colour per quad, in list order
     */
    public static int[] getQuadColors(ItemColors itemColors, List<BakedQuad> quads, int color, ItemStack stack) {
        int[] colors = new int[quads.size()];
        final boolean resolveTint = color == -1 && stack != null && !stack.isEmpty();
        fillQuadColors(itemColors, quads, color, stack, colors, 0, resolveTint);
        return colors;
    }

    /**
     * Resolves quad colours in face order without building a flattened quad list.
     *
     * @return one colour per quad, in face and list order
     */
    public static int[] getQuadColors(ItemColors itemColors, List<BakedQuad>[] faces, int color, ItemStack stack) {
        int size = 0;
        for (List<BakedQuad> face : faces) {
            size += face.size();
        }
        final int[] colors = new int[size];
        final boolean resolveTint = color == -1 && stack != null && !stack.isEmpty();
        int offset = 0;
        for (List<BakedQuad> face : faces) {
            offset += fillQuadColors(itemColors, face, color, stack, colors, offset, resolveTint);
        }
        return colors;
    }

    private static int fillQuadColors(ItemColors itemColors, List<BakedQuad> quads, int color, ItemStack stack,
                                      int[] colors, int offset, boolean resolveTint) {
        final int size = quads.size();
        final Object[] array = quads instanceof ObjectArrayList<?> arrayList ? arrayList.elements() : null;

        for (int i = 0; i < size; i++) {
            BakedQuad quad = array == null ? quads.get(i) : (BakedQuad) array[i];
            colors[offset + i] = resolveTint
                ? ItemTintColors.resolve(itemColors, quad.getTintIndex(), color, stack) : color;
        }

        return size;
    }

    /** Whether the quad carries the 28 byte vertex layout {@code RenderItem.renderQuads} writes. */
    public static boolean isItemFormat(BakedQuad quad) {
        return DefaultVertexFormats.ITEM.equals(quad.getFormat());
    }

    private static CachedDisplayList compile(RenderItem renderItem, List<BakedQuad> quads, int color, ItemStack stack) {
        int list = GLSMDraws.glGenLists(1);
        if (list == 0) {
            return null;
        }

        ObjectArrayList<TextureAtlasSprite> sprites = collectSprites(quads);
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        try {
            Tessellator tessellator = Tessellator.getInstance();
            BufferBuilder buffer = tessellator.getBuffer();
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
            renderItem.renderQuads(buffer, quads, color, stack);
            tessellator.draw();
        } finally {
            GLSMDraws.glEndList();
        }

        return new CachedDisplayList(list, sprites);
    }

    private static CachedDisplayList compile(RenderItem renderItem, ItemModelGeometry geometry, int[] colors) {
        final int list = GLSMDraws.glGenLists(1);
        if (list == 0) return null;
        final TextureAtlasSprite[] sprites = geometry.sprites();
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        try {
            final Tessellator tessellator = Tessellator.getInstance();
            final BufferBuilder buffer = tessellator.getBuffer();
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
            final ItemModelGeometry.Layer[] layers = geometry.layers();
            for (int i = 0; i < layers.length; i++) {
                renderItem.renderQuads(buffer, layers[i].quads(), colors[i], ItemStack.EMPTY);
            }
            tessellator.draw();
        } finally {
            GLSMDraws.glEndList();
        }
        return new CachedDisplayList(list, sprites);
    }

    private static ObjectArrayList<TextureAtlasSprite> collectSprites(List<BakedQuad> quads) {
        Set<TextureAtlasSprite> seen = new ReferenceOpenHashSet<>();
        ObjectArrayList<TextureAtlasSprite> sprites = new ObjectArrayList<>();

        final var size = quads.size();
        final Object[] array = quads instanceof ObjectArrayList<?> arrayList ? arrayList.elements() : null;
        for (int i = 0; i < size; i++) {
            BakedQuad quad = array == null ? quads.get(i) : (BakedQuad) array[i];
            TextureAtlasSprite sprite = quad.getSprite();
            if (sprite != null && seen.add(sprite)) {
                sprites.add(sprite);
            }
        }

        return sprites;
    }

    public static synchronized Map<String, Number> collectStatsAndReset() {
        Map<String, Number> stats = new LinkedHashMap<>();
        stats.put("fastLitItem.entries", CACHE.size());
        stats.put("fastLitItem.maxEntries", MAX_ENTRIES);
        stats.put("fastLitItem.hits", hits);
        stats.put("fastLitItem.misses", misses);
        stats.put("fastLitItem.compiles", compiles);
        stats.put("fastLitItem.fallbacks", fallbacks);
        stats.put("fastLitItem.disabledFallbacks", disabledFallbacks);
        stats.put("fastLitItem.recordingFallbacks", recordingFallbacks);
        stats.put("fastLitItem.unstableModelFallbacks", unstableModelFallbacks);
        stats.put("fastLitItem.nonItemFormatFallbacks", nonItemFormatFallbacks);
        stats.put("fastLitItem.tintedQuadFallbacks", tintedQuadFallbacks);
        stats.put("fastLitItem.compileFailedFallbacks", compileFailedFallbacks);
        stats.put("fastLitItem.dynamicVertexFallbacks", dynamicVertexFallbacks);
        unstableModelSamples.forEach((name, count) -> stats.put("fastLitItem.unstableModel." + name, count));
        nonItemFormatSamples.forEach((name, count) -> stats.put("fastLitItem.nonItemFormat." + name, count));
        hits = 0;
        misses = 0;
        compiles = 0;
        fallbacks = 0;
        disabledFallbacks = 0;
        recordingFallbacks = 0;
        unstableModelFallbacks = 0;
        nonItemFormatFallbacks = 0;
        tintedQuadFallbacks = 0;
        compileFailedFallbacks = 0;
        dynamicVertexFallbacks = 0;
        unstableModelSamples.clear();
        nonItemFormatSamples.clear();
        return stats;
    }

    private static void recordFallback(FallbackReason reason, IBakedModel model, List<BakedQuad> quads) {
        fallbacks++;
        switch (reason) {
            case DISABLED:
                disabledFallbacks++;
                break;
            case RECORDING:
                recordingFallbacks++;
                break;
            case UNSTABLE_MODEL:
                unstableModelFallbacks++;
                incrementSample(unstableModelSamples, model.getClass().getName());
                break;
            case NON_ITEM_FORMAT:
                nonItemFormatFallbacks++;
                sampleNonItemFormat(quads);
                break;
            case TINTED_QUAD:
                tintedQuadFallbacks++;
                break;
            case COMPILE_FAILED:
                compileFailedFallbacks++;
                break;
            case DYNAMIC_VERTICES:
                dynamicVertexFallbacks++;
                break;
        }
    }

    private static void sampleNonItemFormat(List<BakedQuad> quads) {
        if (quads == null) {
            return;
        }

        final var size = quads.size();
        final Object[] array = quads instanceof ObjectArrayList<?> arrayList ? arrayList.elements() : null;
        for (int i = 0; i < size; i++) {
            BakedQuad quad = array == null ? quads.get(i) : (BakedQuad) array[i];
            if (!isItemFormat(quad)) {
                incrementSample(nonItemFormatSamples, String.valueOf(quad.getFormat()));
                return;
            }
        }
    }

    private static void incrementSample(Object2IntMap<String> samples, String key) {
        samples.put(key, samples.getInt(key) + 1);
    }

    private enum FallbackReason {
        DISABLED,
        RECORDING,
        UNSTABLE_MODEL,
        NON_ITEM_FORMAT,
        TINTED_QUAD,
        COMPILE_FAILED,
        DYNAMIC_VERTICES
    }

    static final class CacheKey {
        private IBakedModel model;
        private int[] colors;
        private int hash;

        CacheKey(IBakedModel model, int[] colors) {
            set(model, colors);
        }

        private CacheKey set(IBakedModel model, int[] colors) {
            this.model = model;
            this.colors = colors;
            this.hash = System.identityHashCode(model) * 31 + Arrays.hashCode(colors);
            return this;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof CacheKey)) {
                return false;
            }

            CacheKey other = (CacheKey) obj;
            return this.model == other.model && Arrays.equals(this.colors, other.colors);
        }
    }

    public static final class CachedDisplayList {
        private final int list;
        private final TextureAtlasSprite[] sprites;

        CachedDisplayList(int list, ObjectArrayList<TextureAtlasSprite> sprites) {
            this(list, sprites.toArray(TextureAtlasSprite[]::new));
        }

        CachedDisplayList(int list, TextureAtlasSprite[] sprites) {
            this.list = list;
            this.sprites = sprites;
        }

        public void render() {
            for (TextureAtlasSprite sprite : sprites) SpriteUtil.markSpriteActive(sprite);
            GLSMDraws.glCallList(this.list);
        }

        private void delete() {
            GLSMDraws.glDeleteLists(this.list, 1);
        }
    }
}

