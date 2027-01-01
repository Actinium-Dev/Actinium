package com.gtnewhorizons.angelica.rendering.items;

import com.dhj.actinium.compat.batch.celeritasextra.CeleritasExtraBatchCompatibility;
import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.mixinterface.features.tesr.CustomHeldItemRenderer;
import com.dhj.actinium.mixinterface.features.tesr.ItemRenderCalls;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.GuiGlStateBoundary;
import com.dhj.actinium.render.ItemVertexAlphaOverrides;
import com.dhj.actinium.render.RenderingState;
import com.dhj.actinium.render.iris.InlineGlintRendering;
import com.dhj.actinium.render.world.DynamicMotion;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.rendering.SkippedGlintBlock;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.EntityMaterials;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.FlattenedItemLighting;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.SharedVertexLayout;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateCapture;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.ForgeModContainer;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Shares baked geometry between dropped items, entity renderers and their layers. */
public final class DroppedItemInstancer {

    /** Queued draws replace vanilla rendering. */
    public static final long SKIP = -2L;
    /** The original draw supplies the item without a batch draw count. */
    public static final long RUN = -1L;

    /** RenderItem.renderEffect supplies ARGB -8372020. Instances store the same channels in ABGR. */
    private static final int ITEM_GLINT_COLOR = 0xFFCC4080;
    private static final int CAPTURE_BYTES = 16 * 1024;
    private static final int[] MODEL_SOURCE = new int[0];

    private static final ItemPropCache<ItemMesh> MESHES = new ItemPropCache<>(
        AngelicaConfig::itemRendererCacheSize, ItemMesh::new, ItemMesh::retire);
    private static final BufferBuilder CAPTURE = new BufferBuilder(CAPTURE_BYTES);

    private static int scopeDepth;
    private static int itemModelDepth;
    private static final List<EntityItem> scopeEntities = new ObjectArrayList<>();
    private static boolean itemMotionCaptured;
    private static final ObjectArrayList<DiagnosticFrame> diagnosticFrames = new ObjectArrayList<>();
    private static int diagnosticDepth;

    private static long packChecks;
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

    private static BailReason checkGeometry(ItemModelGeometry geometry) {
        // Forge can change diffuse lighting or the lightmap between quads of a single model.
        if (ForgeModContainer.allowEmissiveItems && !geometry.simpleLit()) return BailReason.EMISSIVE;
        return geometry.itemFormat() ? null : BailReason.FORMAT;
    }

    private static final class DiagnosticFrame {
        private EntityItem entity;
        private ItemStack stack;
        private IBakedModel model;
        private ITessellatorData emitted;
        private BailReason bailReason;
        private long drawsAtStart;
        private long drawnFrom;
    }

    private static final long[] bails = new long[BailReason.VALUES.length];

    private DroppedItemInstancer() {
    }

