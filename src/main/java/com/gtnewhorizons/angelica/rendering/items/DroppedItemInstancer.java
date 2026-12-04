package com.gtnewhorizons.angelica.rendering.items;

import com.dhj.actinium.compat.batch.celeritasextra.CeleritasExtraBatchCompatibility;
import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.mixinterface.features.tesr.ItemRenderCalls;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.ItemVertexAlphaOverrides;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.rendering.SkippedGlintBlock;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.EntityMaterials;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.FlattenedItemLighting;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateCapture;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.ForgeModContainer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Shares baked item capture between dropped items and items held by world entities. */
public final class DroppedItemInstancer {

    private static final Logger LOGGER = LogManager.getLogger("DroppedItemInstancer");
    private static final Set<String> loggedDiagnosticKeys = new ObjectOpenHashSet<>();
    private static final Set<String> loggedHeldItemSites = new ObjectOpenHashSet<>();

    /** The item was queued; the caller must not run the vanilla draw. */
    public static final long SKIP = -2L;
    /** The item was left to the vanilla draw, which has not run yet. */
    public static final long RUN = -1L;

    /**
     * The colour {@code RenderItem.renderEffect} multiplies into the glint geometry, packed the way
     * the instance layout stores colours. The method passes {@code -8372020}, which
     * {@code ForgeHooksClient.putQuadColor} reads as {@code 0xAARRGGBB}, so the same channels packed
     * as {@code 0xAABBGGRR} are {@code 0xFFCC4080}: red 0x80, green 0x40, blue 0xCC.
     */
    private static final int ITEM_GLINT_COLOR = 0xFFCC4080;
    private static final int CAPTURE_BYTES = 16 * 1024;
    private static final EnumFacing[] FACINGS = EnumFacing.VALUES;
    private static final int[] MODEL_SOURCE = new int[0];

    private static final ItemPropCache<ItemMesh> MESHES = new ItemPropCache<>(
        AngelicaConfig::itemRendererCacheSize, ItemMesh::new, ItemMesh::retire);
    private static final BufferBuilder CAPTURE = new BufferBuilder(CAPTURE_BYTES);

    private static int scopeDepth;
    private static final List<EntityItem> scopeEntities = new ObjectArrayList<>();
    private static long part = RUN;
    private static final ObjectArrayList<DiagnosticFrame> diagnosticFrames = new ObjectArrayList<>();
    private static int diagnosticDepth;

    private static long instanced;
    private static long glintInstanced;
    private static long cached;
    private static long captured;

    private static BailReason checkModelEligibility(ItemStack stack, IBakedModel model) {
        if (stack == null || stack.isEmpty() || stack.getItem() == null || model == null) {
            return BailReason.STACK;
        }
        if (model.isBuiltInRenderer()) {
            return BailReason.MODEL;
        }
        if (ForgeModContainer.allowEmissiveItems) {
            return BailReason.EMISSIVE;
        }
        if (ItemVertexAlphaOverrides.isActive()) {
            return BailReason.ALPHA_OVERRIDE;
        }
        if (!FastLitItemDisplayListCache.isStableModel(model)) {
            return BailReason.STABLE;
        }
        if (PulsarBatchCompatibility.requiresVertexTint() || CeleritasExtraBatchCompatibility.active()) {
            return BailReason.DYNAMIC_VERTICES;
        }
        return null;
    }

    private static BailReason checkModel(ItemStack stack, IBakedModel model) {
        final BailReason reason = checkModelEligibility(stack, model);
        if (reason != null) {
            return reason;
        }
        return hasItemQuads(model) ? null : BailReason.FORMAT;
    }

    private static final class DiagnosticFrame {
        private EntityItem entity;
        private ItemStack stack;
        private IBakedModel model;
        private BailReason bailReason;
        private long drawsAtStart;
    }

    private static final long[] bails = new long[BailReason.VALUES.length];

    private DroppedItemInstancer() {
    }

    public static long statInstanced() {
        return instanced;
    }

    public static long statGlintInstanced() {
        return glintInstanced;
    }

