package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPartPose;
import com.dhj.actinium.render.model.ModelPoseBatch;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.MatrixHelper;
import com.gtnewhorizon.gtnhlib.client.renderer.RuntimeOptionsBridge;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizons.angelica.api.tesr.ModelPartMeshBuilder;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputsInvalidator;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.glsm.states.PolygonState;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorEntityIds;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import com.gtnewhorizons.angelica.mixins.interfaces.ModelBoxData;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.rendering.items.ItemGlint;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.batchedentityrendering.impl.TransparencyType;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.MinecraftForgeClient;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.ToLongFunction;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class ModelPartBatcher {


    public static final ModelPartBatcher INSTANCE = new ModelPartBatcher();


    public enum BailReason {
        INACTIVE("tesr.bail.inactive"),
        RECORDING("tesr.bail.recording"),
        MATERIAL("tesr.bail.material"),
        TEXTURE("tesr.bail.texture"),
        TEMPLATE("tesr.bail.template"),
        FOREIGN_PROGRAM("tesr.bail.foreignProgram"),
        MIXED_RENDERER("tesr.bail.mixedRenderer");

        public static final BailReason[] VALUES = values();
        public final String plotName;

        BailReason(String plotName) {
            this.plotName = plotName;
        }
    }

    private static final long SWEEP_INTERVAL_MS = 5_000L;

    private static final ProfilePoint Z_ENTITY_LAYER_LOOP = new ProfilePoint("entityLayerLoop");
    private static final ProfilePoint Z_ENTITY_DEFERRED = new ProfilePoint("entityDeferred");

    private final AngelicaBufferSource bufferSource = new AngelicaBufferSource();
    private final AngelicaBufferSource entitySource = new AngelicaBufferSource();
    private final RetainedTesrGroups groups = new RetainedTesrGroups(bufferSource);
    private final RetainedTesrGroups entityGroups = new RetainedTesrGroups(entitySource);
    private final RetainedTesrGroups shadowGroups = new RetainedTesrGroups(bufferSource);
    private final RetainedTesrGroups shadowEntityGroups = new RetainedTesrGroups(bufferSource);
    private final RetainedTesrGroups[] allGroups = {groups, entityGroups, shadowGroups, shadowEntityGroups};
    private RetainedTesrGroups activeGroups = groups;
    private AngelicaBufferSource activeSource = bufferSource;
    private boolean entityTranslucentsHeld;
    private boolean shadow;
    private final AngelicaTesrMeshCache.GtnhMeshBackend captureBackend = new AngelicaTesrMeshCache.GtnhMeshBackend();
    private final Matrix4f identity = new Matrix4f();
    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f texMatrixScratch = new Matrix4f();
    private final Matrix4f replayView = new Matrix4f();
    private final EntityRenderCommands.DrawInputs drawInputs = new EntityRenderCommands.DrawInputs();
    private final EntityRenderCommands.DrawInputs geometryInputs = new EntityRenderCommands.DrawInputs();
    private EntityTextureAtlas.Slot geometryAtlasSlot;
    private final RetainedTesrGroups.ModelTarget geometryTarget = new RetainedTesrGroups.ModelTarget();
    private final Reference2ObjectOpenHashMap<TesrMaterial, TesrMaterial> geometryMaterials = new Reference2ObjectOpenHashMap<>();
    private final Matrix4f geometryPose = new Matrix4f();
    private final Matrix4f geometryTexture = new Matrix4f();
    private final ModelFaceCulling faceCulling = new ModelFaceCulling(ModelPartBatcher::retireCulledTemplate);
    private Matrix4f geometryTextureMatrix;
    private int geometryId;
    private boolean geometryDiscard;
    Matrix4fc replayTransform;
    private boolean replayOffsetEnabled;
    private float replayOffsetFactor, replayOffsetUnits;
    private int lastMvGeneration;
    private boolean mvCaptured;
    private int texGeneration;
    private boolean texCaptured;
    private boolean texIdentity;
    private boolean active;
    private ModelSubmission[] modelSubmissions = new ModelSubmission[8];
    private int modelSubmissionDepth;
    private final BoundTexture entityEffectCallerTexture = new BoundTexture();
    private RenderLayer pendingEntityEffect;
    private RenderLayer pendingEntityStream;
    private int pendingEntityStreamId;
    private long shadowQuads;
    private long shadowReceivers;
    private long shadowBatches;
    private Mode mode = Mode.BLOCK_ENTITIES;
    private boolean instancedThisCycle;
    private DeferredWorldRenderingPipeline shaderPipeline;
    private long lastSweepMs;
    private RenderLayer armorGlintLayer;
    private final Matrix4f armorGlintTexture = new Matrix4f();
    private int armorGlintColor, armorGlintLight, armorGlintOverlay;
    private static final int VANILLA_GLINT_COLOR = AngelicaBufferSource.packAbgr(0.5F * 0.76F, 0.25F * 0.76F, 0.8F * 0.76F, 1.0F);

    long parts;
    private long gpuPoseParts;
    long liveFallbacks;
    private long armorBaseReuses, glintPassReuses, armorLoopSkips, armorSectionSkips;
    private final long[] bails = new long[BailReason.VALUES.length];
    private long lastParts, lastLiveFallbacks;

    private static final Runnable ENTITY_STREAM_FLUSH = INSTANCE::finishEntityStream;
    private static final IntConsumer ENTITY_DRAW_COUNT = count -> BatchEligibility.onDrawSubmitted(GLSMDraws.drawCalls, count);
    private static final Runnable ENTITY_DRAW_FLUSH = () -> {
        if (!INSTANCE.entitiesActive()) return;
        if (!BatchEligibility.insideRenderer() && INSTANCE.pendingEntityStream == null) return;
        if (INSTANCE.hasQueuedGeometry()) INSTANCE.flushEntityEffects();
        if (BatchEligibility.insideRenderer()) BatchEligibility.onOrderedImmediateDraw(GLSMDraws.drawCalls);
    };

    public long statParts() { return parts; }
    public long statGpuPoseParts() { return gpuPoseParts; }
    public long statArmorBaseReuses() { return armorBaseReuses; }
    public long statGlintPassReuses() { return glintPassReuses; }
    public long statArmorLoopSkips() { return armorLoopSkips; }
    public long statArmorSectionSkips() { return armorSectionSkips; }
    public long statLiveFallbacks() { return liveFallbacks; }
    public long statInstancedDraws() { return sumGroups(g -> g.instancedDraws); }
    public long statInstancedInstances() { return sumGroups(g -> g.instancedInstances); }
    public long statCubeInstances() { return sumGroups(g -> g.cubeInstances); }
    public long statRedrawnInstances() { return sumGroups(g -> g.redrawnInstances); }
    public long statTexMatrixRuns() { return sumGroups(g -> g.texMatrixRuns); }

    private long sumGroups(ToLongFunction<RetainedTesrGroups> stat) {
        long sum = 0;
        for (RetainedTesrGroups group : allGroups) sum += stat.applyAsLong(group);
        return sum;
    }
    public long statBail(BailReason reason) { return bails[reason.ordinal()]; }
    public long statShadowQuads() { return shadowQuads; }
    public long statShadowReceivers() { return shadowReceivers; }
    public long statShadowDraws() { return shadowBatches; }

    private void bail(BailReason reason) {
        bails[reason.ordinal()]++;
        BatchEligibility.onBail(reason);
        RenderCaptures.event(CaptureEvidence.STATE, "model_batch_rejected", () -> Map.of(
            "reason", reason.name()), CaptureStackSite.DETECTION);
    }

    private static final class PartTemplate {
        TemplateBuffer template;
        CubeParams[] cubes;
        GpuCubeGeometry gpuGeometry;
        boolean cubesInsideTexture;
        float scale;
        long lastUsedMs;
        boolean emptyVanillaPart;
    }

    private final Reference2ObjectOpenHashMap<ModelRenderer, PartTemplate> templates = new Reference2ObjectOpenHashMap<>();

    private static final class LayerKey {
        ResourceLocation texture;
        TesrMaterial material;
        PassOverride pass;
        float offsetFactor;
        float offsetUnits;
        int glintSlot;
        int cull;
        boolean lit;
        boolean lightmap;
        boolean afterGlint;

        boolean matches(ResourceLocation texture, TesrMaterial material, PassOverride pass, float offsetFactor, float offsetUnits, int glintSlot, int cull, boolean lit, boolean lightmap, boolean afterGlint) {
            return this.texture == texture && this.material == material && pass == this.pass && this.offsetFactor == offsetFactor
                && this.offsetUnits == offsetUnits && this.glintSlot == glintSlot && this.cull == cull && this.lit == lit && this.lightmap == lightmap
                && this.afterGlint == afterGlint;
        }

        LayerKey set(ResourceLocation texture, TesrMaterial material, PassOverride pass, float offsetFactor, float offsetUnits, int glintSlot, int cull, boolean lit, boolean lightmap, boolean afterGlint) {
            this.texture = texture;
            this.material = material;
            this.pass = pass;
            this.offsetFactor = offsetFactor;
            this.offsetUnits = offsetUnits;
            this.glintSlot = glintSlot;
            this.cull = cull;
            this.lit = lit;
            this.lightmap = lightmap;
            this.afterGlint = afterGlint;
            return this;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof LayerKey other)) return false;
            return Objects.equals(texture, other.texture) && Objects.equals(material, other.material)
                && pass == other.pass
                && Float.floatToIntBits(offsetFactor) == Float.floatToIntBits(other.offsetFactor)
                && Float.floatToIntBits(offsetUnits) == Float.floatToIntBits(other.offsetUnits)
                && glintSlot == other.glintSlot && cull == other.cull && lit == other.lit && lightmap == other.lightmap && afterGlint == other.afterGlint;
        }

        @Override
        public int hashCode() {
            int h = (Objects.hashCode(texture) * 31 + Objects.hashCode(material)) * 31 + System.identityHashCode(pass);
            h = h * 31 + Float.floatToIntBits(offsetFactor);
            h = h * 31 + Float.floatToIntBits(offsetUnits);
            h = h * 31 + glintSlot;
            h = h * 31 + cull;
            h = h * 31 + (lit ? 1 : 0);
            h = h * 31 + (lightmap ? 1 : 0);
            h = h * 31 + (afterGlint ? 1 : 0);
            return h;
        }
    }

    private final Object2ObjectOpenHashMap<LayerKey, RenderLayer> layers = new Object2ObjectOpenHashMap<>();
    private final LayerKey scratchKey = new LayerKey();
    private static final int RECENT_LAYERS = 8;
    private final LayerKey[] recentKeys = new LayerKey[RECENT_LAYERS];
    private final RenderLayer[] recentLayers = new RenderLayer[RECENT_LAYERS];
    private int recentNext;
    private int recentLast;

    private static ResourceLocation lastBoundLocation;
    private static int lastBoundGlId = -1;
    private static int lastBoundGlintSlot = ShaderGlint.NO_TINT;

    /** Preserves the batch material's texture and glint selection across temporary bindings. */
    public static final class BoundTexture {
        ResourceLocation location;
        int id, glintSlot;

        public void capture() {
            id = GLSMTextures.getBoundTextureForServerState(0);
            location = id == lastBoundGlId ? lastBoundLocation : null;
            glintSlot = id == lastBoundGlId ? lastBoundGlintSlot : ShaderGlint.NO_TINT;
        }

        public void apply() {
            if (GLSMTextures.getBoundTextureForServerState(0) != id) return;
            setBoundTexture(location, id, glintSlot);
        }
    }

    private static EntityRenderCommands.DrawInputs liveInputs(EntityRenderCommands.DrawInputs inputs, GLContextState ctx, ResourceLocation texture, int textureId, TesrMaterial material, PassOverride pass,
        int glintSlot, int cull, boolean lit, boolean lightmap, boolean afterGlint) {
        final PolygonState polygon = ctx.polygonState;
        inputs.inheritedOffsetEnable = false;
        inputs.inheritedOffsetValues = false;
        inputs.inheritedLighting = false;
        return inputs.set(texture, textureId, material, pass, ctx.polygonOffsetFillState.isEnabled(),
            polygon.getOffsetFactor(), polygon.getOffsetUnits(), glintSlot, cull, lit, lightmap, afterGlint);
    }

    /** Queues local parameters without computing a final model-view matrix on the CPU. */
    public static boolean partDrawLocal(ModelRenderer part, float scale, ModelPoseBatch poses, int node) {
        final ModelPartBatcher batcher = INSTANCE;
        if (!batcher.active || batcher.modelSubmissionDepth == 0 || !RuntimeOptionsBridge.allowDirectMemoryAccess()) return false;
        final PartTemplate entry = batcher.templateFor(part, scale, null);
        if (entry.emptyVanillaPart) return true;
        if (entry.template == null || entry.cubes == null) return false;
        final ModelSubmission submission = batcher.modelSubmissions[batcher.modelSubmissionDepth - 1];
        if (!submission.ready) batcher.resolveModelSubmission(submission, null);
        if (submission.rejection != null || submission.shadowDecal) return false;
        if (batcher.selectedTemplate(entry.template, submission) != entry.template) return false;
        final int atlasRoute = batcher.atlasRoute(submission, entry.template, entry.cubes, entry.cubesInsideTexture);
        final RetainedTesrGroups.ModelTarget target = batcher.modelTarget(submission, atlasRoute == 1 ? 1 : 0);
        target.geometry = entry.gpuGeometry;
        submission.submitting = true;
        final boolean accepted;
        try {
            accepted = submission.groups.queueLocalPart(target, entry.cubes, scale, poses, node,
                submission.light, submission.color, submission.overlay, submission.entityInfo,
                submission.hasTextureMatrix ? submission.textureMatrix : null,
                target == submission.atlas ? submission.atlasSlot : null);
        } finally {
            submission.submitting = false;
            if (submission.clearPending) submission.clear();
        }
        if (accepted) {
            batcher.parts++;
            batcher.gpuPoseParts++;
            BatchEligibility.onPartQueued();
        }
        return accepted;
    }

    private ModelPartBatcher() {
        for (int i = 0; i < modelSubmissions.length; i++) modelSubmissions[i] = new ModelSubmission();
    }

    /** Opens a reusable target scope for a main model or a single layer. */
    public void beginModelSubmission() {
        invalidateModelSubmission();
        if (modelSubmissionDepth == modelSubmissions.length) {
            final int previous = modelSubmissions.length;
            modelSubmissions = Arrays.copyOf(modelSubmissions, previous * 2);
            for (int i = previous; i < modelSubmissions.length; i++) modelSubmissions[i] = new ModelSubmission();
        }
        modelSubmissionDepth++;
    }

    /** Releases the current target and requires an enclosing scope to resolve its inputs again. */
    public void endModelSubmission() {
        if (modelSubmissionDepth == 0) throw new IllegalStateException("No model submission scope is open");
        modelSubmissions[--modelSubmissionDepth].invalidateModelDrawInputs();
    }

    /** Discards a selected target when state outside GLSM changes its draw inputs. */
    public void invalidateModelSubmission() {
        if (modelSubmissionDepth != 0) modelSubmissions[modelSubmissionDepth - 1].invalidateModelDrawInputs();
    }

    public static void onTextureSwap(int glId, int glintSlot) {
        setBoundTexture(lastBoundLocation, glId, glintSlot);
    }

    public static void onTextureBind(ResourceLocation location, int glId) {
        setBoundTexture(location, glId, ShaderGlint.NO_TINT);
    }

    private static void setBoundTexture(ResourceLocation location, int glId, int glintSlot) {
        if (!Objects.equals(lastBoundLocation, location) || lastBoundGlId != glId || lastBoundGlintSlot != glintSlot) {
            INSTANCE.invalidateModelSubmission();
        }
        lastBoundLocation = location;
        lastBoundGlId = glId;
        lastBoundGlintSlot = glintSlot;
    }

    public void begin(Mode mode) {
        begin(mode, false);
    }

    /** Copies an explicit part pose into the batch without modifying GLSM matrices. */
    public static boolean partDraw(ModelRenderer part, float scale, ModelPartMeshBuilder builder, Matrix4fc modelView) {
        return partDraw(part, scale, builder, modelView, null);
    }

    /**
     * Reuses the caller's current context until a cold mesh capture invokes user code.
     */
    public static boolean partDraw(ModelRenderer part, float scale, ModelPartMeshBuilder builder, Matrix4fc modelView, GLContextState context) {
        final ModelPartBatcher r = INSTANCE;
        if (r.modelSubmissionDepth != 0) {
            final boolean queued = r.queueScopedPart(r.modelSubmissions[r.modelSubmissionDepth - 1], part, scale, builder, modelView, context);
            if (queued) BatchEligibility.onPartQueued();
            return queued;
        }
        if (!r.active) {
            r.bail(BailReason.INACTIVE);
            return false;
        }
        if (!BatchEligibility.batchingAllowed()) {
            r.bail(BailReason.MIXED_RENDERER);
            return false;
        }
        if (DisplayListManager.isRecording()) {
            r.bail(BailReason.RECORDING);
            return false;
        }
        if (!r.queuePart(part, scale, builder, modelView)) {
            r.liveFallbacks++;
            return false;
        }
        BatchEligibility.onPartQueued();
        return true;
    }

    void drawOpaque() {
        invalidateModelSubmission();
        if (!active || mode != Mode.BLOCK_ENTITIES || shadow) return;
        try {
            activeSource.endBatchWithType(TransparencyType.OPAQUE, activeGroups);
        } finally {
            activeSource.pauseBatch();
        }
    }

    boolean beginPeel() {
        invalidateModelSubmission();
        if (!active || mode != Mode.BLOCK_ENTITIES || shadow) return false;
        if (!activeSource.hasPendingLayers()) return false;
        activeSource.openDrawState();
        return true;
    }

    void drawPeeled(boolean replay) {
        activeGroups.setPeelReplay(!replay, replay);
        activeSource.drawPending(activeGroups);
    }

    void endPeel() {
        if (!active || mode != Mode.BLOCK_ENTITIES || shadow) return;
        try {
            activeGroups.setPeelReplay(false, false);
        } finally {
            activeSource.discard();
        }
    }

    void flushForStateChange() {
        invalidateModelSubmission();
        if (!active) return;
        if (shadow && mode == Mode.BLOCK_ENTITIES) {
            if (!hasQueuedGeometry()) return;
            active = false;
            try {
                drawBatches(false);
            } finally {
                active = true;
                continueSegment();
            }
            return;
        }
        flushNow(false);
        active = true;
        continueSegment();
    }

    boolean hasQueuedShadowGeometry() {
        return shadow && mode == Mode.BLOCK_ENTITIES && hasQueuedGeometry();
    }

    void discardInterruptedPass() {
        active = false;
        pendingEntityEffect = null;
        entityTranslucentsHeld = false;
        shaderPipeline = null;
        invalidateModelSubmission();
        entitySource.discard();
        bufferSource.discard();
        clearEntityHooks();
    }

    void discardShadowSegment() {
        if (!active || !shadow || mode != Mode.BLOCK_ENTITIES) return;
        try {
            activeSource.discard();
        } finally {
            continueSegment();
        }
    }

    private void continueSegment() {
        invalidateModelSubmission();
        mvCaptured = false;
        texCaptured = false;
        activeGroups.continuePass(identity, 0, 0, 0, instancedThisCycle ? TesrBatchRenderer.INSTANCE.instancedRenderer : null, shaderPipeline);
    }

    private void flushNow(boolean allowHold) {
        invalidateModelSubmission();
        if (!active) return;
        active = false;
        pendingEntityEffect = null;
        if (pendingEntityStream != null) {
            allowHold = false;
            clearEntityStream();
        }
        final boolean hold = allowHold && mode == Mode.ENTITIES && !shadow && MinecraftForgeClient.getRenderPass() == 0
            && shaderPipeline != null && shaderPipeline.shouldSeparateEntityDraws();
        if (shadow || mode != Mode.ENTITIES || !Iris.enabled) {
            drawBatches(hold);
            return;
        }
        // A state change can drain the queue between two renderer scopes in the same entity loop.
        try (GbufferPrograms.EntityPhase phase = GbufferPrograms.enterEntityPhase()) {
            if (!phase.changedPhase() && GbufferPrograms.isEntityLoopActive()) GbufferPrograms.onEntityRenderBoundary();
            drawBatches(hold);
        }
    }

    private void rejectEntityEffect(String reason, Entity entity, int vertexCount) {
        RenderCaptures.event(CaptureEvidence.STATE, "entity_effect_rejected", () -> Map.of(
            "effect", "fire", "reason", reason, "vertices", vertexCount,
            "entityId", entity == null ? -1 : entity.getEntityId()), CaptureStackSite.DETECTION);
    }

    private void drawBatches(boolean hold) {
        long entityLayerLoopToken = RenderProfiling.beginCpu(Z_ENTITY_LAYER_LOOP);
        try {
            activeSource.endBatchWithType(TransparencyType.OPAQUE, activeGroups);
            if (hold) {
                activeSource.endBatchWithType(TransparencyType.WATER_MASK, activeGroups);
                activeSource.pauseBatch();
                entityTranslucentsHeld = true;
            } else {
                activeSource.endBatch(activeGroups);
            }
        } finally {
            RenderProfiling.endCpu(entityLayerLoopToken);
        }
    }

    public void flushEntitiesAfterDeferred() {
        invalidateModelSubmission();
        if (!entityTranslucentsHeld) return;
        entityTranslucentsHeld = false;
        BatchStateGuard.suspend();
        long entityDeferredToken = RenderProfiling.beginCpu(Z_ENTITY_DEFERRED);
        try {
            final EntityRenderer entityRenderer = Minecraft.getMinecraft().entityRenderer;
            final int deferredDepth = GLSMAttribStack.pushState(StateSet.BATCH);
            try {
                GLSMDepthStencilAlpha.glDepthMask(true);
                GLSMDepthStencilAlpha.enableDepthTest();
                GLSMBlend.enableBlend();
                GLSMBlend.defaultBlendFunc();
                entityRenderer.enableLightmap();
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
                final boolean wrap = Iris.enabled && GbufferPrograms.getCurrentPhase() == WorldRenderingPhase.NONE;
                if (wrap) GbufferPrograms.beginEntities();
                try {
                    entitySource.endBatch(entityGroups);
                    recycleAtlas();
                    AngelicaBufferSource.rebindPass();
                } finally {
                    if (wrap) GbufferPrograms.endEntities();
                    entityRenderer.disableLightmap();
                }
            } finally {
                GLSMAttribStack.popStateTo(deferredDepth);
            }
        } finally {
            RenderProfiling.endCpu(entityDeferredToken);
            BatchStateGuard.resume();
        }
    }

    private void discardHeldEntities() {
        entityTranslucentsHeld = false;
        entitySource.discard();
        recycleAtlas();
    }

    private static void recycleAtlas() {
        if (AngelicaConfig.enableEntityTextureAtlas()) {
            EntityTextureAtlas.INSTANCE.recycleReleasedRegions();
        } else {
            EntityTextureAtlas.INSTANCE.freePages();
        }
    }

    public boolean isActive() {
        return active;
    }

    boolean hasHeldEntities() {
        return entityTranslucentsHeld;
    }

    boolean hasQueuedGeometry() {
        return active && activeSource.hasPendingLayers();
    }

    public boolean beginGlintCapture(GlintCapture capture) {
        return canCaptureGlint() && capture.begin(activeGroups);
    }

    public boolean canCaptureGlint() {
        return shaderPipeline == null && canQueueGlint();
    }

    /** Skipped glint blocks queue each layer as its own instanced draw, so a shader pack only needs its pass program current. */
    public boolean canQueueGlint() {
        return !shadow && canBatchGlint();
    }

    private boolean cannotQueueOrRecordGlint() {
        return shadow && (mode != Mode.ENTITIES || !EntityShadowReplay.isRecording()) || !canBatchGlint();
    }

    private boolean canBatchGlint() {
        return active && instancedThisCycle && BatchEligibility.batchingAllowed() && !GLStateManager.isRecordingDisplayList() && passProgramBound();
    }

    private boolean passProgramBound() {
        return GLSMPrograms.getActiveProgram() == (shaderPipeline != null ? shaderPipeline.getActivePassProgramId() : 0);
    }

    /** Entity and item geometry must replay with the same program, render target and lights. */
    public boolean matchesEntityPass(TesrMaterial material) {
        if (!entitiesActive() || GLStateManager.isForeignDraw() || !passProgramBound()) return false;
        if (shaderPipeline == null ? !BatchDrawDefaults.drawsToPassFramebuffer() : !shaderPipeline.isActivePassFramebufferBound()) {
            return false;
        }
        final GLContextState ctx = GLStateManager.ctx();
        return !DrawState.liveLit(ctx, material) || activeSource.matchesPassLighting(ctx);
    }

    /** A lit model with non-unit vertex normals requires the original path unless GL normalizes them. */
    public boolean canBatchWorldEntityItem(ITessellatorData tess) {
        if (!worldEntityItemState(true)) return false;
        final GLContextState ctx = GLStateManager.ctx();
        return !ctx.lightingState.isEnabled() || ctx.normalizeState.isEnabled() || EntityMaterials.hasUnitNormals(tess);
    }

    /** Forge perspective callbacks can change the atlas binding or install a custom transform. */
    public boolean canBatchWorldEntityItem() {
        return worldEntityItemState(false);
    }

    private boolean worldEntityItemState(boolean completedDraw) {
        if (!entityPassActive() || !EntityRenderCalls.insideWorldEntityModel() || !GLStateManager.isMainThread()
            || BatchStateGuard.isSuspended() || DeferredDrawBatcher.isActive() || activeGroups.glintCapture != null
            || lastBoundGlId <= 0 || lastBoundGlintSlot != ShaderGlint.NO_TINT
            || !TextureMap.LOCATION_BLOCKS_TEXTURE.equals(lastBoundLocation)) return false;
        final GLContextState ctx = GLStateManager.ctx();
        if (!ctx.textures.getTextureUnitStates(0).isEnabled() || DeferredTextureBinding.modelTexture(ctx) != lastBoundGlId
            || !ctx.blendMode.isEffectivelyEnabled() || ctx.scissorTest.isEnabled()
            || ctx.colorLogicOpState.isEnabled()
            || ctx.polygonState.getOffsetClamp() != 0 || !unitTexIdentity(ctx)) return false;
        // A completed base draw can keep an enabled stencil test if both faces pass and preserve every value.
        if (ctx.stencilTest.isEnabled() && (!completedDraw || !ItemGlint.canResetStencil())) return false;
        final boolean allowScale = shaderPipeline == null && (!ctx.lightingState.isEnabled()
            || ctx.normalizeState.isEnabled() || ctx.rescaleNormalState.isEnabled());
        return EntityMaterials.supportsTransform(ctx.modelViewMatrix, allowScale);
    }

    public boolean replayGlint(GlintCapture capture) {
        return replayGlint(capture, GLStateManager.getTextures().getTextureUnitMatrix(0));
    }

    public boolean queueSecondArmorGlint(GlintCapture capture) {
        final Matrix4f second = GlintClock.secondArmorMatrix(GLStateManager.getTextures().getTextureUnitMatrix(0));
        if (second == null || !replayGlint(capture, second)) return false;
        armorLoopSkips++;
        return true;
    }

    private boolean replayGlint(GlintCapture capture, Matrix4f textureMatrix) {
        if (!active || shaderPipeline != null || shadow || !BatchEligibility.batchingAllowed() || GLSMPrograms.getActiveProgram() != 0 || GLStateManager.isRecordingDisplayList()) return false;
        if (!EntityMaterials.canSkipVanillaGlint(GLStateManager.ctx()) || !capture.replay(activeGroups, textureMatrix)) return false;
        glintPassReuses++;
        BatchEligibility.onPartQueued();
        return true;
    }

    public boolean beginArmorCapture(GlintCapture capture) {
        if (cannotQueueOrRecordGlint() || !capture.beginBase(activeGroups, currentOverlay())) return false;
        if (shadow) capture.beginShadowReplay();
        return true;
    }

    boolean canReplayGlint(TesrMaterial material) {
        return entityPassActive() && instancedThisCycle && activeGroups.glintCapture == null
            && activeGroups.canCopyInstances(material);
    }

    boolean canInstanceBaseAndGlint(EntityRenderCommands.Model base, boolean glintLightmap) {
        final EntityRenderCommands.DrawInputs inputs = base.inputs;
        if (!activeGroups.canCopyInstances(inputs.material)) return false;
        if (shaderPipeline == null) return true;
        final RenderCondition condition = inputs.pass.entityCondition(inputs.material.transparency() == TesrMaterial.Transparency.TRANSLUCENT);
        if (condition == null) return false;
        final Instancing kind = base.drawsCubes() ? Instancing.CUBE : Instancing.TEMPLATE;
        return shaderPipeline.hasInstancedVariant(condition, InputAvailability.of(inputs.texture != null, inputs.lightmap), kind)
            && shaderPipeline.hasInstancedVariant(RenderCondition.GLINT, InputAvailability.of(true, glintLightmap), kind);
    }

    public boolean reuseArmorBase(GlintCapture base, GlintCapture glint) {
        if (!canCaptureGlint() || !glint.beginTrusted(activeGroups)) return false;
        final boolean copied;
        try {
            copied = base.copyBase(this, activeGroups);
        } finally {
            glint.end();
        }
        if (!copied) {
            glint.reset();
            return false;
        }
        armorBaseReuses++;
        return true;
    }

    public boolean queueSkippedArmorGlint(GlintCapture base, ResourceLocation glintTexture) {
        if (cannotQueueOrRecordGlint() || GLSMTextures.getActiveTextureUnit() != 0 || !GLStateManager.getTextures().getTextureUnitStates(0).isEnabled()) return false;
        if (!EntityMaterials.canSkipVanillaGlint(GLStateManager.ctx())) return false;
        if (!(shadow ? base.recordBothLayers(this, activeGroups, glintTexture) : base.queueBothLayers(this, activeGroups, glintTexture))) return false;
        if (!shadow) {
            armorBaseReuses++;
            glintPassReuses++;
            armorSectionSkips++;
        }
        BatchEligibility.onPartQueued();
        return true;
    }

    /**
     * Queues the two glint layers of an item whose base geometry is already in the batch.
     *
     * @param color instance colour multiplied into the untinted geometry, which is the colour the
     *              skipped vanilla glint pass would have multiplied into every vertex
     * @return whether the layers were queued
     */
    public boolean queueSkippedItemGlint(TemplateBuffer template, TesrMaterial material, int color) {
        if (!canQueueSkippedItemGlint(material)) return false;
        final EntityRenderCommands.DrawInputs inputs = glintInputs(ItemGlint.texture(), material, ShaderGlint.NO_TINT, false);
        if (shadow) {
            final EntityRenderCommands.ItemGlint entry = EntityShadowReplay.recordItemGlint(currentModelView(), inputs);
            if (entry == null) return false;
            GLStateManager.requireExitDrawState(false);
            entry.instance.set(template, GLSMConfig.packedLastBrightness(), color, currentOverlay(), currentEntityInfo(0));
            return true;
        }
        final RenderLayer layer = layerFor(ItemGlint.texture(), inputs);
        activeGroups.queueGlintLayers(template, layer, material, currentModelView(), GLSMConfig.packedLastBrightness(), color, currentOverlay(), currentEntityInfo(0),
            ItemGlint.firstMatrix(), ItemGlint.secondMatrix());
        parts++;
        glintPassReuses++;
        return true;
    }

    /**
     * Whether {@link #queueSkippedItemGlint} accepts these layers, without queueing them. A caller
     * that has already queued the base geometry checks this first, so a refused glint does not
     * leave the item half batched.
     */
    public boolean canQueueSkippedItemGlint(TesrMaterial material) {
        if (cannotQueueOrRecordGlint()) return false;
        if (GLSMTextures.getActiveTextureUnit() != 0) return false;
        if (!EntityMaterials.canSkipVanillaGlint(GLStateManager.ctx())) return false;
        if (!activeGroups.canCopyInstances(material)) return false;
        if (!MatrixHelper.isIdentity(GLStateManager.getTextures().getTextureUnitMatrix(0))) return false;
        return !shadow || material != EntityMaterials.ITEM_GLINT || ItemGlint.canResetStencil();
    }

    boolean recordArmorGlint(int start, int end, ResourceLocation texture) {
        if (EntityShadowReplay.recordArmorGlint(start, end, glintInputs(texture, EntityMaterials.GLINT, ShaderGlint.NO_TINT, false)) == null) return false;
        GLStateManager.requireExitDrawState(false);
        return true;
    }

    public void begin(Mode mode, boolean shadow) {
        invalidateModelSubmission();
        BatchStateFallback.install();
        this.mode = mode;
        this.shadow = shadow;
        instancedThisCycle = TesrBatchRenderer.instancedCapable();
        shaderPipeline = TesrBatchRenderer.deferredPipeline();
        if (!AngelicaConfig.enableEntityBatching() || !(instancedThisCycle || shaderPipeline != null)) {
            active = false;
            shaderPipeline = null;
            return;
        }
        final boolean entityPass = mode == Mode.ENTITIES && !shadow;
        if (entityPass && entityTranslucentsHeld) {
            discardHeldEntities();
        }
        // Held entity translucents draw after deferred and can still sample regions released before them
        if (!entityTranslucentsHeld) recycleAtlas();
        active = true;
        if (mode == Mode.ENTITIES) {
            BatchStateGuard.drawFlush = ENTITY_DRAW_FLUSH;
            BatchStateGuard.drawCounter = ENTITY_DRAW_COUNT;
        }
        final long nowMs = System.currentTimeMillis();
        mvCaptured = false;
        texCaptured = false;
        final boolean replayEntities = mode == Mode.ENTITIES && AngelicaConfig.entityShadowReplayEnabled();
        activeGroups = shadow ? (replayEntities ? shadowEntityGroups : shadowGroups) : entityPass ? entityGroups : groups;
        activeSource = entityPass ? entitySource : bufferSource;
        activeSource.setIdKind(mode == Mode.ENTITIES ? AngelicaBufferSource.GroupIdKind.ENTITY : AngelicaBufferSource.GroupIdKind.BLOCK_ENTITY);
        activeSource.capturePassLighting();
        BatchDrawDefaults.capturePassFramebuffer();
        activeGroups.beginPass(identity, 0, 0, 0, instancedThisCycle ? TesrBatchRenderer.INSTANCE.instancedRenderer : null, shaderPipeline);
        if (replayEntities && shaderPipeline != null) EntityShadowReplay.beginPass(shadow, MinecraftForgeClient.getRenderPass());
        if (nowMs - lastSweepMs >= SWEEP_INTERVAL_MS) {
            lastSweepMs = nowMs;
            for (RetainedTesrGroups group : allGroups) group.sweep(nowMs);
            sweepTemplates(nowMs);
        }
    }

    private Matrix4f currentModelView() {
        return currentModelView(GLStateManager.ctx());
    }

    private GLContextState capturedModelViewContext, capturedTextureContext;

    private Matrix4f currentModelView(GLContextState ctx) {
        final int mvGen = ctx.mvGeneration;
        if (!mvCaptured || capturedModelViewContext != ctx || mvGen != lastMvGeneration) {
            capturedModelViewContext = ctx;
            modelView.set(ctx.modelViewMatrix);
            lastMvGeneration = mvGen;
            mvCaptured = true;
        }
        return modelView;
    }

    private long currentEntityInfo(int item) {
        return shaderPipeline != null ? CapturedRenderingState.INSTANCE.entityInfo(item) : 0L;
    }

    int currentOverlay() {
        return currentOverlay(GLStateManager.ctx());
    }

    private int currentOverlay(GLContextState ctx) {
        return shaderPipeline != null ? AngelicaBufferSource.packEntityColor(CapturedRenderingState.INSTANCE.getCurrentEntityColor())
            : AngelicaBufferSource.packAbgr(ctx.overlayR, ctx.overlayG, ctx.overlayB, ctx.overlayA);
    }

    boolean prepareArmorGlint() {
        if (GLSMTextures.getBoundTextureForServerState() != lastBoundGlId || lastBoundLocation == null) return false;
        final Color4 color = GLSMCurrentAttribs.getColor();
        setArmorGlint(lastBoundLocation, lastBoundGlintSlot, DrawState.liveLit(EntityMaterials.GLINT), GLStateManager.getTextures().getTextureUnitMatrix(0),
            AngelicaBufferSource.packAbgr(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha()));
        return true;
    }

    boolean prepareSkippedArmorGlint(ResourceLocation glintTexture) {
        setArmorGlint(glintTexture, ShaderGlint.NO_TINT, false, GlintClock.firstArmorMatrix(), VANILLA_GLINT_COLOR);
        return true;
    }

    private void setArmorGlint(ResourceLocation texture, int glintSlot, boolean lit, Matrix4f textureMatrix, int color) {
        armorGlintLayer = layerFor(texture, glintInputs(texture, EntityMaterials.GLINT, glintSlot, lit));
        armorGlintTexture.set(textureMatrix);
        armorGlintColor = color;
        armorGlintLight = GLSMConfig.packedLastBrightness();
        armorGlintOverlay = currentOverlay();
    }

    void copyArmorGlint(RetainedTesrGroups.InstanceColumns base, int start, int end, boolean inPlace) {
        if (inPlace) {
            activeGroups.referenceInstances(base, start, end, armorGlintLayer, EntityMaterials.GLINT, armorGlintColor, armorGlintTexture);
        } else {
            activeGroups.copyInstances(base, start, end, armorGlintLayer, EntityMaterials.GLINT, armorGlintLight, armorGlintColor, armorGlintOverlay, armorGlintTexture);
        }
        parts += end - start;
    }

    void queueArmorGlintLayers(RetainedTesrGroups.InstanceColumns base, RetainedTesrGroups.TexRun baseRun, int start, int end) {
        activeGroups.referenceGlintLayers(base, baseRun, start, end, armorGlintLayer, EntityMaterials.GLINT, armorGlintColor, GlintClock.firstArmorMatrix(), GlintClock.secondArmorMatrix());
        parts += end - start;
    }

    /** Uses logical base materials only where OpenGL atlas batches remove real texture switches. */
    boolean canDeferModelTexture() {
        return entityPassActive() && shaderPipeline == null && instancedThisCycle
            && AngelicaConfig.enableEntityTextureAtlas() && BatchEligibility.batchingAllowed()
            && !DisplayListManager.isRecording() && GLStateManager.isMainThread()
            && GLStateManager.ctx().activeProgram == 0 && GLSMTextures.getActiveTextureUnit() == 0
            && RENDER_BACKEND.isOpenGL();
    }

    public boolean entityPassActive() {
        return entitiesActive() && !shadow;
    }

    boolean canReplayEntity() {
        return entityPassActive() && passProgramBound();
    }

    /** Whether a batch cycle is open, so model parts can be handed to it instead of drawn immediately. */
    public static boolean isBatchingActive() {
        return INSTANCE.active;
    }

    public boolean entitiesActive() {
        return active && mode == Mode.ENTITIES;
    }

    public boolean isShadowPass() {
        return active && shadow;
    }

    boolean recordsEntitySubmissions(RetainedTesrGroups groups) {
        return active && shadow && mode == Mode.ENTITIES && activeGroups == groups;
    }

    /** Exposes the current queue to package-local render hosts that apply their own texture bindings. */
    RetainedTesrGroups queuedModelGroups() { return activeGroups; }

    public static boolean partDraw(ModelRenderer part, float scale, ModelPartMeshBuilder builder) {
        return partDraw(part, scale, builder, null);
    }

    public void flush() {
        BatchStateGuard.suspend();
        try {
            flushNow(true);
        } finally {
            clearEntityHooks();
            BatchStateGuard.resume();
            DeferredTextureBinding.consume();
        }
    }

    private void clearEntityHooks() {
        clearEntityStream();
        if (BatchStateGuard.drawFlush == ENTITY_DRAW_FLUSH) BatchStateGuard.drawFlush = null;
        if (BatchStateGuard.drawCounter == ENTITY_DRAW_COUNT) BatchStateGuard.drawCounter = null;
    }

    private EntityRenderCommands.DrawInputs glintInputs(ResourceLocation texture, TesrMaterial material, int glintSlot, boolean lit) {
        final GLContextState ctx = GLStateManager.ctx();
        return liveInputs(drawInputs, ctx, texture, 0, material, PassOverride.NONE, glintSlot, DrawState.liveCull(ctx, material), lit, DrawState.liveLightmap(ctx), false);
    }

    /** Returns this pass's local-pose collector after resolving the current model scope. */
    public ModelPoseBatch localPoseBatch() {
        return localPoseBatch(null);
    }

    public ModelPoseBatch localPoseBatch(GLContextState context) {
        if (!active || modelSubmissionDepth == 0 || !AngelicaConfig.gpuModelDataEnabled()) return null;
        final ModelSubmission submission = modelSubmissions[modelSubmissionDepth - 1];
        if (!submission.ready) {
            resolveModelSubmission(submission, context);
            if (submission.rejection == null && !submission.shadowDecal) submission.register();
        }
        if (submission.rejection != null || submission.shadowDecal) return null;
        return activeGroups.localPoseBatch(submission.inputs.material);
    }

    private void resolveModelSubmission(ModelSubmission submission, GLContextState context) {
        if (!checkModelSubmission(submission)) return;
        resolveCheckedModelSubmission(submission, context);
    }

    private boolean rejectModelSubmission(ModelSubmission submission) {
        final BailReason reason = submission.rejection;
        final boolean early = submission.earlyRejection;
        bail(reason);
        if (!early) liveFallbacks++;
        return false;
    }

    private void rejectModelSubmission(ModelSubmission submission, GLContextState ctx, BailReason reason, boolean early) {
        submission.context = ctx;
        submission.rejection = reason;
        submission.earlyRejection = early;
        submission.ready = true;
        submission.register();
    }

    private boolean checkModelSubmission(ModelSubmission submission) {
        final BailReason reason = !active ? BailReason.INACTIVE : !BatchEligibility.batchingAllowed() ? BailReason.MIXED_RENDERER
            : DisplayListManager.isRecording() ? BailReason.RECORDING : null;
        if (reason == null) return true;
        rejectModelSubmission(submission, GLStateManager.ctx(), reason, true);
        return false;
    }

    private void resolveCheckedModelSubmission(ModelSubmission submission, GLContextState context) {
        finishEntityStream();
        final GLContextState ctx = context != null ? context : GLStateManager.ctx();
        submission.context = ctx;
        if (shadow && isDepthEqualDecalState()) {
            submission.shadowDecal = true;
            submission.ready = true;
            submission.register();
            return;
        }
        if (shaderPipeline != null && ctx.activeProgram != shaderPipeline.getActivePassProgramId()) {
            rejectModelSubmission(submission, ctx, BailReason.FOREIGN_PROGRAM, false);
            return;
        }
        final boolean identity = unitTexIdentity(ctx);
        final TesrMaterial material = EntityMaterials.fromCurrentState(ctx, identity);
        if (material == null) {
            captureMaterialBail();
            rejectModelSubmission(submission, ctx, BailReason.MATERIAL, false);
            return;
        }
        final ResourceLocation texture;
        if (EntityMaterials.isOverlay(material)) {
            texture = null;
        } else {
            if (DeferredTextureBinding.modelTexture(ctx) != lastBoundGlId || lastBoundLocation == null) {
                rejectModelSubmission(submission, ctx, BailReason.TEXTURE, false);
                return;
            }
            texture = lastBoundLocation;
        }
        submission.hasTextureMatrix = texture != null && !identity;
        if (submission.hasTextureMatrix) submission.textureMatrix.set(texMatrixScratch);
        final PassOverride pass = shaderPipeline != null ? PassOverride.capture() : PassOverride.NONE;
        final int glintSlot = material.special().isGlint() ? lastBoundGlintSlot : ShaderGlint.NO_TINT;
        liveInputs(submission.inputs, ctx, texture, lastBoundGlId, material, pass, glintSlot,
            DrawState.liveCull(ctx, material), DrawState.liveLit(ctx, material), DrawState.liveLightmap(ctx), false);
        final CapturedRenderingState captured = CapturedRenderingState.INSTANCE;
        submission.id = groupId(shaderPipeline != null, mode == Mode.ENTITIES || pass.isEntityPhase(),
            captured.getCurrentRenderedEntity(), captured.getCurrentRenderedBlockEntity());
        final Color4 color = ctx.color;
        submission.color = AngelicaBufferSource.packAbgr(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
        submission.overlay = currentOverlay(ctx);
        submission.entityInfo = currentEntityInfo(captured.getCurrentRenderedItem());
        submission.light = GLSMConfig.packBrightness(ctx.lastBrightnessX, ctx.lastBrightnessY);
        submission.groups = activeGroups;
        submission.cullModelFaces = canCullModelFaces(submission.inputs, submission.hasTextureMatrix);
        if (submission.cullModelFaces) {
            final ITextureObject object = Minecraft.getMinecraft().getTextureManager().getTexture(texture);
            submission.staticModelTexture = object != null && object.getClass() == SimpleTexture.class;
        }
        submission.ready = true;
    }

    private int atlasRoute(ModelSubmission submission, TemplateBuffer template, CubeParams[] cubes, boolean cubesInsideTexture) {
        if (submission.hasTextureMatrix) return 0;
        if (!submission.atlasCapabilitiesReady) {
            final boolean instanced = submission.groups.instancesCubes(submission.inputs.material);
            submission.atlasCubes = instanced && submission.groups.hasCubeAtlasProgram();
            submission.atlasTemplates = instanced && submission.groups.hasTemplateAtlasProgram();
            submission.atlasCapabilitiesReady = true;
        }
        if (cubes != null && cubesInsideTexture && submission.atlasCubes) return 1;
        return template.atlasUvCompatible && submission.atlasTemplates ? 2 : 0;
    }

    private RetainedTesrGroups.ModelTarget modelTarget(ModelSubmission submission, int atlasRoute) {
        boolean selecting = false;
        if (atlasRoute != 0 && !submission.atlasResolved) {
            selecting = true;
            submission.detach();
            submission.atlasSlot = atlasSlotForQualified(submission.inputs.material, lastBoundGlId, submission.context);
            submission.atlasResolved = true;
        }
        final boolean atlas = atlasRoute != 0 && submission.atlasSlot != null;
        final RetainedTesrGroups.ModelTarget target = atlas ? submission.atlas : submission.plain;
        if (target.group == null) {
            selecting = true;
            submission.detach();
            final ResourceLocation texture = atlas ? Objects.requireNonNull(submission.atlasSlot.page).location : submission.inputs.texture;
            submission.groups.bindModelTarget(target, layerFor(texture, submission.inputs), submission.id, submission.inputs);
            final RetainedTesrGroups.ModelTarget previous = atlas ? submission.plain : submission.atlas;
            if (previous.group != null) submission.groups.refreshModelTarget(previous, submission.inputs);
        }
        if (selecting) submission.register();
        return target;
    }

    private boolean queueScopedPart(ModelSubmission submission, ModelRenderer part, float scale, ModelPartMeshBuilder builder, Matrix4fc explicitModelView, GLContextState context) {
        if (submission.ready && submission.rejection != null) return rejectModelSubmission(submission);
        if (!submission.ready && !checkModelSubmission(submission)) return rejectModelSubmission(submission);
        if (builder == null && !RuntimeOptionsBridge.allowDirectMemoryAccess()) {
            bail(BailReason.TEMPLATE);
            liveFallbacks++;
            return false;
        }
        PartTemplate entry = templates.get(part);
        final boolean capturing = entry == null || entry.scale != scale;
        if (capturing) entry = capture(part, scale, entry, builder);
        entry.lastUsedMs = lastSweepMs;
        if (entry.emptyVanillaPart) return true;
        if (!submission.ready) {
            if (capturing) resolveModelSubmission(submission, null);
            else resolveCheckedModelSubmission(submission, context);
        }
        if (submission.rejection != null) return rejectModelSubmission(submission);
        if (submission.shadowDecal) {
            EntityShadowReplay.rejectShadowOnly();
            return true;
        }
        if (entry.template == null) {
            submission.register();
            bail(BailReason.TEMPLATE);
            liveFallbacks++;
            return false;
        }
        final TemplateBuffer selected = selectedTemplate(entry.template, submission);
        if (selected.vertexCount == 0) return true;
        final boolean original = selected == entry.template;
        final int atlasRoute = atlasRoute(submission, selected, original ? entry.cubes : null, original && entry.cubesInsideTexture);
        final RetainedTesrGroups.ModelTarget target = modelTarget(submission, atlasRoute);
        final CubeParams[] cubes = target == submission.atlas && atlasRoute == 2 ? null : original ? entry.cubes : null;
        target.geometry = cubes == null ? null : entry.gpuGeometry;
        final Matrix4fc pose = explicitModelView != null ? explicitModelView : currentModelView(submission.context);
        submission.submitting = true;
        try {
            submission.groups.queueAndRecord(target, selected, cubes, scale, pose, submission.light, submission.color,
                submission.overlay, submission.entityInfo, submission.id, submission.hasTextureMatrix ? submission.textureMatrix : null,
                target == submission.atlas ? submission.atlasSlot : null,
                selected.atlasUvCompatible || original && entry.cubesInsideTexture, submission.inputs);
        } finally {
            submission.submitting = false;
            if (submission.clearPending) submission.clear();
        }
        parts++;
        return true;
    }

    private boolean prepareGeometry(TemplateBuffer template, ResourceLocation texture, TesrMaterial requested) {
        if (!acceptsGeometry()) return false;
        finishEntityStream();
        final GLContextState ctx = GLStateManager.ctx();
        final TesrMaterial resolved = requested == TesrMaterial.CURRENT_STATE
            ? EntityMaterials.fromCurrentState(ctx, unitTexIdentity(ctx)) : requested;
        if (resolved == null) return false;
        invalidateModelSubmission();
        geometryDiscard = shadow && isDepthEqualDecalState();
        if (geometryDiscard) {
            EntityShadowReplay.rejectShadowOnly();
            return true;
        }
        TesrMaterial material = geometryMaterials.get(resolved);
        if (material == null) {
            material = resolved.streamed();
            geometryMaterials.put(resolved, material);
        }
        final int textureId = texture == null ? 0 : geometryTexture(texture).getGlTextureId();
        GLStateManager.requireExitDrawState(false);
        geometryTextureMatrix = texture != null && !unitTexIdentity(ctx) ? geometryTexture.set(texMatrixScratch) : null;
        final PassOverride pass = shaderPipeline == null ? PassOverride.NONE : PassOverride.capture();
        final int tint = material.special().isGlint() ? lastBoundGlintSlot : ShaderGlint.NO_TINT;
        liveInputs(geometryInputs, ctx, texture, textureId, material, pass, tint,
            DrawState.liveCull(ctx, material), DrawState.liveLit(ctx, material), DrawState.liveLightmap(ctx), false);
        final CapturedRenderingState captured = CapturedRenderingState.INSTANCE;
        geometryId = groupId(shaderPipeline != null, mode == Mode.ENTITIES || pass.isEntityPhase(),
            captured.getCurrentRenderedEntity(), captured.getCurrentRenderedBlockEntity());
        geometryAtlasSlot = texture != null && geometryTextureMatrix == null && template.atlasUvCompatible
            && activeGroups.instancesAtlasTemplates(material) ? atlasSlotForQualified(material, textureId, ctx) : null;
        final ResourceLocation targetTexture = geometryAtlasSlot == null ? texture : Objects.requireNonNull(geometryAtlasSlot.page).location;
        activeGroups.bindModelTarget(geometryTarget, layerFor(targetTexture, geometryInputs), geometryId, geometryInputs);
        return true;
    }

    private boolean queuePart(ModelRenderer part, float scale, ModelPartMeshBuilder builder, Matrix4fc modelView) {
        if (builder == null && !RuntimeOptionsBridge.allowDirectMemoryAccess()) {
            bail(BailReason.TEMPLATE);
            return false;
        }
        final PartTemplate entry = templateFor(part, scale, builder);
        if (entry.emptyVanillaPart) {
            return true;
        }
        if (shadow && isDepthEqualDecalState()) {
            EntityShadowReplay.rejectShadowOnly();
            return true;
        }
        return queueTemplate(entry.template, entry.cubes, entry.cubesInsideTexture, scale, null, false, modelView);
    }

    public boolean queueTemplate(TemplateBuffer template, TesrMaterial material) {
        invalidateModelSubmission();
        return queueTemplate(template, null, false, 1.0f, material, false);
    }

    /** Queues a registered instance through the normal model layers, owning its pose before returning. */
    public boolean submitGeometry(TemplateBuffer template, float[] matrix, int offset, int light, int color,
                                  int overlay, long info, ResourceLocation texture, TesrMaterial material) {
        if (!prepareGeometry(template, texture, material)) return false;
        if (!geometryDiscard) {
            geometryPose.set(matrix, offset);
            activeGroups.queueGeometry(geometryTarget, template, geometryPose, light, color, overlay, info,
                geometryId, geometryTextureMatrix, geometryAtlasSlot, geometryInputs);
            parts++;
            BatchEligibility.onPartQueued();
        }
        return true;
    }

    /** Resolves material and target eligibility before composing a registered local tree. */
    public boolean submitGeometryLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color,
                                       int overlay, long info, ResourceLocation texture, TesrMaterial material) {
        if (!prepareGeometry(template, texture, material)) return false;
        if (!geometryDiscard) {
            poses.pose(node, geometryPose);
            activeGroups.queueGeometry(geometryTarget, template, geometryPose, light, color, overlay, info,
                geometryId, geometryTextureMatrix, geometryAtlasSlot, geometryInputs);
            parts++;
            BatchEligibility.onPartQueued();
        }
        return true;
    }

    /** Selects eligibility once, then copies and queues the complete validated batch. */
    public boolean submitGeometryBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                                       int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                                       int instanceCount, ResourceLocation texture, TesrMaterial material) {
        if (instanceCount == 0) return true;
        if (!prepareGeometry(template, texture, material)) return false;
        if (!geometryDiscard) {
            for (int i = 0, matrix = matrixOffset; i < instanceCount; i++, matrix += matrixStride) {
                final int attribute = instanceOffset + i;
                geometryPose.set(matrices, matrix);
                activeGroups.queueGeometry(geometryTarget, template, geometryPose, lights[attribute], colors[attribute],
                    overlays[attribute], infos[attribute], geometryId, geometryTextureMatrix, geometryAtlasSlot, geometryInputs);
            }
            parts += instanceCount;
            BatchEligibility.onPartQueued();
        }
        return true;
    }

    /** Checks submission scope and program without loading textures or composing local poses. */
    public boolean acceptsGeometry() {
        return active && activeGroups.acceptsRegisteredGeometry() && GLStateManager.isMainThread()
            && BatchEligibility.batchingAllowed() && !DisplayListManager.isRecording()
            && (shaderPipeline == null || GLStateManager.ctx().activeProgram == shaderPipeline.getActivePassProgramId());
    }

    private boolean canCullModelFaces(EntityRenderCommands.DrawInputs inputs, boolean textureMatrix) {
        return AngelicaConfig.enableModelFaceCulling() && shaderPipeline == null && !textureMatrix
            && inputs.texture != null && inputs.material.shader() == null
            && inputs.material.special() == TesrMaterial.SpecialRender.NONE
            && inputs.material.transparency() == TesrMaterial.Transparency.OPAQUE && inputs.material.cutoutAlpha() > 0;
    }

    private static ITextureObject geometryTexture(ResourceLocation location) {
        final TextureManager manager = Minecraft.getMinecraft().getTextureManager();
        final ITextureObject current = manager.getTexture(location);
        if (current != null) return current;
        final int binding = GLSMTextures.getBoundTextureForServerState(0);
        final ResourceLocation previousLocation = lastBoundLocation;
        final int previousId = lastBoundGlId;
        final int previousTint = lastBoundGlintSlot;
        final int previousUnit = GLSMTextures.getActiveTextureUnit();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            manager.loadTexture(location, new SimpleTexture(location));
            return manager.getTexture(location);
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, binding);
            setBoundTexture(previousLocation, previousId, previousTint);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previousUnit);
        }
    }

    /** Defers GPU resource retirement until already queued instances have consumed their source. */
    public void retireGeometry(TemplateBuffer template) {
        faceCulling.invalidate(template);
        TesrBatchRenderer.INSTANCE.retire(template);
    }

    private static void retireCulledTemplate(TemplateBuffer template) {
        TesrBatchRenderer.INSTANCE.retire(template);
    }

    private TemplateBuffer selectedTemplate(TemplateBuffer source, ModelSubmission submission) {
        return submission.cullModelFaces
            ? faceCulling.select(source, submission.inputs.textureId, submission.staticModelTexture).template() : source;
    }

    private TemplateBuffer selectedTemplate(TemplateBuffer source, EntityRenderCommands.DrawInputs inputs, boolean textureMatrix) {
        if (!canCullModelFaces(inputs, textureMatrix)) return source;
        final ITextureObject texture = Minecraft.getMinecraft().getTextureManager().getTexture(inputs.texture);
        final boolean staticTexture = texture != null && texture.getClass() == SimpleTexture.class;
        return faceCulling.select(source, inputs.textureId, staticTexture).template();
    }

    private boolean queueTemplate(TemplateBuffer template, CubeParams[] cubes, boolean cubesInsideTexture, float scale, TesrMaterial explicitMaterial,
        boolean afterGlint, Matrix4fc explicitModelView, int tint) {
        if (!active) {
            bail(BailReason.INACTIVE);
            return false;
        }
        finishEntityStream();
        final GLContextState ctx = GLStateManager.ctx();
        if (shaderPipeline != null && ctx.activeProgram != shaderPipeline.getActivePassProgramId()) {
            bail(BailReason.FOREIGN_PROGRAM);
            return false;
        }
        final TesrMaterial material = explicitMaterial != null ? explicitMaterial : EntityMaterials.fromCurrentState(ctx, unitTexIdentity(ctx));
        if (material == null) {
            bail(BailReason.MATERIAL);
            if (RenderCaptures.wants(CaptureEvidence.STATE)) {
                captureMaterialBail();
            }
            return false;
        }
        final ResourceLocation texture;
        if (explicitMaterial == EntityMaterials.OVERLAY || explicitMaterial == null && EntityMaterials.isOverlay(material)) {
            texture = null;
        } else {
            if (DeferredTextureBinding.modelTexture(ctx) != lastBoundGlId) {
                bail(BailReason.TEXTURE);
                return false;
            }
            texture = lastBoundLocation;
            if (texture == null) {
                bail(BailReason.TEXTURE);
                return false;
            }
        }
        if (template == null) {
            bail(BailReason.TEMPLATE);
            return false;
        }

        if (explicitMaterial != null) GLStateManager.requireExitDrawState(false);
        final Matrix4f texMatrix = texture != null && !unitTexIdentity(ctx) ? texMatrixScratch : null;
        final PassOverride pass = shaderPipeline != null ? PassOverride.capture() : PassOverride.NONE;
        final int glintSlot = material.special().isGlint() ? lastBoundGlintSlot : ShaderGlint.NO_TINT;
        final EntityRenderCommands.DrawInputs inputs = liveInputs(drawInputs, ctx, texture, lastBoundGlId, material, pass, glintSlot,
            DrawState.liveCull(ctx, material), DrawState.liveLit(ctx, material), DrawState.liveLightmap(ctx), afterGlint);
        final TemplateBuffer selected = selectedTemplate(template, inputs, texMatrix != null);
        if (selected.vertexCount == 0) return true;
        if (selected != template) {
            template = selected;
            cubes = null;
            cubesInsideTexture = false;
        }
        final boolean cubeAtlas = texMatrix == null && cubes != null && cubesInsideTexture && activeGroups.instancesAtlasCubes(material);
        final boolean templateAtlas = texMatrix == null && template.atlasUvCompatible && activeGroups.instancesAtlasTemplates(material);
        final EntityTextureAtlas.Slot atlasSlot = cubeAtlas || templateAtlas ? atlasSlotForQualified(material, lastBoundGlId, ctx) : null;
        if (atlasSlot != null && !cubeAtlas) cubes = null;
        final RenderLayer layer = layerFor(atlasSlot != null ? Objects.requireNonNull(atlasSlot.page).location : texture, inputs);
        // Entities nested inside a TESR (mob spawner, OpenBlocks trophy) run in the block entity pass but carry an entity id
        final int entityId = groupId(shaderPipeline != null, mode == Mode.ENTITIES || pass.isEntityPhase(), CapturedRenderingState.INSTANCE.getCurrentRenderedEntity(), CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity());
        final Color4 color = ctx.color;
        final int colorABGR = VertexTransform.mulColor(AngelicaBufferSource.packAbgr(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha()), tint);
        final int overlayABGR = currentOverlay(ctx);
        final long entityInfo = currentEntityInfo(CapturedRenderingState.INSTANCE.getCurrentRenderedItem());
        final int packedLight = GLSMConfig.packBrightness(ctx.lastBrightnessX, ctx.lastBrightnessY);
        final Matrix4fc modelView = explicitModelView != null ? explicitModelView : currentModelView(ctx);
        activeGroups.queueAndRecord(template, cubes, scale, layer, modelView, packedLight, colorABGR, overlayABGR, entityInfo,
            entityId, texMatrix, atlasSlot, cubesInsideTexture || template.atlasUvCompatible, inputs);
        parts++;
        return true;
    }

    /** Includes retained alpha snapshots and texture-dependent geometry in the model cache report. */
    public long statFaceCacheBytes() { return faceCulling.cachedBytes(); }

    /** Retires texture-dependent model variants when their source texture is deleted. */
    public void invalidateModelTexture(int texture) { faceCulling.invalidate(texture); }

    /** Counts faces removed from the currently registered texture variants. */
    public int statCulledFaces() { return faceCulling.culledFaces(); }

    public boolean queueTemplate(TemplateBuffer template, TesrMaterial material, boolean afterGlint) {
        invalidateModelSubmission();
        return queueTemplate(template, null, false, 1.0f, material, afterGlint);
    }

    /** Applies a per-instance tint while retaining the current light, texture and model-view inputs. */
    public boolean queueTemplate(TemplateBuffer template, TesrMaterial material, int colorABGR) {
        invalidateModelSubmission();
        return queueTemplate(template, null, false, 1, material, false, null, colorABGR);
    }

    private boolean queueTemplate(TemplateBuffer template, CubeParams[] cubes, boolean cubesInsideTexture, float scale, TesrMaterial explicitMaterial, boolean afterGlint) {
        return queueTemplate(template, cubes, cubesInsideTexture, scale, explicitMaterial, afterGlint, null);
    }

    private boolean queueTemplate(TemplateBuffer template, CubeParams[] cubes, boolean cubesInsideTexture, float scale, TesrMaterial explicitMaterial,
        boolean afterGlint, Matrix4fc explicitModelView) {
        return queueTemplate(template, cubes, cubesInsideTexture, scale, explicitMaterial, afterGlint, explicitModelView, -1);
    }

    private EntityTextureAtlas.Slot atlasSlotForQualified(TesrMaterial material, int textureId, GLContextState context) {
        if (!AngelicaConfig.enableEntityTextureAtlas()) return null;
        // Atlas cubes store only the remapped UV, while the inline glint samples the source texture space.
        if (context != null && CapturedRenderingState.INSTANCE.getInlineGlint() != GlintMode.NONE) return null;
        if (material.special() != TesrMaterial.SpecialRender.NONE || material.shader() != null
            || material.isUnfilteredAtlas() || EntityMaterials.isOverlay(material)) return null;
        final var textures = context != null ? context.textures : GLStateManager.getTextures();
        if (textures.getTexGenSStates(0).isEnabled() || textures.getTexGenTStates(0).isEnabled()
            || textures.getTexGenRStates(0).isEnabled() || textures.getTexGenQStates(0).isEnabled()) return null;
        return EntityTextureAtlas.INSTANCE.slotFor(textureId, shaderPipeline != null);
    }

    void replay(EntityRenderCommands.Model entry) {
        final RetainedTesrGroups.InstanceRange replayed = entry.glint != null ? entry.replayed : null;
        final TesrMaterial material = entry.inputs.material;
        // begin() may have recycled the shadow pass's atlas region.
        // A reused base upload must keep the original UVs for the glint texture.
        final boolean cubes = entry.source != null ? !entry.source.cubes.isEmpty() : entry.cubes != null;
        final boolean atlasAvailable = activeGroups.instancesAtlasTemplates(material)
            || cubes && activeGroups.instancesAtlasCubes(material);
        final EntityTextureAtlas.Slot slot = (replayed == null || !replayed.reuseUpload) && !entry.hasTextureMatrix
            && entry.cubesInsideTexture && atlasAvailable ? atlasSlotForQualified(material, entry.inputs.textureId, null) : null;
        final RenderLayer layer = replayLayer(entry, slot);
        final Matrix4f texMatrix = entry.hasTextureMatrix ? entry.textureMatrix : null;
        if (entry.source != null) {
            activeGroups.replayInstances(entry.source, entry.start, entry.end, layer, material, entry.entityId,
                replayTransform, texMatrix, slot, replayed);
            parts += entry.end - entry.start;
        } else {
            replayTransform.mul(entry.modelView, replayView);
            final EntityRenderCommands.Instance instance = entry.instance;
            activeGroups.queueReplay(instance.template, entry.cubes, entry.scale, layer, material, replayView,
                instance.light, instance.color, instance.overlay, instance.entityInfo, entry.entityId, texMatrix, slot, replayed);
            parts++;
        }
    }

    void beginReplay(Matrix4fc mainFromShadow) {
        finishEntityStream();
        invalidateModelSubmission();
        replayTransform = mainFromShadow;
        final PolygonState polygon = GLSMRasterizer.getPolygonState();
        replayOffsetEnabled = GLSMRasterizer.getPolygonOffsetFillState().isEnabled();
        replayOffsetFactor = polygon.getOffsetFactor();
        replayOffsetUnits = polygon.getOffsetUnits();
    }

    private RenderLayer replayLayer(EntityRenderCommands.Draw entry, EntityTextureAtlas.Slot slot) {
        final EntityRenderCommands.DrawInputs inputs = entry.inputs;
        final boolean enabled = inputs.inheritedOffsetEnable ? replayOffsetEnabled : inputs.offsetEnabled;
        final float factor = inputs.inheritedOffsetValues ? replayOffsetFactor : inputs.offsetFactor;
        final float units = inputs.inheritedOffsetValues ? replayOffsetUnits : inputs.offsetUnits;
        final boolean lit = inputs.inheritedLighting ? DrawState.liveLit(inputs.material) : inputs.lit;
        return layerFor(slot != null ? Objects.requireNonNull(slot.page).location : inputs.texture,
            inputs.material, inputs.pass, enabled, factor, units, inputs.glintSlot, inputs.cull, lit, inputs.lightmap, inputs.afterGlint);
    }

    /** Records projected shadows without binding their texture or applying their draw state. */
    public ShadowInstanceWriter beginEntityShadow(TextureManager textures) {
        if (!entitiesActive() || !GLStateManager.isMainThread() || shadow || DisplayListManager.isRecording()
            || DeferredDrawBatcher.isActive() || TessellatorManager.shouldInterceptBufferBuilderDraw()
            || !activeGroups.canInstanceShadows()) return null;
        RenderLayer layer = shadowInstanceLayer(textures);
        if (layer == null) return null;
        if (orderEntityEffect(layer)) {
            layer = shadowInstanceLayer(textures);
            if (layer == null) return null;
        }
        if (pendingEntityEffect == null) shadowBatches++;
        pendingEntityEffect = layer;
        final boolean project = AngelicaConfig.enableEntityBatching() && ActiniumRuntime.options().performance.enableGpuShadowProjection
            && EntityShadowInstancesRenderer.projectionAvailable()
            && (shaderPipeline == null || shaderPipeline.hasInstancedVariant(Instancing.PROJECTED_SHADOW));
        return activeGroups.beginShadowInstances(layer, currentModelView(), GLSMConfig.packedLastBrightness(),
            currentEntityInfo(CapturedRenderingState.INSTANCE.getCurrentRenderedItem()), currentOverlay(), project);
    }

    void replay(EntityRenderCommands.ModelGlint entry) {
        final RenderLayer layer = replayLayer(entry, null);
        for (EntityRenderCommands.Model base = entry.base; base != null; base = base.nextGlintBase) {
            final RetainedTesrGroups.InstanceRange range = base.replayed;
            if (glintBaseMissing(range)) continue;
            activeGroups.referenceGlintLayers(range.columns, range.run, range.start, range.end, layer, entry.inputs.material,
                VANILLA_GLINT_COLOR, GlintClock.firstArmorMatrix(), GlintClock.secondArmorMatrix());
            parts += range.end - range.start;
        }
    }

    void replay(EntityRenderCommands.ItemGlint entry) {
        final RetainedTesrGroups.InstanceRange base = entry.base.replayed;
        if (glintBaseMissing(base)) return;
        final RenderLayer layer = replayLayer(entry, null);
        base.columns.pose(base.end - 1, replayView);
        final EntityRenderCommands.Instance instance = entry.instance;
        activeGroups.queueGlintLayers(instance.template, layer, entry.inputs.material, replayView,
            instance.light, instance.color, instance.overlay, instance.entityInfo, ItemGlint.firstMatrix(), ItemGlint.secondMatrix());
        parts++;
    }

    private boolean glintBaseMissing(RetainedTesrGroups.InstanceRange base) {
        if (base.columns != null) return false;
        RenderCaptures.event(CaptureEvidence.STATE, "entity_glint_rejected",
            Map.of("reason", "base_not_instanced"), CaptureStackSite.DETECTION);
        return true;
    }

    void replay(EntityRenderCommands.Stream entry) {
        final RenderLayer layer = replayLayer(entry, null);
        orderEntityEffect(layer);
        pendingEntityEffect = layer;
        replayTransform.mul(entry.modelView, replayView);
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.pushEntityState();
        try {
            state.setCurrentEntityAndItem(entry.entity, entry.item);
            state.setInlineGlint(entry.glint);
            state.setCurrentBlockEntity(entry.blockEntity);
            state.setEntityOverlay(entry.red, entry.green, entry.blue, entry.alpha, entry.overlayUv);
            activeGroups.streamVertices(layer, entry.entityId, entry.vertices, entry.vertexCount, replayView);
        } finally {
            state.popEntityState();
        }
    }

    private enum TessellatorRoute { DRAW_NOW, DRAW_NOW_EXPECTED, QUEUE }

    public static int drawTessellator(ITessellatorData tess) {
        return drawTessellator(tess, tess instanceof BufferBuilder buffer ? buffer.getVertexFormat() : null);
    }

    /** The source format determines which attributes can survive conversion to the shared layout. */
    public static int drawTessellator(ITessellatorData tess, VertexFormat format) {
        switch (INSTANCE.routeTessellatorDraw(tess, format)) {
            case QUEUE -> {
                return consumeTessellator(tess);
            }
            case DRAW_NOW_EXPECTED -> {
                BatchStateGuard.beforeDraw();
                BatchEligibility.beginExpectedDraws(GLSMDraws.drawCalls);
                try {
                    return TessellatorStreamingDrawer.draw(tess);
                } finally {
                    BatchEligibility.endExpectedDraws(GLSMDraws.drawCalls);
                }
            }
            default -> {
                BatchStateGuard.beforeDraw();
                return TessellatorStreamingDrawer.draw(tess);
            }
        }
    }

    private static int consumeTessellator(ITessellatorData tess) {
        final int bytes = tess.getRawBufferIndex() * Integer.BYTES;
        tess.setDrawing(false);
        TessellatorEntityIds.onReset(tess);
        tess.angelica$reset();
        return bytes;
    }

    /** Transfers the vertices emitted by the vanilla shadow or fire renderer into the entity batch. */
    public boolean queueEntityEffect(ITessellatorData tess, ResourceLocation texture, boolean fire) {
        return queueEntityEffect(tess, texture, fire, null);
    }

    private EntityRenderCommands.DrawInputs tessellatorInputs(ResourceLocation texture, int textureId, TesrMaterial material) {
        GLStateManager.requireExitDrawState(false);
        final GLContextState ctx = GLStateManager.ctx();
        final PassOverride pass = shaderPipeline != null ? PassOverride.capture() : PassOverride.NONE;
        return liveInputs(drawInputs, ctx, texture, textureId, material, pass, ShaderGlint.NO_TINT, DrawState.liveCull(ctx, material),
            DrawState.liveLit(ctx, material), DrawState.liveLightmap(ctx), false);
    }

    /** Accounts for quads added through the reusable writer without constructing vertex data. */
    public void endEntityShadow(ShadowInstanceWriter writer, int first) {
        final int submitted = writer.size() - first;
        if (writer instanceof ProjectedShadowWriter projected && projected.projectsReceivers()) shadowReceivers += submitted;
        else shadowQuads += submitted;
    }

    private RenderLayer shadowInstanceLayer(TextureManager textures) {
        if (!GLSMDepthStencilAlpha.getDepthTest().isEnabled() || !unitTexIdentity() || !passProgramBound()
            || !BatchDrawDefaults.drawsToPassFramebuffer() || GLSMTextures.getActiveTextureUnit() != 0
            || GLSMRasterizer.getPolygonState().getOffsetClamp() != 0) return null;
        final ResourceLocation texture = VanillaEntityEffects.SHADOW_TEXTURE;
        final TesrMaterial material = VanillaEntityEffects.shadowMaterial();
        if (material == null) return null;
        final int textureId = shadowTexture(textures).getGlTextureId();
        return layerFor(texture, tessellatorInputs(texture, textureId, material));
    }

    private static ITextureObject shadowTexture(TextureManager textures) {
        ITextureObject texture = textures.getTexture(VanillaEntityEffects.SHADOW_TEXTURE);
        if (texture != null) return texture;
        final int callerTexture = GLSMTextures.getBoundTextureForServerState(0);
        final ResourceLocation callerLocation = callerTexture == lastBoundGlId ? lastBoundLocation : null;
        final int callerGlintSlot = callerTexture == lastBoundGlId ? lastBoundGlintSlot : ShaderGlint.NO_TINT;
        try {
            textures.loadTexture(VanillaEntityEffects.SHADOW_TEXTURE, new SimpleTexture(VanillaEntityEffects.SHADOW_TEXTURE));
            return textures.getTexture(VanillaEntityEffects.SHADOW_TEXTURE);
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, callerTexture);
            setBoundTexture(callerLocation, callerTexture, callerGlintSlot);
        }
    }

    public boolean queueEntityEffect(ITessellatorData tess, ResourceLocation texture, boolean fire, Entity entity) {
        final int vertexCount = tess.getVertexCount();
        if (!entitiesActive()) return rejectEntityEffect(fire, "entity_batch_inactive", entity, vertexCount);
        if (!GLStateManager.isMainThread()) return rejectEntityEffect(fire, "not_render_thread", entity, vertexCount);
        if (!fire && shadow) return rejectEntityEffect(fire, "shadow_pass", entity, vertexCount);
        if (DisplayListManager.isRecording()) return rejectEntityEffect(fire, "display_list_recording", entity, vertexCount);
        if (DeferredDrawBatcher.isActive()) return rejectEntityEffect(fire, "deferred_draw_active", entity, vertexCount);
        if (TessellatorManager.shouldInterceptBufferBuilderDraw()) return rejectEntityEffect(fire, "tessellator_interception", entity, vertexCount);
        RenderLayer layer = entityEffectLayer(tess, texture, fire, entity, "");
        if (layer == null) {
            if (vertexCount != 0 && pendingEntityEffect != null) flushEntityEffects();
            return false;
        }

        if (orderEntityEffect(layer)) {
            layer = entityEffectLayer(tess, texture, fire, entity, "after_flush_");
            if (layer == null) return false;
        }
        if (!fire) {
            shadowQuads += vertexCount / 4;
            if (pendingEntityEffect == null) shadowBatches++;
        }
        if (!shadow) pendingEntityEffect = layer;
        // The Iris flame ID is still active at the vanilla draw call, including in the shadow pass.
        final EntityRenderCommands.DrawInputs inputs = drawInputs;
        final int[] vertices = tess.getBorrowedRawBuffer();
        TessellatorStreamingDrawer.fillMissingAttributes(tess, vertices);
        activeGroups.streamAndRecord(layer, tessellatorGroupId(inputs.pass), vertices, vertexCount, currentModelView(), inputs);
        consumeTessellator(tess);
        return true;
    }

    private RenderLayer entityEffectLayer(ITessellatorData tess, ResourceLocation texture, boolean fire, Entity entity, String reasonPrefix) {
        final String tessellatorReason = tessellatorRejectReason(tess);
        if (tessellatorReason != null) return rejectEntityEffectLayer(fire, reasonPrefix + tessellatorReason, entity, tess.getVertexCount());
        if (!BatchDrawDefaults.drawsToPassFramebuffer()) return rejectEntityEffectLayer(fire, reasonPrefix + "not_pass_framebuffer", entity, tess.getVertexCount());
        if (GLSMTextures.getActiveTextureUnit() != 0) return rejectEntityEffectLayer(fire, reasonPrefix + "active_texture_unit", entity, tess.getVertexCount());
        if (GLSMRasterizer.getPolygonState().getOffsetClamp() != 0) return rejectEntityEffectLayer(fire, reasonPrefix + "polygon_offset_clamp", entity, tess.getVertexCount());
        final ITextureObject boundTexture = Minecraft.getMinecraft().getTextureManager().getTexture(texture);
        final int textureId = GLSMTextures.getBoundTextureForServerState(0);
        if (boundTexture == null) return rejectEntityEffectLayer(fire, reasonPrefix + "texture_object_missing", entity, tess.getVertexCount());
        if (boundTexture.getGlTextureId() != textureId) return rejectEntityEffectLayer(fire, reasonPrefix + "texture_binding_mismatch", entity, tess.getVertexCount());
        final TesrMaterial material = VanillaEntityEffects.material(fire);
        if (material == null) return rejectEntityEffectLayer(fire, reasonPrefix + "material_state", entity, tess.getVertexCount());

        final EntityRenderCommands.DrawInputs inputs = tessellatorInputs(texture, textureId, material);
        return layerFor(texture, inputs);
    }

    private RenderLayer rejectEntityEffectLayer(boolean fire, String reason, Entity entity, int vertexCount) {
        rejectEntityEffect(fire, reason, entity, vertexCount);
        return null;
    }

    private boolean rejectEntityEffect(boolean fire, String reason, Entity entity, int vertexCount) {
        if (fire) rejectEntityEffect(reason, entity, vertexCount);
        return false;
    }

    public enum Mode {
        ENTITIES, BLOCK_ENTITIES;

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final Mode[] VALUES = values();
    }

    private boolean orderEntityEffect(RenderLayer layer) {
        // The buffer source submits opaque layers before translucent layers.
        if (pendingEntityStream == null && (pendingEntityEffect == null || pendingEntityEffect == layer)) return false;
        flushEntityEffects();
        return true;
    }

    private void finishEntityStream() {
        if (pendingEntityStream != null) flushEntityEffects();
    }

    private void clearEntityStream() {
        pendingEntityStream = null;
        if (BatchStateGuard.framebufferDraw == ENTITY_STREAM_FLUSH) BatchStateGuard.framebufferDraw = null;
    }

    private void flushEntityEffects() {
        final long before = GLSMDraws.drawCalls;
        final int matrixMode = GLSMMatrices.getMatrixMode().getMode();
        DeferredTextureBinding.consumeNow();
        entityEffectCallerTexture.capture();
        BatchStateGuard.suspend();
        try {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            flushForStateChange();
        } finally {
            try {
                GLSMMatrices.glMatrixMode(matrixMode);
                entityEffectCallerTexture.apply();
            } finally {
                BatchStateGuard.resume();
                BatchEligibility.onBatchFlushed(GLSMDraws.drawCalls - before);
            }
        }
    }

    private TessellatorRoute routeTessellatorDraw(ITessellatorData tess, VertexFormat format) {
        if (!active || !GLStateManager.isMainThread() || !BatchEligibility.insideRenderer()) {
            return TessellatorRoute.DRAW_NOW;
        }
        if (mode == Mode.ENTITIES) return routeEntityGeometry(tess, format);
        if (!canStreamTessellator(tess)) return TessellatorRoute.DRAW_NOW;
        final TesrMaterial material = EntityMaterials.fromCurrentState(true);
        if (material == null || EntityMaterials.isOverlay(material)) return TessellatorRoute.DRAW_NOW;
        if (lastBoundLocation == null || GLSMTextures.getBoundTextureForServerState() != lastBoundGlId) return TessellatorRoute.DRAW_NOW;
        if (!BatchEligibility.batchingAllowed()) return TessellatorRoute.DRAW_NOW_EXPECTED;

        final EntityRenderCommands.DrawInputs inputs = tessellatorInputs(lastBoundLocation, lastBoundGlId, material);
        final RenderLayer layer = layerFor(lastBoundLocation, inputs);
        final int[] vertices = tess.getBorrowedRawBuffer();
        TessellatorStreamingDrawer.fillMissingAttributes(tess, vertices);
        activeGroups.streamVertices(layer, tessellatorGroupId(inputs.pass), vertices, tess.getVertexCount(), currentModelView());
        return TessellatorRoute.QUEUE;
    }

    private TessellatorRoute routeEntityGeometry(ITessellatorData tess, VertexFormat format) {
        if (format == DefaultVertexFormats.ITEM && shaderPipeline == null && DroppedItemInstancer.queueLitDraw(tess)) {
            return TessellatorRoute.QUEUE;
        }
        if (!EntityMaterials.supportsVertexFormat(format) || !tess.hasTexture() || DroppedItemInstancer.inItemScope()
            || BatchStateGuard.isSuspended() || DeferredDrawBatcher.isActive() || activeGroups.glintCapture != null) {
            return TessellatorRoute.DRAW_NOW;
        }
        RenderLayer layer = entityStreamLayer(tess);
        if (layer == null) return TessellatorRoute.DRAW_NOW;
        BatchEligibility.observeEntityGeometry();
        if (!BatchEligibility.batchingAllowed()) return TessellatorRoute.DRAW_NOW_EXPECTED;

        // Dynamic vertices precede retained models within a layer, and opaque segments sort by id.
        // Keep only one consecutive layer and id in the queue while drawing arbitrary geometry.
        int id = tessellatorGroupId(drawInputs.pass);
        if ((pendingEntityStream != layer || pendingEntityStreamId != id) && hasQueuedGeometry()) {
            flushEntityEffects();
            layer = entityStreamLayer(tess);
            if (layer == null) return TessellatorRoute.DRAW_NOW;
            id = tessellatorGroupId(drawInputs.pass);
        }
        final int[] vertices = tess.getBorrowedRawBuffer();
        TessellatorStreamingDrawer.fillMissingAttributes(tess, vertices);
        activeGroups.streamVertices(layer, id, vertices, tess.getVertexCount(), currentModelView());
        pendingEntityStream = layer;
        pendingEntityStreamId = id;
        BatchStateGuard.framebufferDraw = ENTITY_STREAM_FLUSH;
        return TessellatorRoute.QUEUE;
    }

    private RenderLayer entityStreamLayer(ITessellatorData tess) {
        if (!canStreamTessellator(tess) || GLSMTextures.getActiveTextureUnit() != 0
            || GLSMMatrices.getMatrixMode().getMode() != GL11.GL_MODELVIEW
            || GLSMRasterizer.getPolygonState().getOffsetClamp() != 0
            || lastBoundLocation == null || lastBoundGlId <= 0 || lastBoundGlintSlot != ShaderGlint.NO_TINT) return null;
        final GLContextState ctx = GLStateManager.ctx();
        if (DeferredTextureBinding.modelTexture(ctx) != lastBoundGlId || ctx.savedFilterTextureId == lastBoundGlId
            || (shaderPipeline == null && ctx.overlayA != 0)) return null;
        final TesrMaterial material = EntityMaterials.fromCurrentState(ctx, true);
        if (material == null || EntityMaterials.isOverlay(material) || !matchesEntityPass(material)) return null;
        final boolean lit = DrawState.liveLit(ctx, material);
        // Shader packs can read normals independently of the fixed-function lighting switches.
        final boolean normalize = shaderPipeline == null && ctx.normalizeState.isEnabled();
        final boolean usesNormals = lit || shaderPipeline != null;
        final boolean allowScale = !usesNormals || normalize || (shaderPipeline == null && ctx.rescaleNormalState.isEnabled());
        // A floating-point current normal can saturate or vanish when converted to signed bytes.
        if (!EntityMaterials.supportsTransform(ctx.modelViewMatrix, allowScale)
            || (usesNormals && (!normalize || !tess.hasNormals()) && !EntityMaterials.hasUnitNormals(tess))) return null;
        final ITextureObject texture = Minecraft.getMinecraft().getTextureManager().getTexture(lastBoundLocation);
        if (texture == null || (texture.getClass() != SimpleTexture.class && texture.getClass() != TextureMap.class)
            || texture.getGlTextureId() != lastBoundGlId) return null;
        return layerFor(lastBoundLocation, tessellatorInputs(lastBoundLocation, lastBoundGlId, material));
    }

    private boolean canStreamTessellator(ITessellatorData tess) {
        return tessellatorRejectReason(tess) == null;
    }

    private String tessellatorRejectReason(ITessellatorData tess) {
        final int count = tess.getVertexCount();
        if (!tess.isDrawing()) return "tessellator_not_drawing";
        if (tess.getDrawMode() != GL11.GL_QUADS) return "tessellator_draw_mode";
        if (count == 0 || (count & 3) != 0) return "tessellator_vertex_count";
        if (shaderPipeline != null && TessellatorEntityIds.hasIdChanges(tess)) return "tessellator_entity_ids";
        if (DisplayListManager.isRecording()) return "display_list_recording";
        if (!GLSMDepthStencilAlpha.getDepthTest().isEnabled()) return "depth_test_disabled";
        if (!unitTexIdentity()) return "texture_matrix_not_identity";
        if (!passProgramBound()) return "pass_program_not_bound";
        return null;
    }

    RenderLayer layerFor(ResourceLocation texture, TesrMaterial material, PassOverride pass, float offsetFactor, float offsetUnits, int glintSlot, int cullCode, boolean lit, boolean lightmap, boolean afterGlint) {
        final int last = recentLast;
        final RenderLayer lastHit = recentLayers[last];
        if (lastHit != null && recentKeys[last].matches(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint)) {
            return lastHit;
        }
        for (int i = 0; i < RECENT_LAYERS; i++) {
            final RenderLayer recent = recentLayers[i];
            if (recent == null) break;
            if (i != last && recentKeys[i].matches(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint)) {
                recentLast = i;
                return recent;
            }
        }
        RenderLayer layer = layers.get(scratchKey.set(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint));
        if (layer == null) {
            layer = RenderLayer.tesr(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint);
            layers.put(new LayerKey().set(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint), layer);
        }
        if (recentKeys[recentNext] == null) recentKeys[recentNext] = new LayerKey();
        recentKeys[recentNext].set(texture, material, pass, offsetFactor, offsetUnits, glintSlot, cullCode, lit, lightmap, afterGlint);
        recentLayers[recentNext] = layer;
        recentLast = recentNext;
        recentNext = (recentNext + 1) % RECENT_LAYERS;
        return layer;
    }

    private int tessellatorGroupId(PassOverride pass) {
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        return groupId(shaderPipeline != null, mode == Mode.ENTITIES || pass.isEntityPhase(),
            state.getCurrentRenderedEntity(), state.getCurrentRenderedBlockEntity());
    }

    private final BlendState bailBlend = new BlendState();
    private final AlphaState bailAlpha = new AlphaState();

    private void captureMaterialBail() {
        RenderCaptures.event(CaptureEvidence.STATE, "batch_material_rejected", () -> {
            final Class<?> cls = TesrAttribution.currentRenderable;
            final boolean textured = GLStateManager.getTextures().getTextureUnitStates(0).isEnabled();
            final BlendState blendState = GLSMBlend.getEffectiveBlendState(bailBlend);
            final AlphaState alphaState = GLSMDepthStencilAlpha.getEffectiveAlphaState(bailAlpha);
            Map<String, Object> data = new LinkedHashMap<>();
            if (cls != null) data.put("class", cls.getName());
            data.put("shadow", shadow);
            data.put("textured", textured);
            data.put("textureAnimated", textured && !unitTexIdentity());
            data.put("blend", GLSMBlend.isEffectiveBlendEnabled());
            data.put("srcRgb", blendState.getSrcRgb());
            data.put("dstRgb", blendState.getDstRgb());
            data.put("alphaTest", GLSMDepthStencilAlpha.isEffectiveAlphaTestEnabled());
            data.put("alphaFunc", alphaState.getFunction());
            data.put("alphaRef", alphaState.getReference());
            data.put("depthFunc", GLSMDepthStencilAlpha.getDepthState().getFunc());
            data.put("depthMask", GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled());
            return data;
        }, CaptureStackSite.DETECTION);
    }

    static int groupId(boolean piped, boolean entityPhase, int entityId, int blockEntityId) {
        if (!piped) return 0;
        return entityPhase ? entityId : blockEntityId;
    }

    private boolean unitTexIdentity() {
        return unitTexIdentity(GLStateManager.ctx());
    }

    private boolean unitTexIdentity(GLContextState ctx) {
        final int generation = ctx.texMatrixGeneration;
        if (!texCaptured || capturedTextureContext != ctx || generation != texGeneration) {
            capturedTextureContext = ctx;
            final Matrix4f unitMatrix = ctx.textures.getTextureUnitMatrix(0);
            texIdentity = MatrixHelper.isIdentity(unitMatrix);
            if (!texIdentity) texMatrixScratch.set(unitMatrix);
            texGeneration = generation;
            texCaptured = true;
        }
        return texIdentity;
    }

    private static boolean isDepthEqualDecalState() {
        return GLSMDepthStencilAlpha.getDepthState().getFunc() == GL11.GL_EQUAL && !GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled();
    }

    private PartTemplate templateFor(ModelRenderer part, float scale, ModelPartMeshBuilder builder) {
        PartTemplate entry = templates.get(part);
        if (entry == null || entry.scale != scale) {
            entry = capture(part, scale, entry, builder);
        }
        entry.lastUsedMs = lastSweepMs;
        return entry;
    }

    private PartTemplate capture(ModelRenderer part, float scale, PartTemplate reuse, ModelPartMeshBuilder builder) {
        final PartTemplate entry = reuse != null ? reuse : new PartTemplate();
        if (entry.template != null) retireGeometry(entry.template);
        if (entry.gpuGeometry != null) entry.gpuGeometry.retire();
        entry.gpuGeometry = null;
        entry.scale = scale;
        entry.template = null;
        entry.cubes = null;
        entry.cubesInsideTexture = false;
        entry.emptyVanillaPart = false;
        final List<ModelBox> boxes = part.cubeList;
        if (builder != null) {
            final DirectTessellator tess = captureBackend.beginCapture(DefaultVertexFormat.POSITION_TEXTURE_NORMAL);
            try {
                builder.angelica$buildPart(tess, part, scale);
            } finally {
                entry.template = captureBackend.endCaptureToTemplate();
            }
        } else if (boxes != null && !boxes.isEmpty()) {
            captureBackend.beginCapture(DefaultVertexFormat.POSITION_TEXTURE_NORMAL);
            try {
                final BufferBuilder buffer = Tessellator.getInstance().getBuffer();
                for (int i = 0, n = boxes.size(); i < n; i++) {
                    boxes.get(i).render(buffer, scale);
                }
            } finally {
                entry.template = captureBackend.endCaptureToTemplate();
            }
            captureCubes(entry, boxes);
        } else {
            entry.emptyVanillaPart = part.getClass() == ModelRenderer.class;
        }
        templates.put(part, entry);
        return entry;
    }

    private static void captureCubes(PartTemplate entry, List<ModelBox> boxes) {
        final int n = boxes.size();
        CubeParams[] cubes = null;
        for (int i = 0; i < n; i++) {
            if (!(boxes.get(i) instanceof ModelBoxData data)) return;
            final CubeParams params = data.angelica$cubeParams();
            if (params == null) return;
            if (cubes == null) cubes = new CubeParams[n];
            cubes[i] = params;
        }
        entry.cubes = cubes;
        entry.gpuGeometry = new GpuCubeGeometry(cubes);
        entry.cubesInsideTexture = CubeParams.allInsideTexture(cubes);
    }

    private RenderLayer layerFor(ResourceLocation texture, EntityRenderCommands.DrawInputs inputs) {
        return layerFor(texture, inputs.material, inputs.pass, inputs.offsetEnabled, inputs.offsetFactor, inputs.offsetUnits,
            inputs.glintSlot, inputs.cull, inputs.lit, inputs.lightmap, inputs.afterGlint);
    }

    private RenderLayer layerFor(ResourceLocation texture, TesrMaterial material, PassOverride pass, boolean offsetEnabled, float offsetFactor, float offsetUnits, int glintSlot, int cullCode, boolean lit, boolean lightmap, boolean afterGlint) {
        return layerFor(texture, material, pass, offsetEnabled ? offsetFactor : 0, offsetEnabled ? offsetUnits : 0, glintSlot, cullCode, lit, lightmap, afterGlint);
    }

    void endProjectedShadowFrame() {
        for (RetainedTesrGroups group : allGroups) group.endProjectedShadowFrame();
    }

    public void clear() {
        invalidateModelSubmission();
        if (AngelicaConfig.entityShadowReplayEnabled()) EntityShadowReplay.clear();
        pendingEntityEffect = null;
        clearEntityHooks();
        for (RetainedTesrGroups group : allGroups) group.clear();
        faceCulling.clear();
        for (PartTemplate entry : templates.values()) {
            if (entry.gpuGeometry != null) entry.gpuGeometry.retire();
        }
        templates.clear();
        entitySource.discard();
        bufferSource.discard();
        bufferSource.freeBuffers();
        entitySource.freeBuffers();
        activeGroups = groups;
        activeSource = bufferSource;
        entityTranslucentsHeld = false;
        active = false;
        shaderPipeline = null;
        layers.clear();
        geometryMaterials.clear();
        geometryTarget.clear();
        scratchKey.set(null, null, null, 0.0f, 0.0f, ShaderGlint.NO_TINT, DrawState.DISABLED, false, false, false);
        Arrays.fill(recentLayers, null);
        recentNext = 0;
        recentLast = 0;
        lastBoundLocation = null;
    }

    private void sweepTemplates(long now) {
        if (templates.isEmpty()) return;
        final ObjectIterator<PartTemplate> it = templates.values().iterator();
        while (it.hasNext()) {
            final PartTemplate entry = it.next();
            if (now - entry.lastUsedMs > AngelicaTesrMeshCache.LRU_TIMEOUT_MS) {
                if (entry.template != null) retireGeometry(entry.template);
                if (entry.gpuGeometry != null) entry.gpuGeometry.retire();
                it.remove();
            }
        }
    }

    void retireGpuRegion(EntityTextureAtlas.Slot region) {
        for (PartTemplate entry : templates.values()) {
            if (entry.gpuGeometry != null) entry.gpuGeometry.retireRegion(region);
        }
    }

    void forgetGpuGeometries() {
        for (PartTemplate entry : templates.values()) {
            if (entry.gpuGeometry != null) entry.gpuGeometry.forget();
        }
    }

    /** Holds draw inputs and both UV routes for one main-model or layer invocation. */
    private static final class ModelSubmission implements ModelDrawInputsInvalidator {
        final EntityRenderCommands.DrawInputs inputs = new EntityRenderCommands.DrawInputs();
        final RetainedTesrGroups.ModelTarget plain = new RetainedTesrGroups.ModelTarget();
        final RetainedTesrGroups.ModelTarget atlas = new RetainedTesrGroups.ModelTarget();
        final Matrix4f textureMatrix = new Matrix4f();
        GLContextState context;
        RetainedTesrGroups groups;
        EntityTextureAtlas.Slot atlasSlot;
        BailReason rejection;
        boolean ready, earlyRejection, shadowDecal, hasTextureMatrix, atlasResolved;
        boolean atlasCapabilitiesReady, atlasCubes, atlasTemplates;
        boolean cullModelFaces, staticModelTexture;
        boolean submitting, clearPending;
        int light, color, overlay, id;
        long entityInfo;

        void detach() {
            if (context != null && context.modelDrawInputsInvalidator == this) context.modelDrawInputsInvalidator = null;
            ModelDrawInputs.unwatch(this);
        }

        void register() {
            context.modelDrawInputsInvalidator = this;
            ModelDrawInputs.watch(this);
        }

        @Override
        public void invalidateModelDrawInputs() {
            if (context == null) return;
            detach();
            ready = false;
            if (submitting) {
                clearPending = true;
            } else {
                clear();
            }
        }

        void clear() {
            context = null;
            groups = null;
            atlasSlot = null;
            rejection = null;
            inputs.clear();
            plain.clear();
            atlas.clear();
            ready = false;
            earlyRejection = false;
            shadowDecal = false;
            hasTextureMatrix = false;
            atlasResolved = false;
            atlasCapabilitiesReady = false;
            clearPending = false;
        }
    }

    public String getDebugString() {
        final String line = String.format("Parts: %d grp, inst %d, live %d", sumGroups(RetainedTesrGroups::groupCount), parts - lastParts, liveFallbacks - lastLiveFallbacks);
        lastParts = parts;
        lastLiveFallbacks = liveFallbacks;
        return line;
    }
}