    /** Counts resource checks across the held and dropped routes, including rejected pack effects. */
    public static long statPackChecks() {
        return packChecks;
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

    public static void beginGlintScope() {
        if (shouldRenderEffect()) {
            GbufferPrograms.setupSpecialRenderCondition(SpecialCondition.GLINT);
        }
    }

    public static void endGlintScope() {
        if (shouldRenderEffect()) {
            GbufferPrograms.teardownSpecialRenderCondition();
        }
    }

    /** Restricts dropped-item instancing to RenderEntityItem calls. */
    public static void enterScope(EntityItem entity) {
        scopeDepth++;
        scopeEntities.add(entity);
    }

    public static void enterScope() {
        enterScope(null);
    }

    /** Keeps entity tessellation from capturing custom item renderers and Forge lighting segments. */
    public static boolean inItemScope() {
        return scopeDepth != 0 || itemModelDepth != 0;
    }

    public static void exitScope() {
        if (scopeDepth > 0) {
            scopeDepth--;
            scopeEntities.remove(scopeDepth);
        }
    }

    /** Returns the reason for declining a draw, or {@code null} for an eligible model. */
    public static BailReason check(ItemStack stack, IBakedModel model) {
        if (!droppedItemDraw()) {
            return BailReason.SCOPE;
        }
        final BailReason reason = checkModelEligibility(stack, model);
        return reason == null ? checkGeometry(modelGeometry(model)) : reason;
    }

    /** A sampled model must not contribute its immediate vertex stream a second time. */
    public static boolean capturedItemMotion() {
        return itemMotionCaptured;
    }

    private static boolean droppedItemDraw() {
        return scopeDepth != 0 && itemModelDepth == 0;
    }

    private static boolean preserveModelProbe(IBakedModel model) {
        return model != null && ItemPackRendering.probesModel() && !FastLitItemDisplayListCache.isStableModel(model);
    }

    private static boolean requiresImmediate(ItemStack stack, IBakedModel model) {
        if (stack == null || stack.isEmpty() || model == null) return false;
        packChecks++;
        return ItemPackRendering.requiresImmediate(stack, model);
    }

    /** Queues a dropped item or invokes the original renderer once in the appropriate batch scope. */
    public static long renderItemPart(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model,
                                      Runnable original) {
        final boolean previouslyCapturedMotion = itemMotionCaptured;
        final DiagnosticFrame frame = beginDiagnosticFrame(stack, model);
        try {
            itemMotionCaptured = DynamicMotion.item(model);
            if (!droppedItemDraw()) {
                if (preserveModelProbe(model)) requiresImmediate(stack, model);
                original.run();
                return bail(BailReason.SCOPE, RUN);
            }
            final long expectedBefore = BatchEligibility.expectedDraws();
            final long drawsBefore = GLSMDraws.drawCalls;
            frame.drawnFrom = requiresImmediate(stack, model) ? bail(BailReason.RESOURCE_PACK, drawsBefore)
                : queueItem(writer, colors, stack, model, EntityMaterials.GLINT);
            if (frame.drawnFrom == SKIP) return SKIP;
            final long drawnFrom = frame.drawnFrom;
            if (frame.bailReason == BailReason.STABLE && scopeDepth == 1 && diagnosticDepth == 1
                && BatchEligibility.batchingAllowed() && ModelPartBatcher.INSTANCE.entitiesActive()) {
                frame.stack = stack;
                frame.model = model;
                try {
                    original.run();
                } finally {
                    reportFallback(frame.drawnFrom, expectedBefore);
                }
            } else {
                drawItemFallback(original, drawnFrom, expectedBefore, frame);
            }
            return drawnFrom;
        } finally {
            itemMotionCaptured = previouslyCapturedMotion;
            endDiagnosticFrame(frame);
        }
    }

    /** Limits late submission to the original lit item's completed draw, after all quad writers. */
    public static void drawLitItem(Tessellator tessellator, ItemStack stack, IBakedModel model) {
        if (!(tessellator.getBuffer() instanceof ITessellatorData data)
            || TessellatorManager.shouldInterceptDraw(tessellator) || !beginLitDraw(data, stack, model)) {
            tessellator.draw();
            return;
        }
        try {
            tessellator.draw();
        } finally {
            diagnosticFrames.get(0).emitted = null;
        }
    }

    private static boolean beginLitDraw(ITessellatorData data, ItemStack stack, IBakedModel model) {
        if (diagnosticDepth != 1 || scopeDepth != 1 || itemModelDepth != 0) return false;
        final DiagnosticFrame frame = diagnosticFrames.get(0);
        if (frame.bailReason != BailReason.STABLE || frame.stack != stack || frame.model != model
            || frame.emitted != null || ItemPackRendering.nestedPerspective()) return false;
        frame.emitted = data;
        return true;
    }

    /** The caller has already applied the model's centering, transforms and per-quad tints. */
    public static boolean queueLitDraw(ITessellatorData data) {
        if (diagnosticDepth != 1) return false;
        final DiagnosticFrame frame = diagnosticFrames.get(0);
        if (frame.emitted != data) return false;
        frame.emitted = null;
        final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
        if (!BatchEligibility.batchingAllowed() || !whiteCurrentColor() || !batcher.canBatchWorldEntityItem(data)
            || GLStateManager.isRecordingDisplayList() || GLSMMatrices.getMatrixMode().getMode() != GL11.GL_MODELVIEW
            || GLSMTextures.getActiveTextureUnit() != 0 || AngelicaConfig.itemRendererCacheSize() <= 0) return false;
        final TesrMaterial material = EntityMaterials.itemFromCurrentState(true);
        if (material == null || !batcher.matchesEntityPass(material)) return false;
        final int count = data.getVertexCount();
        if (!data.isDrawing() || data.getDrawMode() != GL11.GL_QUADS || count <= 0 || (count & 3) != 0) return false;
        final TemplateBuffer template = emittedTemplate(frame.model, data.getBorrowedRawBuffer(), count);
        if (template == null || !batcher.queueTemplate(template, material)) return false;
        frame.drawnFrom = SKIP;
        frame.bailReason = null;
        instanced++;
        BatchEligibility.onPartQueued();
        return true;
    }

    /** Model identity selects a candidate only. Mutable models must reproduce every submitted vertex. */
    static TemplateBuffer emittedTemplate(IBakedModel model, int[] vertices, int count) {
        final int length = count * SharedVertexLayout.VERTEX_INTS;
        ItemMesh mesh = MESHES.get(model, MODEL_SOURCE);
        if (mesh == null) mesh = MESHES.insert(model, MODEL_SOURCE);
        if (mesh.emitted == null) {
            mesh.emitted = new TemplateBuffer(Arrays.copyOf(vertices, length), count, GL11.GL_QUADS);
            captured++;
        } else {
            if (mesh.emitted.vertexCount != count
                || !Arrays.equals(mesh.emitted.data, 0, length, vertices, 0, length)) return null;
            cached++;
        }
        return mesh.emitted;
    }

    /** Only a queued instance replaces the original, possibly redirected, draw. */
    public static void renderHeldItem(ItemRenderCalls renderer, ItemStack stack, IBakedModel model,
                                      TransformType transform, Runnable original) {
        itemModelDepth++;
        try {
            renderItemModel(renderer, stack, model, transform, original);
        } finally {
            itemModelDepth--;
        }
    }

    private static void renderItemModel(ItemRenderCalls renderer, ItemStack stack, IBakedModel model,
                                        TransformType transform, Runnable original) {
        final boolean entityBatchActive = ModelPartBatcher.INSTANCE.entitiesActive();
        String bypassReason = bypassReason(transform, entityBatchActive);
        final boolean customRenderer = (stack != null && stack.getItem() instanceof CustomHeldItemRenderer)
            || renderer instanceof RenderItem itemRenderer && itemRenderer.getClass() != RenderItem.class;
        final boolean requiresPackDraw = !customRenderer && (bypassReason == null || preserveModelProbe(model))
            && requiresImmediate(stack, model);
        // Pack callbacks can reenter rendering and change the current material.
        if (bypassReason == null && transform != TransformType.THIRD_PERSON_LEFT_HAND
            && transform != TransformType.THIRD_PERSON_RIGHT_HAND
            && (!whiteCurrentColor() || !ModelPartBatcher.INSTANCE.canBatchWorldEntityItem())) {
            bypassReason = "world_entity_item";
        }
        if (bypassReason != null) {
            EntityShadowReplay.rejectForeignDraw();
            drawHeldItemImmediate(original, stack, model, transform, bypassReason, entityBatchActive);
            return;
        }
        final long expectedBefore = BatchEligibility.expectedDraws();
        final long drawnFrom = customRenderer || requiresPackDraw ? GLSMDraws.drawCalls
            : queueItem(renderer, renderer.actinium$itemColors(), stack, model, EntityMaterials.ITEM_GLINT);
        if (drawnFrom == SKIP) {
            DynamicMotion.item(model);
        } else {
            final String route = customRenderer || requiresPackDraw ? "requires_immediate" : "instancing_fallback";
            drawItemFallback(() -> drawHeldItemImmediate(original, stack, model, transform, route, entityBatchActive),
                drawnFrom, expectedBefore, null);
        }
    }

    private static String bypassReason(TransformType transform, boolean entityBatchActive) {
        if (!entityBatchActive) return "batch_inactive";
        if (scopeDepth != 0 || itemModelDepth != 1 || ItemPackRendering.nestedPerspective()) return "item_scope";
        if (RenderingState.isRenderingGuiItem() || GuiGlStateBoundary.isEntityGuiSurface()
            || HandRenderer.INSTANCE.isActive()) return "view";
        return switch (transform == null ? TransformType.NONE : transform) {
            case THIRD_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND, GROUND, NONE, FIXED, HEAD -> null;
            default -> "transform";
        };
    }

    private static void drawHeldItemImmediate(Runnable original, ItemStack stack, IBakedModel model,
                                              TransformType transform, String route, boolean entityBatchActive) {
        final boolean logDiagnostics = entityBatchActive && RenderCaptures.wants(CaptureEvidence.STATE);
        final long drawsBefore = logDiagnostics ? GLSMDraws.drawCalls : 0L;
        try {
            original.run();
        } finally {
            final long draws = logDiagnostics ? GLSMDraws.drawCalls - drawsBefore : 0L;
            if (draws > 0L) {
                RenderCaptures.event(CaptureEvidence.STATE, "held_item_fallback", () -> Map.of(
                    "route", route, "transform", String.valueOf(transform),
                    "item", stack == null || stack.isEmpty() ? "empty" : stack.getItem().getClass().getName(),
                    "model", model == null ? "unknown" : model.getClass().getName(),
                    "immediateDraws", draws), CaptureStackSite.DETECTION);
            }
        }
    }

    private static void drawItemFallback(Runnable original, long drawnFrom, long expectedBefore, DiagnosticFrame frame) {
        final boolean isolated = drawnFrom >= 0L && ModelPartBatcher.INSTANCE.entitiesActive();
        if (isolated) {
            final long draws = GLSMDraws.drawCalls;
            BatchEligibility.onPartFallback(draws, draws);
            BatchEligibility.beginIsolated(BatchEligibility.UNKNOWN, draws);
        }
        try {
            if (isolated) BatchStateGuard.beforeChange();
            if (frame != null) frame.drawsAtStart = GLSMDraws.drawCalls;
            original.run();
        } finally {
            if (isolated) {
                BatchEligibility.endIsolated(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
            } else {
                reportFallback(drawnFrom, expectedBefore);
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
        if (material == null || !batcher.matchesEntityPass(material) || GLSMMatrices.getMatrixMode().getMode() != GL11.GL_MODELVIEW
            || GLSMTextures.getActiveTextureUnit() != 0) {
            return bail(BailReason.MATERIAL, drawsBefore);
        }
        final boolean held = glintMaterial == EntityMaterials.ITEM_GLINT;
        final boolean enchanted = (held || AngelicaConfig.glintWorld()) && stack.hasEffect();
        final GlintMode inlineGlint = enchanted ? InlineGlintRendering.queuedItem(stack) : GlintMode.NONE;
        final boolean separateGlint = enchanted && inlineGlint == GlintMode.NONE;
        if (separateGlint && (!batcher.canQueueSkippedItemGlint(glintMaterial)
            || (batcher.isShadowPass() && GLSMRasterizer.getPolygonState().getOffsetClamp() != 0)
            || (held && (!ItemGlint.canResetStencil() || !ItemGlint.layersCoverSamePixels())))) {
            return bail(BailReason.GLINT, drawsBefore);
        }

        final ItemMesh owner = modelEntry(model);
        final ItemModelGeometry geometry = owner.geometry;
        final BailReason geometryReason = checkGeometry(geometry);
        if (geometryReason != null) {
            return bail(geometryReason, drawsBefore);
        }
        final List<BakedQuad>[] faces = geometry.faces();
        final boolean layered = geometry.whiteColors() && whiteCurrentColor();
        final ItemMesh mesh = layered ? owner : mesh(writer, colors, stack, model, faces);
        if (mesh == null || geometry.quads().isEmpty()) {
            return bail(BailReason.GEOMETRY, drawsBefore);
        }
        final TemplateBuffer[] layers = layered ? mesh.layerTemplates(writer) : null;
        final int[] tintColors = layered ? geometry.layerColors(colors, -1, stack) : null;
        final TemplateBuffer glintTemplate = separateGlint ? owner.glintTemplate(writer, faces) : null;
        if (separateGlint && glintTemplate == null) {
            return bail(BailReason.GLINT, drawsBefore);
        }

        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        final GlintMode previous = state.getInlineGlint();
        GLSMMatrices.glPushMatrix();
        try {
            if (inlineGlint != previous) state.setInlineGlint(inlineGlint);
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
            if (inlineGlint != GlintMode.NONE) InlineGlintRendering.recordDraw(inlineGlint, true);
            if (separateGlint) {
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
            if (inlineGlint != previous) state.setInlineGlint(previous);
            GLSMMatrices.glPopMatrix();
        }
        return SKIP;
    }

    private static boolean whiteCurrentColor() {
        final Color4 color = GLStateManager.ctx().color;
        return color.getRed() == 1 && color.getGreen() == 1 && color.getBlue() == 1 && color.getAlpha() == 1;
    }

    private static void endDiagnosticFrame(DiagnosticFrame diagnostic) {
        diagnosticDepth--;
        final long draws = GLSMDraws.drawCalls - diagnostic.drawsAtStart;
        if (diagnostic.entity != null && diagnostic.stack != null && diagnostic.model != null
            && draws > 0) {
            RenderCaptures.event(CaptureEvidence.STATE, "dropped_item_fallback", () -> Map.of(
                "entityId", diagnostic.entity.getEntityId(),
                "item", diagnostic.stack.isEmpty() ? "empty" : diagnostic.stack.getItem().getClass().getName(),
                "count", diagnostic.stack.getCount(), "model", diagnostic.model.getClass().getName(),
                "reason", diagnostic.bailReason == null ? "none" : diagnostic.bailReason.name(),
                "immediateDraws", draws), CaptureStackSite.DETECTION);
        }
        clearDiagnosticFrame(diagnostic);
    }

    private static DiagnosticFrame beginDiagnosticFrame(ItemStack stack, IBakedModel model) {
        if (diagnosticDepth == diagnosticFrames.size()) {
            diagnosticFrames.add(new DiagnosticFrame());
        }
        final DiagnosticFrame frame = diagnosticFrames.get(diagnosticDepth++);
        frame.drawnFrom = RUN;
        if (!RenderCaptures.wants(CaptureEvidence.STATE)) return frame;
        frame.entity = scopeEntities.isEmpty() ? null : scopeEntities.get(scopeEntities.size() - 1);
        frame.stack = stack;
        frame.model = model;
        frame.bailReason = null;
        frame.drawsAtStart = GLSMDraws.drawCalls;
        return frame;
    }

    private static void clearDiagnosticFrame(DiagnosticFrame frame) {
        frame.entity = null;
        frame.stack = null;
        frame.model = null;
        frame.emitted = null;
        frame.bailReason = null;
        frame.drawsAtStart = 0L;
    }

    private static void reportFallback(long drawnFrom, long expectedBefore) {
        if (drawnFrom >= 0L) {
            BatchEligibility.onPartFallback(drawnFrom, GLSMDraws.drawCalls, expectedBefore);
        }
    }

    /** Drops every cached mesh, on a texture reload or a shader pack change. */
    public static void clear() {
        MESHES.clear();
    }

    /** Returns the captured template, or null for empty models or incompatible vertex data and lighting. */
    public static TemplateBuffer template(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model) {
        final ItemMesh mesh = mesh(writer, colors, stack, model);
        return mesh == null ? null : mesh.base;
    }

    private static ItemMesh mesh(ItemQuadWriter writer, ItemColors colors, ItemStack stack, IBakedModel model) {
        final ItemModelGeometry geometry = FastLitItemDisplayListCache.isStableModel(model)
            ? modelGeometry(model) : ItemModelGeometry.sample(model);
        return checkGeometry(geometry) == null ? mesh(writer, colors, stack, model, geometry.faces()) : null;
    }

    /** Returns the source owned by the existing item cache after the caller has checked model stability. */
    public static ItemModelGeometry modelGeometry(IBakedModel model) {
        return modelEntry(model).geometry;
    }

    private static ItemMesh modelEntry(IBakedModel model) {
        final ItemMesh hit = MESHES.get(model, MODEL_SOURCE);
        if (hit != null && hit.geometry != null) return hit;
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model);
        final ItemMesh owner = hit != null ? hit : MESHES.insert(model, MODEL_SOURCE);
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
        /** Forge must handle the model's lightmap or non-diffuse quads. */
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
        /** At least one quad uses a vertex layout other than {@code ITEM}. */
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
        GLINT,
        /** CIT or a separate emissive layer needs the original render hooks. */
        RESOURCE_PACK;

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
        private TemplateBuffer emitted;
        private TemplateBuffer[] layers;

        private void retire() {
            if (emitted != null) ModelPartBatcher.INSTANCE.retireGeometry(emitted);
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