    public static long statCached() {
        return cached;
    }

    public static long statCaptured() {
        return captured;
    }

    public static long statBail(BailReason reason) {
        return bails[reason.ordinal()];
    }

    /** The instance colour of the glint layers, in the byte order the instance layout stores. */
    public static int glintColor() {
        return ITEM_GLINT_COLOR;
    }

    /** Whether the vanilla glint pass may run for the current render scope. */
    public static boolean shouldRenderEffect() {
        return scopeDepth == 0 || AngelicaConfig.glintWorld();
    }

    /** Starts the Iris glint scope when the current render effect is enabled. */
    public static void beginGlintScope() {
        if (shouldRenderEffect()) {
            GbufferPrograms.setupSpecialRenderCondition(SpecialCondition.GLINT);
        }
    }

    /** Ends the Iris glint scope when the current render effect is enabled. */
    public static void endGlintScope() {
        if (shouldRenderEffect()) {
            GbufferPrograms.teardownSpecialRenderCondition();
        }
    }

    /**
     * Opens the scope a dropped item render runs in. Only draws inside this scope are instanced,
     * which keeps the GUI, the held item and item frames on the vanilla path.
     */
    public static void enterScope(EntityItem entity) {
        scopeDepth++;
        scopeEntities.add(entity);
    }

    public static void enterScope() {
        enterScope(null);
    }

    /** Closes the scope opened by {@link #enterScope}. */
    public static void exitScope() {
        if (scopeDepth > 0) {
            scopeDepth--;
            scopeEntities.remove(scopeEntities.size() - 1);
        }
        forgetItemDraws();
    }

    /**
     * Reports why this render cannot be instanced.
     *
     * @return the reason, or {@code null} when the model itself is one the instancer accepts
     */
    public static BailReason check(ItemStack stack, IBakedModel model) {
        if (scopeDepth == 0) {
            return BailReason.SCOPE;
        }
        return checkModel(stack, model);
    }

    /** Drops the per-draw state a renderer that threw in the middle of an item left behind. */
    public static void forgetItemDraws() {
        part = RUN;
        diagnosticDepth = 0;
        final var diagnosticFramesSize = diagnosticFrames.size();
        final Object[] diagnosticFramesArray = diagnosticFrames.elements();
        for (int i = 0; i < diagnosticFramesSize; i++) {
            final DiagnosticFrame frame = (DiagnosticFrame) diagnosticFramesArray[i];
            clearDiagnosticFrame(frame);
        }
    }

    /** Returns {@link #SKIP} after queueing a dropped item or the draw count for its vanilla path. */
    public static long renderItemPart(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model) {
        beginDiagnosticFrame(stack, model);
        if (scopeDepth == 0) {
            return part = bail(BailReason.SCOPE, RUN);
        }
        return part = queueItem(writer, colors, stack, model, EntityMaterials.GLINT);
    }

    /** Runs after Forge applies the camera transform, with vanilla still owning the outer render state. */
    public static void renderHeldItem(ItemRenderCalls renderer, ItemStack stack, IBakedModel model,
                                      TransformType transform) {
        final boolean entityBatchActive = ModelPartBatcher.INSTANCE.entitiesActive();
        final String bypassReason = transform != TransformType.THIRD_PERSON_LEFT_HAND
            && transform != TransformType.THIRD_PERSON_RIGHT_HAND ? "transform"
            : scopeDepth != 0 ? "item_scope" : !entityBatchActive ? "batch_inactive" : null;
        if (bypassReason != null) {
            drawHeldItemVanilla(renderer, stack, model, transform, bypassReason, entityBatchActive);
            return;
        }
        final long drawnFrom = queueItem(renderer, renderer.actinium$itemColors(), stack, model, EntityMaterials.ITEM_GLINT);
        if (drawnFrom != SKIP) {
            try {
                drawHeldItemVanilla(renderer, stack, model, transform, "instancing_fallback", entityBatchActive);
            } finally {
                reportFallback(drawnFrom);
            }
        }
    }

