package com.dhj.actinium.resourcepack.ctm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.api.client.CachingPredicates;
import com.dhj.actinium.resourcepack.ctm.api.client.QuadProcessor;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmQuadProcessor;
import com.dhj.actinium.resourcepack.ctm.client.ctm.QuadClipper;
import com.dhj.actinium.resourcepack.ctm.client.model.OverlayBakedQuad;
import com.dhj.actinium.resourcepack.ctm.client.util.RenderUtil;
import com.dhj.actinium.resourcepack.ctm.impl.client.ProcessingContextImpl;
import com.google.common.collect.MapMaker;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

/** Applies a single resource generation to the baked quads of a terrain build. */
public final class TerrainPackRules {
    private static final int MAX_PASSES = 4;
    private static final ThreadLocal<FaceOutput> FACE = ThreadLocal.withInitial(FaceOutput::new);
    private static volatile ResourcePackReload.Handle<Snapshot> handle;

    private TerrainPackRules() {
    }

    public static synchronized void register() {
        if (handle == null) {
            CtmRuleTypes.registerLoaders();
            handle = ResourcePackReload.register(new TerrainCtmModule());
        }
    }

    @Nullable
    public static Snapshot snapshot() {
        var registered = handle;
        return registered == null ? null : registered.get();
    }

    /** Applies texture metadata to the final item model, including models used for instancing. */
    public static IBakedModel itemModel(IBakedModel model) {
        Snapshot snapshot = snapshot();
        return snapshot == null ? model : snapshot.itemModel(model);
    }

    @Nullable
    public static TextureAtlasSprite particleSprite(@Nullable TextureAtlasSprite source) {
        Snapshot snapshot = snapshot();
        return snapshot == null ? source : snapshot.particleSprite(source);
    }

    public static BlockRenderLayer targetLayer(@Nullable Snapshot snapshot, IBlockState state, BlockRenderLayer fallback) {
        if (snapshot != null) {
            for (int i = 0, count = snapshot.layers.size(); i < count; i++) {
                var entry = snapshot.layers.get(i);
                if (entry.matches().test(state)) {
                    return entry.layer();
                }
            }
        }
        return fallback;
    }

    /** Returns null when the caller can submit the input list directly to targetLayer. */
    @Nullable
    public static List<OutputQuad> transform(@Nullable Snapshot snapshot, IBlockState state, IBlockAccess world,
            BlockPos pos, BlockRenderLayer sourceLayer, BlockRenderLayer targetLayer, @Nullable EnumFacing side,
            long seed, List<BakedQuad> quads) {
        return transform(snapshot, state, world, pos, sourceLayer, targetLayer, side, seed, quads, null);
    }