    private static void drawHeldItemVanilla(ItemRenderCalls renderer, ItemStack stack, IBakedModel model, TransformType transform,
                                            String route, boolean entityBatchActive) {
        final boolean logDiagnostics = entityBatchActive && ActiniumRuntime.options().debug.enableEntityRenderDiagnostics;
        final long drawsBefore = logDiagnostics ? GLSMDraws.drawCalls : 0L;
        final Throwable trace = logDiagnostics ? new Throwable() : null;
        try {
            renderer.actinium$renderItem(stack, model);
        } finally {
            final long draws = logDiagnostics ? GLSMDraws.drawCalls - drawsBefore : 0L;
            if (logDiagnostics && draws > 0L) {
                final String item = stack == null || stack.isEmpty() ? "empty" : stack.getItem().getClass().getName();
                final String modelName = model == null ? "null" : model.getClass().getName();
                final String key = route + '|' + transform + '|' + item + '|' + modelName
                    + '|' + Arrays.toString(trace.getStackTrace());
                if (loggedHeldItemSites.add(key)) {
                    LOGGER.warn("[ACTINIUM-ENTITY-DIAGNOSTICS] heldItem route={} transform={} item={} model={} immediateDraws={} stack",
                        route, transform, item, modelName, draws, trace);
                }
            }
        }
    }