    /** Applies the same prepared pane replacement to each face group of this block. */
    @Nullable
    public static List<OutputQuad> transform(@Nullable Snapshot snapshot, IBlockState state, IBlockAccess world,
            BlockPos pos, BlockRenderLayer sourceLayer, BlockRenderLayer targetLayer, @Nullable EnumFacing side,
            long seed, List<BakedQuad> quads, @Nullable PaneReplacement pane) {
        if (snapshot == null || snapshot.rules.isEmpty() && snapshot.grass == null && snapshot.natural == null
                && !snapshot.modelOverrides || quads.isEmpty()) {
            return null;
        }
        if (pane != null && side != null) return List.of();
        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        if (previous != sourceLayer) ForgeHooksClient.setRenderLayer(sourceLayer);
        try {
            return transformQuads(snapshot, state, world, pos, sourceLayer, targetLayer, side, seed, quads, pane);
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
    }

    /** Verifies all face groups and resolves legacy CTM before the renderer submits any group. */
    @Nullable
    public static PaneReplacement prepareLegacyPane(@Nullable Snapshot snapshot, IBlockState state, IBlockAccess world,
            BlockPos pos, BlockRenderLayer sourceLayer, long seed, Function<EnumFacing, List<BakedQuad>> faces) {
        if (!hasLegacyPaneRules(snapshot, state)) return null;
        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        if (previous != sourceLayer) ForgeHooksClient.setRenderLayer(sourceLayer);
        try {
            var model = LegacyGlassPane.identify(state, snapshot.paneModelOverrides, faces.apply(null), faces);
            if (model == null) return null;
            var context = new ProcessingContextImpl();
            boolean legacyTile = false;
            Pass basePass = snapshot.basePass(state);
            for (BakedQuad probe : model.probes()) {
                TextureAtlasSprite sprite = probe.getSprite();
                context.reset();
                for (Rule rule : snapshot.rules) {
                    if (!rule.matchesPass(basePass, sourceLayer) || !rule.matches(state, sprite, 0)) continue;
                    var generated = context.getExtraQuads();
                    generated.clear();
                    var action = rule.processor.processQuad(probe, sprite, world, pos, state, state, seed, 0, context);
                    if (action == QuadProcessor.ProcessingResult.NEXT_PROCESSOR) continue;
                    if (action == QuadProcessor.ProcessingResult.DISCARD) return null;
                    if (!generated.isEmpty()) {
                        if (!rule.legacyPane) return null;
                        legacyTile |= generated.stream().anyMatch(quad -> quad.getSprite() != sprite);
                    }
                    break;
                }
            }
            return legacyTile ? new PaneReplacement(model.mesh(state, world, pos), model.edgeSprite()) : null;
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
    }

    /** Reports whether the caller needs to collect the complete model for a possible pane replacement. */
    public static boolean hasLegacyPaneRules(@Nullable Snapshot snapshot, IBlockState state) {
        return snapshot != null && snapshot.hasLegacyPaneRules && LegacyGlassPane.isVanillaPane(state);
    }

    /** Keeps the culled cap groups visible across a vertical join between different dyes. */
    public static boolean renderStainedPaneSeam(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
        return side.getAxis() == EnumFacing.Axis.Y && state.getBlock() == Blocks.STAINED_GLASS_PANE
                && LegacyGlassPane.separatesDyes(state, world.getBlockState(pos.offset(side)));
    }

    /** Preserves the neighboring block face visible through a Better Glass overlay. */
    public static boolean renderOverlaySeam(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
        Snapshot snapshot = snapshot();
        return snapshot != null && !snapshot.overlays.isEmpty()
                && renderOverlaySeam(snapshot, state, world.getBlockState(pos.offset(side)));
    }

    static boolean renderOverlaySeam(Snapshot snapshot, IBlockState state, IBlockState neighbor) {
        return !snapshot.hasOverlay(state) && snapshot.hasOverlay(neighbor);
    }

    /** Block-local mesh shared by the general list and the culled face lists. */
    public static final class PaneReplacement {
        private final List<BakedQuad> quads;
        private final TextureAtlasSprite edgeSprite;

        private PaneReplacement(List<BakedQuad> quads, TextureAtlasSprite edgeSprite) {
            this.quads = quads;
            this.edgeSprite = edgeSprite;
        }
    }

    @Nullable
    static List<OutputQuad> transformQuads(Snapshot snapshot, IBlockState state, IBlockAccess world,
            BlockPos pos, BlockRenderLayer target, long seed, List<BakedQuad> quads) {
        return transformQuads(snapshot, state, world, pos, null, target, null, seed, quads, null);
    }

    @Nullable
    private static List<OutputQuad> transformQuads(Snapshot snapshot, IBlockState state, IBlockAccess world,
            BlockPos pos, @Nullable BlockRenderLayer source, BlockRenderLayer target, @Nullable EnumFacing side, long seed, List<BakedQuad> quads,
            @Nullable PaneReplacement pane) {
        List<BakedQuad> prepared = pane != null ? pane.quads
                : snapshot.grass == null ? quads : snapshot.grass.transform(state, world, pos, side, quads);
        int count = prepared.size();
        int inputCount = prepared == quads ? count : quads.size();
        boolean subdivide = world != null && snapshot.subdivideCtmFace(prepared);
        int[] blockRules = snapshot.index.blocks(state);
        var output = FACE.get();
        // A processor may recursively render another face before the outer prefix is complete.
        if (output.input != null) output = new FaceOutput();
        output.begin(quads, inputCount, target, subdivide);
        try {
            for (int i = 0; i < count; i++) {
                BakedQuad quad = prepared.get(i);
                if (prepared == quads) {
                    output.inputIndex = i;
                    output.inputQuad = quad;
                }
                apply(snapshot, quad, state, world, pos, source, target, seed, output, blockRules,
                        pane != null && quad.getSprite() == pane.edgeSprite);
            }
            return output.finish();
        } finally {
            output.release();
        }
    }

    private static final class FaceOutput {
        private List<BakedQuad> input;
        private int inputCount;
        private int inputIndex = -1;
        private BakedQuad inputQuad;
        private BlockRenderLayer target;
        private boolean subdivide;
        private int unchanged;
        private @Nullable ObjectArrayList<OutputQuad> quads;
        private @Nullable ProcessingContextImpl context;

        void begin(List<BakedQuad> input, int inputCount, BlockRenderLayer target, boolean subdivide) {
            this.input = input;
            this.inputCount = inputCount;
            this.target = target;
            this.subdivide = subdivide;
        }

        void release() {
            input = null;
            inputIndex = -1;
            inputQuad = null;
            unchanged = 0;
            quads = null;
            context = null;
        }

        void resetPass() {
            if (context != null) context.reset();
        }

        ProcessingContextImpl context() {
            if (context == null) context = new ProcessingContextImpl(subdivide);
            return context;
        }

        int size() {
            return quads == null ? unchanged : quads.size();
        }

        void addBase(BakedQuad quad, BlockRenderLayer layer, @Nullable Light light) {
            if (quads == null && layer == target && light == null && !(quad instanceof OverlayBakedQuad)
                    && unchanged < inputCount && quad == (unchanged == inputIndex ? inputQuad : input.get(unchanged))) {
                unchanged++;
            } else {
                materialize().add(result(quad, layer, false, light));
            }
        }

        // Until the first difference the original list already contains the whole output prefix.
        ObjectArrayList<OutputQuad> materialize() {
            if (quads == null) {
                quads = new ObjectArrayList<>(inputCount);
                for (int i = 0; i < unchanged; i++) {
                    quads.add(result(input.get(i), target, false, null));
                }
            }
            return quads;
        }

        @Nullable
        List<OutputQuad> finish() {
            return quads == null && unchanged == inputCount ? null : materialize();
        }
    }

    private static void apply(Snapshot snapshot, BakedQuad input, IBlockState state, IBlockAccess world, BlockPos pos,
            @Nullable BlockRenderLayer source, BlockRenderLayer target, long seed, FaceOutput output, int[] blockRules, boolean paneRim) {
        Pass basePass = snapshot.basePass(state);
        int start = output.size();
        applyBase(snapshot, input, state, world, pos, source, target, seed, output, blockRules, paneRim, basePass, 0, null);
        if (basePass != null && start < output.size()) {
            var base = output.materialize();
            final int size = base.size();
            final Object[] entries = base.elements();
            for (int i = start; i < size; i++) {
                OutputQuad quad = (OutputQuad) entries[i];
                if (!quad.appended) {
                    base.set(i, new OutputQuad(quad.quad, basePass.layer(), false, quad.tintState, quad.tintIndex,
                            quad.light, basePass, quad.tinted));
                }
            }
        }
        for (int i = 0, count = snapshot.overlays.size(); i < count; i++) {
            Rule rule = snapshot.overlays.get(i);
            if (input.getSprite() == null || !rule.matches(state, input.getSprite(), 0) || paneRim && rule.legacyPane) continue;
            output.resetPass();
            var context = output.context();
            var generated = context.getExtraQuads();
            generated.clear();
            var action = rule.processor.processQuad(input, input.getSprite(), world, pos, state, state, seed, 0, context);
            if (action == QuadProcessor.ProcessingResult.DISCARD) break;
            for (int q = 0, size = generated.size(); q < size; q++) {
                BakedQuad quad = generated.get(q);
                IBlockState tintState = quad instanceof OverlayBakedQuad overlay ? overlay.tintState() : null;
                output.materialize().add(new OutputQuad(quad, Pass.OVERLAY.layer(), true, tintState, quad.getTintIndex(),
                        snapshot.glass.lightmap() ? rule.light : new Light(15, 15), Pass.OVERLAY, snapshot.glass.colormap()));
            }
            if (action != QuadProcessor.ProcessingResult.NEXT_PROCESSOR) break;
        }
    }

    private static void applyBase(Snapshot snapshot, BakedQuad input, IBlockState state, IBlockAccess world, BlockPos pos,
            @Nullable BlockRenderLayer source, BlockRenderLayer target, long seed, FaceOutput output, int[] blockRules, boolean paneRim,
            @Nullable Pass basePass, int firstPass, @Nullable Set<Rule> inheritedOverlays) {
        BakedQuad current = input;
        ObjectArrayList<OutputQuad> overlays = null;
        Set<Rule> used = null;
        BlockRenderLayer sourceLayer = source;
        // Only a named Better Glass base pass compares the Forge layer. On that path a processor
        // in an earlier quad can have changed the ambient layer, so keep the original lookup.
        if (sourceLayer == null || basePass != null && basePass != Pass.BACKFACE) {
            sourceLayer = MinecraftForgeClient.getRenderLayer();
            if (sourceLayer == null) sourceLayer = state.getBlock().getRenderLayer();
        }
        var index = snapshot.index;
        for (int pass = firstPass; pass < MAX_PASSES; pass++) {
            TextureAtlasSprite sprite = current.getSprite();
            Rule modelRule = current instanceof CtmModelQuad modelQuad ? modelQuad.rule : null;
            BakedQuad next = null;
            output.resetPass();
            // Model overrides bypass the predicates of their own rule, even if it also occurs in the list.
            int[] general = modelRule == null ? index.general : index.model;
            int[] blocks = modelRule == null && sprite != null ? blockRules : RuleIndex.EMPTY;
            int[] tiles = modelRule == null && sprite != null ? index.tiles(sprite) : RuleIndex.EMPTY;
            for (int g = 0, b = 0, t = 0; ; ) {
                int i = Math.min(general[g], Math.min(blocks[b], tiles[t]));
                if (i == Integer.MAX_VALUE) break;
                if (i == general[g]) g++;
                else if (i == blocks[b]) b++;
                else t++;
                Rule rule = i == index.rules.length ? modelRule : index.rules[i];
                if (!rule.matchesPass(basePass, sourceLayer)) continue;
                if (modelRule != null && rule != modelRule && rule.processor instanceof CtmQuadProcessor) {
                    continue;
                }
                if (sprite == null || paneRim && rule.legacyPane || used != null && used.contains(rule)
                        || inheritedOverlays != null && inheritedOverlays.contains(rule)) {
                    continue;
                }
                if (rule != modelRule && !rule.matches(state, sprite, pass)) {
                    continue;
                }
                var context = output.context();
                List<BakedQuad> generated = context.getExtraQuads();
                generated.clear();
                var action = rule.processor.processQuad(current, sprite, world, pos, state, state, seed, pass, context);
                if (action == QuadProcessor.ProcessingResult.NEXT_PROCESSOR) {
                    if (!generated.isEmpty()) {
                        if (overlays == null) {
                            overlays = new ObjectArrayList<>();
                            used = new ReferenceOpenHashSet<>();
                        }
                        used.add(rule);
                        for (int q = 0, size = generated.size(); q < size; q++) {
                            BakedQuad quad = generated.get(q);
                            overlays.add(result(quad, target, true, null));
                        }
                    }
                    continue;
                }
                if (action == QuadProcessor.ProcessingResult.DISCARD) {
                    return;
                }
                if (action == QuadProcessor.ProcessingResult.NEXT_PASS_PER_QUAD && pass + 1 < MAX_PASSES) {
                    // Each pass reuses the context's output list, so retain the pieces before processing the first one.
                    for (BakedQuad piece : List.copyOf(generated)) {
                        applyBase(snapshot, piece, state, world, pos, source, target, seed, output, blockRules,
                                paneRim, basePass, pass + 1, used);
                    }
                    if (overlays != null) output.materialize().addAll(overlays);
                    return;
                }
                if (action == QuadProcessor.ProcessingResult.NEXT_PASS && pass + 1 < MAX_PASSES
                        && generated.size() == 1 && generated.getFirst().getSprite() != sprite) {
                    next = generated.getFirst();
                    break;
                }
                BlockRenderLayer layer = rule.layer != null ? rule.layer : target;
                for (int q = 0, size = generated.size(); q < Math.max(1, size); q++) {
                    BakedQuad quad = size == 0 ? current : generated.get(q);
                    if (firstPass == 0 && quad == input && snapshot.natural != null) {
                        quad = snapshot.natural.transform(quad, pos);
                    }
                    output.addBase(quad, layer, rule.light);
                    if (rule.emissiveFallback && layer != target) {
                        output.materialize().add(result(quad, target, true, new Light(15, 15)));
                    }
                }
                if (overlays != null) {
                    output.materialize().addAll(overlays);
                }
                return;
            }
            if (next == null) {
                if (firstPass == 0 && current == input && snapshot.natural != null) {
                    current = snapshot.natural.transform(current, pos);
                }
                if (pass == 0 && output.subdivide && sprite != null && modelRule == null
                        && !snapshot.itemRules.containsKey(sprite.getIconName())) {
                    var pieces = output.context().getExtraQuads();
                    pieces.clear();
                    QuadClipper.subdivideMappedFace(current, pieces);
                    for (int q = 0, size = pieces.size(); q < size; q++) {
                        output.addBase(pieces.get(q), target, null);
                    }
                } else {
                    output.addBase(current, target, null);
                }
                if (overlays != null) {
                    output.materialize().addAll(overlays);
                }
                return;
            }
            current = next;
        }
    }

    private static OutputQuad result(BakedQuad quad, BlockRenderLayer layer, boolean appended, @Nullable Light light) {
        if (quad instanceof OverlayBakedQuad overlay) {
            return new OutputQuad(quad, overlay.getRenderLayer(), true, overlay.tintState(), quad.getTintIndex(), light);
        }
        return new OutputQuad(quad, layer, appended, null, quad.getTintIndex(), light);
    }

    /** A generated quad and its submission parameters. A null tintState uses the source state. */
    public record OutputQuad(BakedQuad quad, BlockRenderLayer layer, boolean appended,
            @Nullable IBlockState tintState, int tintIndex, @Nullable Light light,
            @Nullable Pass renderPass, boolean tinted) {
        public OutputQuad(BakedQuad quad, BlockRenderLayer layer, boolean appended,
                @Nullable IBlockState tintState, int tintIndex, @Nullable Light light) {
            this(quad, layer, appended, tintState, tintIndex, light, null, true);
        }
    }

    /** Minimum block and sky light in vanilla's 0-15 range. */
    public record Light(int block, int sky) {
    }

    /**
     * Merge disjoint lists of original ordinals. Only necessary conditions from the baked pack are indexed.
     * Unknown predicates retain their order, including relative to overlays and repeated rules.
     */
    private static final class RuleIndex {
        private static final int[] EMPTY = {Integer.MAX_VALUE};
        private final Rule[] rules;
        private final int[] model;
        private final int[] general;
        private final Reference2ObjectOpenHashMap<Block, IntArrayList> blocks = new Reference2ObjectOpenHashMap<>();
        private final Object2ObjectOpenHashMap<ResourceLocation, IntArrayList> tiles = new Object2ObjectOpenHashMap<>();

        RuleIndex(List<Rule> source) {
            rules = source.toArray(new Rule[source.size()]);
            model = new int[rules.length + 2];
            var all = new IntArrayList();
            for (int i = 0; i < rules.length; i++) {
                model[i] = i;
                if (rules[i].predicates instanceof CachingPredicates.Indexed indexed) {
                    var block = indexed.requiredBlock();
                    if (block != null) {
                        blocks.computeIfAbsent(block, ignored -> new IntArrayList()).add(i);
                        continue;
                    }
                    var sprites = indexed.requiredSprites();
                    if (sprites != null) {
                        for (var id : sprites) tiles.computeIfAbsent(id, ignored -> new IntArrayList()).add(i);
                        continue;
                    }
                }
                all.add(i);
            }
            model[rules.length] = rules.length;
            model[rules.length + 1] = Integer.MAX_VALUE;
            all.add(Integer.MAX_VALUE);
            general = all.toIntArray();
            for (var list : blocks.values()) list.add(Integer.MAX_VALUE);
            for (var list : tiles.values()) list.add(Integer.MAX_VALUE);
        }

        private int[] blocks(IBlockState state) {
            if (blocks.isEmpty()) return EMPTY;
            var list = blocks.get(state.getBlock());
            return list == null ? EMPTY : list.elements();
        }

        private int[] tiles(TextureAtlasSprite sprite) {
            if (tiles.isEmpty()) return EMPTY;
            var list = tiles.get(RenderUtil.spriteId(sprite));
            return list == null ? EMPTY : list.elements();
        }
    }

    public static final class Snapshot {
        private final RuleIndex index;
        private final List<Rule> rules;
        private final List<TerrainCtmModule.LayerRule> layers;
        private final BetterGrass grass;
        private final NaturalTextures natural;
        private final Set<String> paneModelOverrides;
        private final boolean hasLegacyPaneRules;
        private final boolean linkedColumns;
        private final boolean modelOverrides;
        private final List<Rule> overlays;
        private final List<Rule> basePassRules;
        private final BetterGlass.Settings glass;
        final Map<String, CtmBakedModel.FaceOverride> itemRules;
        private final Map<String, TextureAtlasSprite> particleSprites;
        private final Map<IBakedModel, IBakedModel> itemModels = new MapMaker().weakKeys().weakValues().makeMap();

        Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers) {
            this(rules, layers, null);
        }

        Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass) {
            this(rules, layers, grass, null);
        }

        Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass,
                @Nullable NaturalTextures natural) {
            this(rules, layers, grass, natural, false);
        }

        Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass,
                @Nullable NaturalTextures natural, boolean modelOverrides) {
            this(rules, layers, grass, natural, modelOverrides, Map.of());
        }

        Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass,
                @Nullable NaturalTextures natural, boolean modelOverrides, Map<String, CtmBakedModel.FaceOverride> itemRules) {
            this(rules, layers, grass, natural, Set.of(), modelOverrides, itemRules);
        }

        private Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass,
                @Nullable NaturalTextures natural, Set<String> paneModelOverrides, boolean modelOverrides,
                Map<String, CtmBakedModel.FaceOverride> itemRules) {
            this(rules, layers, grass, natural, paneModelOverrides, modelOverrides, itemRules, BetterGlass.Settings.DEFAULT);
        }

        private Snapshot(List<Rule> rules, List<TerrainCtmModule.LayerRule> layers, @Nullable BetterGrass grass,
                @Nullable NaturalTextures natural, Set<String> paneModelOverrides, boolean modelOverrides,
                Map<String, CtmBakedModel.FaceOverride> itemRules, BetterGlass.Settings glass) {
            this.rules = List.copyOf(rules);
            this.index = new RuleIndex(this.rules);
            this.layers = List.copyOf(layers);
            this.grass = grass;
            this.natural = natural;
            this.paneModelOverrides = paneModelOverrides;
            this.hasLegacyPaneRules = rules.stream().anyMatch(rule -> rule.legacyPane && rule.renderPass != Pass.OVERLAY);
            this.linkedColumns = rules.stream().anyMatch(Rule::linkedColumn);
            this.overlays = rules.stream().filter(rule -> rule.renderPass == Pass.OVERLAY).toList();
            this.basePassRules = rules.stream().filter(rule -> rule.renderPass != null && rule.renderPass != Pass.OVERLAY).toList();
            this.glass = glass;
            this.modelOverrides = modelOverrides;
            this.itemRules = Map.copyOf(itemRules);
            var particles = new HashMap<String, TextureAtlasSprite>();
            itemRules.forEach((name, override) -> particles.put(name,
                    ((CtmQuadProcessor) override.rule().processor()).particleSprite()));
            this.particleSprites = Map.copyOf(particles);
        }

        @Nullable
        TextureAtlasSprite particleSprite(@Nullable TextureAtlasSprite source) {
            // Built-in models may have no particle sprite. ParticleDigging handles that case with its own UVs.
            if (source == null) return null;
            return particleSprites.getOrDefault(source.getIconName(), source);
        }

        private boolean subdivideCtmFace(List<BakedQuad> quads) {
            if (!modelOverrides && itemRules.isEmpty()) return false;
            int goal = 1;
            for (int i = 0, count = quads.size(); i < count; i++) {
                BakedQuad quad = quads.get(i);
                Rule rule;
                if (quad instanceof CtmModelQuad modelQuad) rule = modelQuad.rule;
                else {
                    if (quad.getSprite() == null) continue;
                    var texture = itemRules.get(quad.getSprite().getIconName());
                    if (texture == null) continue;
                    rule = texture.rule();
                }
                goal = Math.max(goal, ((CtmQuadProcessor) rule.processor()).quadsPerSide());
            }
            return goal == 4;
        }

        Snapshot withLegacyPaneModelOverrides(ResourcePackIndex index) {
            return hasLegacyPaneRules ? new Snapshot(rules, layers, grass, natural,
                    LegacyGlassPane.overriddenModels(index), modelOverrides, itemRules, glass) : this;
        }

        IBakedModel itemModel(IBakedModel model) {
            if (itemRules.isEmpty() || model.isBuiltInRenderer()) return model;
            return itemModels.computeIfAbsent(model, original -> CtmBakedModel.forItems(original, this));
        }

        Snapshot withBetterGlass(BetterGlass.Settings settings) {
            return new Snapshot(rules, layers, grass, natural, paneModelOverrides, modelOverrides, itemRules, settings);
        }

        public BetterGlass.Settings glass() {
            return glass;
        }

        public boolean usesLinkedColumns() {
            return linkedColumns;
        }

        public boolean usesPass(Pass pass) {
            return rules.stream().anyMatch(rule -> rule.renderPass == pass);
        }

        @Nullable
        private Pass basePass(IBlockState state) {
            for (int i = 0, count = basePassRules.size(); i < count; i++) {
                Rule rule = basePassRules.get(i);
                if (rule.predicates.affectsBlockStates() && rule.predicates.affectsBlockState(state)) {
                    return rule.renderPass;
                }
            }
            return null;
        }

        private boolean hasOverlay(IBlockState state) {
            for (int i = 0, count = overlays.size(); i < count; i++) {
                if (overlays.get(i).predicates.affectsBlockState(state)) return true;
            }
            return false;
        }
    }

    record Rule(QuadProcessor processor, CachingPredicates predicates, @Nullable BlockRenderLayer layer,
            @Nullable Light light, boolean emissiveFallback, boolean legacyPane, @Nullable Pass renderPass, boolean linkedColumn) {
        Rule(QuadProcessor processor, CachingPredicates predicates, @Nullable BlockRenderLayer layer,
                @Nullable Light light, boolean emissiveFallback, boolean legacyPane, @Nullable Pass renderPass) {
            this(processor, predicates, layer, light, emissiveFallback, legacyPane, renderPass, false);
        }
        Rule(QuadProcessor processor, CachingPredicates predicates, @Nullable BlockRenderLayer layer,
                @Nullable Light light, boolean emissiveFallback, boolean legacyPane) {
            this(processor, predicates, layer, light, emissiveFallback, legacyPane, null);
        }
        Rule(QuadProcessor processor, CachingPredicates predicates, @Nullable BlockRenderLayer layer,
                @Nullable Light light, boolean emissiveFallback) {
            this(processor, predicates, layer, light, emissiveFallback, false);
        }
        boolean matches(IBlockState state, TextureAtlasSprite sprite, int pass) {
            return (pass == 0 || predicates.isValidForMultipass() && predicates.affectsSprites())
                    && (!predicates.affectsBlockStates() || predicates.affectsBlockState(state))
                    && (!predicates.affectsSprites() || predicates.affectsSprite(sprite));
        }

        boolean matchesPass(@Nullable Pass basePass, BlockRenderLayer sourceLayer) {
            return renderPass == null ? basePass == null || basePass != Pass.BACKFACE && basePass.layer() == sourceLayer
                    : renderPass == basePass;
        }
    }
}