    private static long queueItem(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model,
                                  TesrMaterial glintMaterial) {
        final long drawsBefore = GLSMDraws.drawCalls;
        final BailReason reason = checkModelEligibility(stack, model);
        if (reason != null) {
            return bail(reason, reason == BailReason.STACK ? RUN : drawsBefore);
        }
        final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
        if (!BatchEligibility.batchingAllowed() || !batcher.isActive()) {
            return bail(BailReason.NOT_ALLOWED, drawsBefore);
        }
        if (FlattenedItemLighting.applies()) {
            return bail(BailReason.FLATTENED_LIGHTING, drawsBefore);
        }
        if (GLStateManager.isRecordingDisplayList()) {
            return bail(BailReason.RECORDING, drawsBefore);
        }
        if (TessellatorManager.shouldInterceptBufferBuilderDraw()
            || TessellatorManager.shouldInterceptDraw(Tessellator.getInstance())) {
            return bail(BailReason.CAPTURE, drawsBefore);
        }
        final TesrMaterial material = EntityMaterials.itemFromCurrentState(true);
        if (material == null || GLSMMatrices.getMatrixMode().getMode() != GL11.GL_MODELVIEW
            || GLSMTextures.getActiveTextureUnit() != 0) {
            return bail(BailReason.MATERIAL, drawsBefore);
        }
        final boolean held = glintMaterial == EntityMaterials.ITEM_GLINT;
        final boolean glint = (held || AngelicaConfig.glintWorld()) && stack.hasEffect();
        if (glint && (!batcher.canQueueSkippedItemGlint(glintMaterial)
            || (batcher.isShadowPass() && GLSMRasterizer.getPolygonState().getOffsetClamp() != 0)
            || (held && (!ItemGlint.canResetStencil() || !ItemGlint.layersCoverSamePixels())))) {
            return bail(BailReason.GLINT, drawsBefore);
        }

        final ItemMesh owner = modelEntry(model);
        final ItemModelGeometry geometry = owner.geometry;
        if (!geometry.itemFormat()) {
            return bail(BailReason.FORMAT, drawsBefore);
        }
        final List<BakedQuad>[] faces = geometry.faces();
        final boolean layered = geometry.whiteColors() && whiteCurrentColor();
        final ItemMesh mesh = layered ? owner : mesh(writer, colors, stack, model, faces);
        if (mesh == null || geometry.quads().isEmpty()) {
            return bail(BailReason.GEOMETRY, drawsBefore);
        }
        final TemplateBuffer[] layers = layered ? mesh.layerTemplates(writer) : null;
        final int[] tintColors = layered ? geometry.layerColors(colors, -1, stack) : null;
        final TemplateBuffer glintTemplate = glint ? owner.glintTemplate(writer, faces) : null;
        if (glint && glintTemplate == null) {
            return bail(BailReason.GLINT, drawsBefore);
        }

        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glTranslatef(-0.5F, -0.5F, -0.5F);
            if (layered) {
                for (int i = 0; i < layers.length; i++) {
                    if (!batcher.queueTemplate(layers[i], material, ItemTintColors.toAbgr(tintColors[i]))) {
                        if (i == 0) return bail(BailReason.QUEUE, drawsBefore);
                        throw new IllegalStateException("Item tint layer submission failed after preflight");
                    }
                    BatchEligibility.onPartQueued();
                }
            } else {
                if (!batcher.queueTemplate(mesh.base, material)) return bail(BailReason.QUEUE, drawsBefore);
                BatchEligibility.onPartQueued();
            }
            instanced++;
            geometry.markSpritesActive();
            if (glint) {
                if (batcher.queueSkippedItemGlint(glintTemplate, glintMaterial, ITEM_GLINT_COLOR)) {
                    glintInstanced += 2;
                    BatchEligibility.onPartQueued();
                    BatchEligibility.onPartQueued();
                } else if (batcher.isShadowPass()) {
                    // Replay must redraw the entity in the main pass if it cannot attach the glint to the base.
                    EntityShadowReplay.rejectRenderFailed();
                } else {
                    throw new IllegalStateException("Item glint submission failed after preflight");
                }
                SkippedGlintBlock.applyItemGlintExitState();
            }
        } finally {
            GLSMMatrices.glPopMatrix();
        }
        return SKIP;
    }

    private static boolean whiteCurrentColor() {
        final Color4 color = GLStateManager.ctx().color;
        return color.getRed() == 1 && color.getGreen() == 1 && color.getBlue() == 1 && color.getAlpha() == 1;
    }

    /**
     * Closes one {@code RenderItem.renderItem} call. A draw that stayed vanilla is reported to the
     * batch as an expected draw, so the renderer that produced it is not mistaken for one that
     * mixes its own geometry with batched parts.
     */
    public static void endPart() {
        final long drawnFrom = part;
        part = RUN;
        final DiagnosticFrame diagnostic = endDiagnosticFrame();
        final long draws = diagnostic == null ? 0L : GLSMDraws.drawCalls - diagnostic.drawsAtStart;
        if (ActiniumRuntime.options().debug.enableEntityRenderDiagnostics && diagnostic != null
            && diagnostic.entity != null && diagnostic.stack != null && diagnostic.model != null
            && draws > 0) {
            final EntityItem entity = diagnostic.entity;
            final String item = diagnostic.stack.isEmpty() ? "empty" : diagnostic.stack.getItem().getClass().getName();
            final String key = entity.getClass().getName() + '|' + item + '|' + diagnostic.model.getClass().getName()
                + '|' + diagnostic.bailReason;
            if (loggedDiagnosticKeys.add(key)) {
                LOGGER.info("[ACTINIUM-ENTITY-DIAGNOSTICS] droppedItem entity={}#{}@{},{},{} item={} count={} model={} bail={} immediateDraws={}",
                    entity.getClass().getName(), entity.getEntityId(), entity.posX, entity.posY, entity.posZ,
                    item, diagnostic.stack.getCount(), diagnostic.model.getClass().getName(), diagnostic.bailReason, draws);
            }
        }
        reportFallback(drawnFrom);
        clearDiagnosticFrame(diagnostic);
    }

    private static void beginDiagnosticFrame(ItemStack stack, IBakedModel model) {
        if (diagnosticDepth == diagnosticFrames.size()) {
            diagnosticFrames.add(new DiagnosticFrame());
        }
        final DiagnosticFrame frame = diagnosticFrames.get(diagnosticDepth++);
        frame.entity = scopeEntities.isEmpty() ? null : scopeEntities.get(scopeEntities.size() - 1);
        frame.stack = stack;
        frame.model = model;
        frame.bailReason = null;
        frame.drawsAtStart = GLSMDraws.drawCalls;
    }

    private static DiagnosticFrame endDiagnosticFrame() {
        return diagnosticDepth == 0 ? null : diagnosticFrames.get(--diagnosticDepth);
    }

    private static void clearDiagnosticFrame(DiagnosticFrame frame) {
        if (frame == null) return;
        frame.entity = null;
        frame.stack = null;
        frame.model = null;
        frame.bailReason = null;
        frame.drawsAtStart = 0L;
    }

    private static void reportFallback(long drawnFrom) {
        if (drawnFrom >= 0L) {
            BatchEligibility.onPartFallback(drawnFrom, GLSMDraws.drawCalls);
        }
    }

    /** Drops every cached mesh, on a texture reload or a shader pack change. */
    public static void clear() {
        forgetItemDraws();
        MESHES.clear();
    }

    /**
     * The template this stack and model draw from, captured on first use.
     *
     * @return the template, or {@code null} when the model has no quads in the {@code ITEM} format
     */
    public static TemplateBuffer template(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model) {
        final ItemMesh mesh = mesh(writer, colors, stack, model);
        return mesh == null ? null : mesh.base;
    }

    /** The cache entry of this render, capturing it when the render was not seen before. */
    private static ItemMesh mesh(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model) {
        final ItemModelGeometry geometry = FastLitItemDisplayListCache.isStableModel(model)
            ? modelGeometry(model) : ItemModelGeometry.sample(model);
        return mesh(writer, colors, stack, model, geometry.faces());
    }

    /** Returns the source owned by the existing item cache after the caller has checked model stability. */
    public static ItemModelGeometry modelGeometry(IBakedModel model) {
        return modelEntry(model).geometry;
    }

    private static ItemMesh modelEntry(IBakedModel model) {
        final ItemMesh hit = MESHES.get(model, MODEL_SOURCE);
        if (hit != null) return hit;
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model);
        final ItemMesh owner = MESHES.insert(model, MODEL_SOURCE);
        owner.geometry = geometry;
        return owner;
    }

    private static ItemMesh mesh(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model,
                                 List<BakedQuad>[] faces) {
        final int[] tints = FastLitItemDisplayListCache.getQuadColors(colors, faces, -1, stack);
        final ItemMesh hit = MESHES.get(model, tints);
        if (hit != null) {
            cached++;
            return hit;
        }
        final TemplateBuffer base = emit(writer, faces, -1, stack);
        if (base == null) {
            return null;
        }
        final ItemMesh mesh = MESHES.insert(model, tints);
        mesh.base = base;
        captured++;
        return mesh;
    }

    private static boolean hasItemQuads(IBakedModel model) {
        for (EnumFacing facing : FACINGS) {
            if (!itemFormat(model.getQuads(null, facing, 0L))) {
                return false;
            }
        }
        return itemFormat(model.getQuads(null, null, 0L));
    }

    @SuppressWarnings("unchecked")
    static List<BakedQuad>[] gatherItemQuads(IBakedModel model) {
        final List<BakedQuad>[] faces = new List[FACINGS.length + 1];
        for (int i = 0; i < FACINGS.length; i++) {
            final List<BakedQuad> quads = model.getQuads(null, FACINGS[i], 0L);
            if (!itemFormat(quads)) {
                return null;
            }
            faces[i] = quads;
        }
        final List<BakedQuad> general = model.getQuads(null, null, 0L);
        if (!itemFormat(general)) {
            return null;
        }
        faces[FACINGS.length] = general;
        return faces;
    }

    private static boolean itemFormat(List<BakedQuad> quads) {
        for (BakedQuad quad : quads) {
            if (!FastLitItemDisplayListCache.isItemFormat(quad)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Writes the model's quads through the renderer's own quad writer into the capture buffer and
     * converts the result to a template.
     *
     * @param color colour the writer multiplies into every vertex, or {@code -1} to resolve each
     *              quad's tint index through the stack
     * @param stack stack the tint indices resolve against, or {@code ItemStack.EMPTY} for the
     *              untinted geometry the glint pass needs
     */
    private static TemplateBuffer emit(ItemQuadWriter writer, List<BakedQuad>[] faces, int color, ItemStack stack) {
        final int brightness = GLSMConfig.packedLastBrightness();
        CAPTURE.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        final TemplateBuffer template;
        try {
            for (List<BakedQuad> face : faces) {
                writer.renderQuads(CAPTURE, face, color, stack);
            }
            template = TemplateCapture.fromItemBuffer(CAPTURE, brightness);
        } finally {
            CAPTURE.finishDrawing();
            CAPTURE.reset();
        }
        return template;
    }

    private static TemplateBuffer emit(ItemQuadWriter writer, List<BakedQuad> quads) {
        final int brightness = GLSMConfig.packedLastBrightness();
        CAPTURE.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        try {
            writer.renderQuads(CAPTURE, quads, -1, ItemStack.EMPTY);
            return TemplateCapture.fromItemBuffer(CAPTURE, brightness);
        } finally {
            CAPTURE.finishDrawing();
            CAPTURE.reset();
        }
    }

    /** Why a dropped item was left to the vanilla draw. */
    public enum BailReason {
        /** Drawn outside a {@code RenderEntityItem.doRender} call, such as a GUI or held item. */
        SCOPE,
        /** No item to draw. */
        STACK,
        /** The model renders through its tile entity item stack renderer. */
        MODEL,
        /** Forge's lit item path owns the draw. */
        EMISSIVE,
        /** A mod is scaling item vertex alpha, so the captured colours would be stale. */
        ALPHA_OVERRIDE,
        /** The draw happens inside a display list recording. */
        RECORDING,
        /** The TESR requires view-dependent vertex lighting. */
        FLATTENED_LIGHTING,
        /** The model class carries no guarantee that its quads stay the same between frames. */
        STABLE,
        /**
         * The current draw changes vertex colors or model visibility outside the retained mesh.
         */
        DYNAMIC_VERTICES,
        /** The model has no quads in the {@code ITEM} format. */
        FORMAT,
        /** No entity batch is open. */
        NOT_ALLOWED,
        /** A tessellator capture is open and owns the vertices. */
        CAPTURE,
        /** The blend, depth or alpha state is not one the batch can reproduce. */
        MATERIAL,
        /** The captured template is empty. */
        GEOMETRY,
        /** The batch refused the geometry. */
        QUEUE,
        /** The batch refused the glint layers. */
        GLINT;

        public static final BailReason[] VALUES = values();
    }

    private static long bail(BailReason reason, long drawsFrom) {
        if (diagnosticDepth > 0) {
            diagnosticFrames.get(diagnosticDepth - 1).bailReason = reason;
        }
        bails[reason.ordinal()]++;
        return drawsFrom;
    }

    /** Owns one stable source, its shared tint runs, or an exact source-color variant. */
    private static final class ItemMesh {
        private ItemModelGeometry geometry;
        private TemplateBuffer base;
        private TemplateBuffer[] layers;

        private void retire() {
            if (base != null) ModelPartBatcher.INSTANCE.retireGeometry(base);
            if (layers != null) {
                for (TemplateBuffer layer : layers) {
                    if (layer != base) ModelPartBatcher.INSTANCE.retireGeometry(layer);
                }
            }
        }

        private TemplateBuffer[] layerTemplates(ItemQuadWriter writer) {
            if (layers != null) {
                cached++;
                return layers;
            }
            final ItemModelGeometry.Layer[] source = geometry.layers();
            if (source.length == 1 && base != null) {
                layers = new TemplateBuffer[] {base};
                return layers;
            }
            final TemplateBuffer[] prepared = new TemplateBuffer[source.length];
            for (int i = 0; i < source.length; i++) {
                prepared[i] = emit(writer, source[i].quads());
                captured++;
            }
            layers = prepared;
            if (layers.length == 1) base = layers[0];
            return layers;
        }

        /** Reuses one untinted geometry owner across every color variant and glint draw. */
        private TemplateBuffer glintTemplate(ItemQuadWriter writer, List<BakedQuad>[] faces) {
            if (base == null) base = emit(writer, faces, -1, ItemStack.EMPTY);
            return base;
        }
    }
}
