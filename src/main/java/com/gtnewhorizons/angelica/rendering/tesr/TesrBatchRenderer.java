package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizon.gtnhlib.client.renderer.MatrixHelper;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrShader;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.glsm.states.PolygonState;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.batchedentityrendering.impl.SegmentedBufferBuilder;
import net.coderbot.batchedentityrendering.impl.TransparencyType;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.FixedFunctionWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;


public final class TesrBatchRenderer {

    public static final TesrBatchRenderer INSTANCE = new TesrBatchRenderer();

    public static final int PASS_MAIN_0 = 0;
    public static final int PASS_MAIN_1 = 1;
    public static final int PASS_SHADOW = 2;
    private static final int PASS_COUNT = 3;

    private static final long SWEEP_INTERVAL_MS = 5_000L;

    private static final ProfilePoint Z_TESR_OPAQUE = new ProfilePoint("tesrOpaque");
    private static final ProfilePoint Z_TESR_BATCH = new ProfilePoint("tesrBatch");
    private static final ProfilePoint Z_TESR_DEFERRED = new ProfilePoint("tesrDeferred");

    private final AngelicaBufferSource bufferSource = new AngelicaBufferSource();
    private final RetainedTesrGroups[] retained = new RetainedTesrGroups[PASS_COUNT];
    final InstanceRing instanceRing = new InstanceRing();
    final InstancedTemplateRenderer instancedRenderer = new InstancedTemplateRenderer(instanceRing);
    private SoftwareVertexTransforms softwareTransforms;
    private boolean softwareTransformsChecked;
    private final ObjectArrayList<TemplateBuffer> retiredSoftwareTemplates = new ObjectArrayList<>();
    private int activePass = -1;
    private long scopeCounter;
    private long currentScope;
    private boolean immediateScope;
    private int scopeDepth;
    private long lastSweepMs;
    private boolean deferredFlushPending;
    private RetainedTesrGroups pendingDeferredHook;

    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f passBase = new Matrix4f();
    private double passCamX, passCamY, passCamZ;
    private InstancedTemplateRenderer passInstanced;
    private final Matrix4f identity = new Matrix4f();
    private final Vector3f scratchVec = new Vector3f();

    private TesrBatchRenderer() {
        for (int i = 0; i < PASS_COUNT; i++) {
            retained[i] = new RetainedTesrGroups(bufferSource);
        }
    }

    public void beginScope() {
        if (scopeDepth++ == 0) currentScope = ++scopeCounter;
    }

    public void endScope() {
        if (--scopeDepth == 0) {
            currentScope = 0;
            immediateScope = false;
        }
    }

    /** @return the id of the innermost open scope, or {@code 0} when none is open */
    long currentScope() {
        return currentScope;
    }

    public void beginPass(int passKey, Matrix4f baseMV, double camX, double camY, double camZ) {
        BatchStateFallback.install();
        immediateScope = false;
        if (deferredFlushPending) {
            discardDeferred();
        }
        activePass = passKey;
        bufferSource.capturePassLighting();
        BatchDrawDefaults.capturePassFramebuffer();
        final DeferredWorldRenderingPipeline deferred = deferredPipeline();
        if (deferred != null && AngelicaConfig.enableEntityBatching()) {
            // Links are done before any batch opens; creating one while vertices are queued would
            // leave the batch bound to a program other than the one it recorded.
            deferred.compileInstancedVariants();
        }
        passBase.set(baseMV);
        passCamX = camX;
        passCamY = camY;
        passCamZ = camZ;
        passInstanced = instancedCapable() ? instancedRenderer : null;
        retained[passKey].beginPass(baseMV, camX, camY, camZ, passInstanced, deferred);
        if (passKey == PASS_MAIN_0) {
            instancedRenderer.releaseRetired();
            final long now = System.currentTimeMillis();
            if (now - lastSweepMs >= SWEEP_INTERVAL_MS) {
                lastSweepMs = now;
                for (int i = 0; i < PASS_COUNT; i++) {
                    retained[i].sweep(now);
                }
                instancedRenderer.sweep(now);
            }
        }
    }

    public InstanceRing instanceRing() {
        return instanceRing;
    }

    /** Retires per-frame inputs after the last entity and block entity draws. */
    public void endFrame() {
        instancedRenderer.endFrame();
        for (RetainedTesrGroups group : retained) group.endProjectedShadowFrame();
        ModelPartBatcher.INSTANCE.endProjectedShadowFrame();
        if (softwareTransforms != null) softwareTransforms.endFrame();
        releaseRetiredSoftwareTemplates();
    }

    /** Selects compute only for the exact software output layout supported by the backend. */
    public SoftwareVertexTransforms softwareTransforms(VertexFormat format) {
        if (format != SegmentedBufferBuilder.FORMAT || !AngelicaConfig.gpuModelDataEnabled()) return null;
        final ImmediateExtendedAttribHandler extended = GLSMHooks.immediateExtendedHandler;
        if (extended != null && extended.wantsExtended()) return null;
        if (!softwareTransformsChecked) {
            softwareTransformsChecked = true;
            softwareTransforms = BackendManager.RENDER_BACKEND.createSoftwareVertexTransforms();
        }
        return softwareTransforms;
    }

    /** Adds an immutable template, or dynamic source data when the static pool is full. */
    public static void addSoftwareTemplate(SoftwareVertexTransforms transforms, TemplateBuffer template,
                                            Matrix4fc pose, int color, int light, Matrix4fc texture) {
        addSoftwareTemplate(transforms, template, template.softwareSource(transforms), pose, color, light, texture);
    }

    /** Uses the source handle already resolved while selecting this workload. */
    public static void addSoftwareTemplate(SoftwareVertexTransforms transforms, TemplateBuffer template, int source,
                                            Matrix4fc pose, int color, int light, Matrix4fc texture) {
        if (source != 0) transforms.addStatic(source, pose, color, light, texture, true);
        else transforms.addDynamic(template.data, 0, template.vertexCount, pose, color, light, texture, true);
    }

    /** Delays source invalidation until commands recorded during this frame have been consumed. */
    public void retireSoftwareTemplate(TemplateBuffer template) {
        if (softwareTransforms != null) retiredSoftwareTemplates.add(template);
    }

    private void releaseRetiredSoftwareTemplates() {
        for (int i = 0, count = retiredSoftwareTemplates.size(); i < count; i++) {
            retiredSoftwareTemplates.get(i).retireSoftwareSource();
        }
        retiredSoftwareTemplates.clear();
    }

    /** Defers stale geometry index removal until all draws of this frame have been encoded. */
    public void invalidateGpuCubeDescriptors() {
        instancedRenderer.invalidateGpuCubeDescriptors();
    }

    static boolean instancedCapable() {
        if (!ShaderManager.getInstance().isEnabled()) return false;
        if (!Iris.enabled) return true;
        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline == null || pipeline instanceof FixedFunctionWorldRenderingPipeline) return true;
        return pipeline instanceof DeferredWorldRenderingPipeline deferred && deferred.supportsInstancing(Instancing.TEMPLATE);
    }

    public static DeferredWorldRenderingPipeline deferredPipeline() {
        if (!Iris.enabled) return null;
        return Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline deferred
            ? deferred : null;
    }

    void discardDeferred() {
        activePass = -1;
        immediateScope = false;
        deferredFlushPending = false;
        pendingDeferredHook = null;
        bufferSource.discard();
    }

    public void clearRetained() {
        discardDeferred();
        for (int i = 0; i < PASS_COUNT; i++) {
            retained[i].clear();
        }
        instancedRenderer.clear();
        instanceRing.delete();
        immediateMesh.delete();
        immediateView.clear();
        immediateScratch = null;
        bufferSource.freeBuffers();
        layers.clear();
        lastLayerTexture = null;
        lastLayerMaterial = null;
        lastLayerPass = null;
        lastLayerCull = DrawState.DISABLED;
        lastLayerLit = false;
        lastLayer = null;
        lastImmediateTexture = null;
        lastImmediateMaterial = null;
        lastImmediateCull = DrawState.DISABLED;
        lastImmediateLit = false;
        lastImmediateLayer = null;
        AngelicaTesrMeshCache.INSTANCE.clear();
        releaseRetiredSoftwareTemplates();
        if (softwareTransforms != null) softwareTransforms.destroy();
        softwareTransforms = null;
        softwareTransformsChecked = false;
    }

    public boolean hasActivePass() {
        return activePass >= 0;
    }

    public boolean hasPendingGeometry() {
        return activePass >= 0 || deferredFlushPending;
    }

    boolean hasQueuedGeometry() {
        return hasPendingGeometry() && bufferSource.hasPendingLayers();
    }

    boolean hasQueuedShadowGeometry() {
        return activePass == PASS_SHADOW && hasQueuedGeometry();
    }

    void retire(TemplateBuffer template) {
        instancedRenderer.retire(template);
        retireSoftwareTemplate(template);
    }

    public void queue(TemplateBuffer template, ResourceLocation texture, TesrMaterial material) {
        if (template.vertexCount == 0) return;
        final boolean replaying = DepthEcho.replaying();
        if (replaying && !canReplay(material)) return;
        modelView.set(GLSMMatrices.getModelViewMatrix());
        final int packedLight = currentPackedLight(material);
        final int colorABGR = resolveColor(material);
        final boolean collecting = activePass >= 0 && !replaying && !immediateScope;
        if (collecting && canRetainMesh(material)) {
            final boolean offset = GLSMEnable.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
            final PolygonState polygon = GLSMRasterizer.getPolygonState();
            final PassOverride pass = PassOverride.capture();
            final int cullCode = DrawState.liveCull(material);
            final boolean lit = DrawState.liveLit(material);
            final RenderLayer layer = layerFor(texture, material, pass,
                offset ? polygon.getOffsetFactor() : 0.0f, offset ? polygon.getOffsetUnits() : 0.0f, cullCode, lit, DrawState.liveLightmap());
            final int blockEntityId = pass.isEntityPhase()
                ? CapturedRenderingState.INSTANCE.getCurrentRenderedEntity()
                : CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity();
            final long entityInfo = InstancedAttribs.packEntityInfo(CapturedRenderingState.INSTANCE.getCurrentRenderedEntity(), CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity(), CapturedRenderingState.INSTANCE.getCurrentRenderedItem());
            retained[activePass].queue(currentScope, template, layer, material, modelView, packedLight, colorABGR,
                AngelicaBufferSource.packEntityColor(CapturedRenderingState.INSTANCE.getCurrentEntityColor()), entityInfo, blockEntityId, captureTextureMatrix());
        } else {
            if (collecting && (hasQueuedGeometry() || ModelPartBatcher.INSTANCE.hasQueuedGeometry())) {
                BatchStateGuard.beforeChange();
            }
            drawImmediate(template, texture, material, packedLight, colorABGR);
        }
    }

    private boolean canRetainMesh(TesrMaterial material) {
        if (activePass == PASS_SHADOW) return true;
        if (GLStateManager.isForeignDraw()) return false;
        final DeferredWorldRenderingPipeline pipeline = deferredPipeline();
        if (pipeline == null ? !BatchDrawDefaults.drawsToPassFramebuffer() : !pipeline.isActivePassFramebufferBound()) {
            return false;
        }
        if (material.shader() == null && GLSMPrograms.getActiveProgram() != (pipeline == null ? 0 : pipeline.getActivePassProgramId())) {
            return false;
        }
        return !DrawState.liveLit(material) || bufferSource.matchesPassLighting(GLStateManager.ctx());
    }

    static boolean canReplay(TesrMaterial material) {
        if (material == TesrMaterial.CURRENT_STATE) return true;
        return material.transparency() != TesrMaterial.Transparency.OPAQUE
            && material.transparency() != TesrMaterial.Transparency.GLINT && !material.special().isGlint()
            && !material.isDepthEqual() && !material.isDepthOnly();
    }

    private static Matrix4f captureTextureMatrix() {
        final Matrix4f texMatrix = GLStateManager.getTextures().getTextureUnitMatrix(0);
        return MatrixHelper.isIdentity(texMatrix) ? null : texMatrix;
    }

    static final class LayerKey {
        ResourceLocation texture;
        TesrMaterial.Transparency transparency;
        TesrMaterial.AlphaBlend alphaBlend;
        boolean noCull;
        boolean unlit;
        boolean noDepthWrite;
        boolean depthOnly;
        float cutoutAlpha;
        boolean depthEqual;
        TesrMaterial.SpecialRender special;
        TesrShader shader;
        boolean noPass;
        PassOverride pass;
        float offsetFactor;
        float offsetUnits;
        int cull;
        boolean lit;
        boolean lightmap;

        LayerKey set(ResourceLocation texture, TesrMaterial.Transparency transparency, TesrMaterial.AlphaBlend alphaBlend,
                     boolean noCull, boolean unlit, boolean noDepthWrite, boolean depthOnly, float cutoutAlpha,
                     boolean depthEqual, TesrMaterial.SpecialRender special, TesrShader shader, boolean noPass,
                     PassOverride pass, float offsetFactor, float offsetUnits, int cull, boolean lit, boolean lightmap) {
            this.texture = texture;
            this.transparency = transparency;
            this.alphaBlend = alphaBlend;
            this.noCull = noCull;
            this.unlit = unlit;
            this.noDepthWrite = noDepthWrite;
            this.depthOnly = depthOnly;
            this.cutoutAlpha = cutoutAlpha;
            this.depthEqual = depthEqual;
            this.special = special;
            this.shader = shader;
            this.noPass = noPass;
            this.pass = pass;
            this.offsetFactor = offsetFactor;
            this.offsetUnits = offsetUnits;
            this.cull = cull;
            this.lit = lit;
            this.lightmap = lightmap;
            return this;
        }

        LayerKey copy() {
            return new LayerKey().set(texture, transparency, alphaBlend, noCull, unlit, noDepthWrite, depthOnly,
                cutoutAlpha, depthEqual, special, shader, noPass, pass, offsetFactor, offsetUnits, cull, lit, lightmap);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof LayerKey other)) return false;
            return Objects.equals(texture, other.texture) && transparency == other.transparency && alphaBlend == other.alphaBlend
                && noCull == other.noCull && unlit == other.unlit && noDepthWrite == other.noDepthWrite
                && depthOnly == other.depthOnly
                && Float.floatToIntBits(cutoutAlpha) == Float.floatToIntBits(other.cutoutAlpha)
                && depthEqual == other.depthEqual && special == other.special && shader == other.shader && noPass == other.noPass
                && pass == other.pass
                && Float.floatToIntBits(offsetFactor) == Float.floatToIntBits(other.offsetFactor)
                && Float.floatToIntBits(offsetUnits) == Float.floatToIntBits(other.offsetUnits)
                && cull == other.cull && lit == other.lit && lightmap == other.lightmap;
        }

        @Override
        public int hashCode() {
            int h = Objects.hashCode(texture);
            h = h * 31 + Objects.hashCode(transparency);
            h = h * 31 + Objects.hashCode(alphaBlend);
            h = h * 31 + (noCull ? 1 : 0);
            h = h * 31 + (unlit ? 1 : 0);
            h = h * 31 + (noDepthWrite ? 1 : 0);
            h = h * 31 + (depthOnly ? 1 : 0);
            h = h * 31 + Float.floatToIntBits(cutoutAlpha);
            h = h * 31 + (depthEqual ? 1 : 0);
            h = h * 31 + Objects.hashCode(special);
            h = h * 31 + System.identityHashCode(shader);
            h = h * 31 + (noPass ? 1 : 0);
            h = h * 31 + System.identityHashCode(pass);
            h = h * 31 + Float.floatToIntBits(offsetFactor);
            h = h * 31 + Float.floatToIntBits(offsetUnits);
            h = h * 31 + cull;
            h = h * 31 + (lit ? 1 : 0);
            h = h * 31 + (lightmap ? 1 : 0);
            return h;
        }
    }

    private final Object2ObjectOpenHashMap<LayerKey, RenderLayer> layers = new Object2ObjectOpenHashMap<>();
    private final LayerKey scratchKey = new LayerKey();
    private ResourceLocation lastLayerTexture;
    private TesrMaterial lastLayerMaterial;
    private PassOverride lastLayerPass;
    private float lastLayerOffsetFactor;
    private float lastLayerOffsetUnits;
    private int lastLayerCull;
    private boolean lastLayerLit;
    private boolean lastLayerLightmap;
    private RenderLayer lastLayer;
    private ResourceLocation lastImmediateTexture;
    private TesrMaterial lastImmediateMaterial;
    private int lastImmediateCull;
    private boolean lastImmediateLit;
    private boolean lastImmediateLightmap;
    private RenderLayer lastImmediateLayer;

    private RenderLayer layerFor(ResourceLocation texture, TesrMaterial material, PassOverride pass, float offsetFactor, float offsetUnits, int cullCode, boolean lit, boolean lightmap) {
        if (texture == lastLayerTexture && material == lastLayerMaterial && pass == lastLayerPass
            && offsetFactor == lastLayerOffsetFactor && offsetUnits == lastLayerOffsetUnits && cullCode == lastLayerCull && lit == lastLayerLit
            && lightmap == lastLayerLightmap) {
            return lastLayer;
        }
        final RenderLayer layer = layerLookup(texture, material, false, pass, offsetFactor, offsetUnits, cullCode, lit, lightmap);
        lastLayerTexture = texture;
        lastLayerMaterial = material;
        lastLayerPass = pass;
        lastLayerOffsetFactor = offsetFactor;
        lastLayerOffsetUnits = offsetUnits;
        lastLayerCull = cullCode;
        lastLayerLit = lit;
        lastLayerLightmap = lightmap;
        lastLayer = layer;
        return layer;
    }

    private RenderLayer noPassLayerFor(ResourceLocation texture, TesrMaterial material) {
        final int cullCode = DrawState.liveCull(material);
        final boolean lit = DrawState.liveLit(material);
        final boolean lightmap = DrawState.liveLightmap();
        if (texture == lastImmediateTexture && material == lastImmediateMaterial && cullCode == lastImmediateCull && lit == lastImmediateLit
            && lightmap == lastImmediateLightmap) {
            return lastImmediateLayer;
        }
        final RenderLayer layer = layerLookup(texture, material, true, PassOverride.NONE, 0.0f, 0.0f, cullCode, lit, lightmap);
        lastImmediateTexture = texture;
        lastImmediateMaterial = material;
        lastImmediateCull = cullCode;
        lastImmediateLit = lit;
        lastImmediateLightmap = lightmap;
        lastImmediateLayer = layer;
        return layer;
    }

    private RenderLayer layerLookup(ResourceLocation texture, TesrMaterial material, boolean noPass, PassOverride pass, float offsetFactor, float offsetUnits, int cullCode, boolean lit, boolean lightmap) {
        final LayerKey key = scratchKey.set(texture, material.transparency(), material.alphaBlend(), material.isNoCull(),
            material.isUnlit(), material.isNoDepthWrite(), material.isDepthOnly(), material.cutoutAlpha(), material.isDepthEqual(),
            material.special(), material.shader(), noPass, pass, offsetFactor, offsetUnits, cullCode, lit, lightmap);
        RenderLayer layer = layers.get(key);
        if (layer == null) {
            layer = noPass ? RenderLayer.tesrNoPass(texture, material, cullCode, lit, lightmap) : RenderLayer.tesr(texture, material, pass, offsetFactor, offsetUnits, ShaderGlint.NO_TINT, cullCode, lit, lightmap);
            layers.put(key.copy(), layer);
        }
        return layer;
    }

    private static int currentPackedLight(TesrMaterial material) {
        if (material.hasLightmap()) {
            return GLSMConfig.packBrightness(material.lightmapX(), material.lightmapY());
        }
        return GLSMConfig.packedLastBrightness();
    }

    private static int resolveColor(TesrMaterial material) {
        if (material.hasColor()) {
            return AngelicaBufferSource.packAbgr(material.colorRed(), material.colorGreen(), material.colorBlue(), material.colorAlpha());
        }
        final Color4 color = GLSMCurrentAttribs.getColor();
        return AngelicaBufferSource.packAbgr(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
    }

    public void flush() {
        BatchStateGuard.suspend();
        try {
            flushNow();
        } finally {
            BatchStateGuard.resume();
        }
    }

    void markImmediateScope() {
        // A nested cached mesh shares the tile's live state until its outer scope exits.
        if (scopeDepth != 0 && activePass >= 0 && activePass != PASS_SHADOW) immediateScope = true;
    }

    void flushForStateChange() {
        if (activePass >= 0) {
            if (activePass == PASS_SHADOW) {
                flushAndContinue();
                return;
            }
            final RetainedTesrGroups hook = retained[activePass];
            bufferSource.endBatch(hook);
            continueSegment(hook);
            return;
        }
        if (!deferredFlushPending) return;
        final RetainedTesrGroups hook = pendingDeferredHook;
        deferredFlushPending = false;
        pendingDeferredHook = null;
        bufferSource.endBatch(hook);
    }

    void drawOpaque() {
        if (activePass < 0) return;
        try {
            bufferSource.endBatchWithType(TransparencyType.OPAQUE, retained[activePass]);
        } finally {
            bufferSource.pauseBatch();
        }
    }

    boolean beginPeel() {
        if (activePass < 0 || !bufferSource.hasPendingLayers()) return false;
        bufferSource.openDrawState();
        return true;
    }

    void drawPeeled(boolean replay) {
        retained[activePass].setPeelReplay(!replay, replay);
        bufferSource.drawPending(retained[activePass]);
    }

    void endPeel() {
        if (activePass < 0) return;
        try {
            retained[activePass].setPeelReplay(false, false);
        } finally {
            bufferSource.discard();
        }
    }

    void flushAndContinue() {
        if (activePass < 0 || !hasQueuedGeometry()) return;
        final RetainedTesrGroups hook = retained[activePass];
        bufferSource.endBatchWithType(TransparencyType.OPAQUE, hook);
        bufferSource.endBatch(hook);
        continueSegment(hook);
    }

    void discardShadowSegment() {
        if (activePass != PASS_SHADOW) return;
        try {
            bufferSource.discard();
        } finally {
            continueSegment(retained[activePass]);
        }
    }

    private void continueSegment(RetainedTesrGroups hook) {
        hook.continuePass(passBase, passCamX, passCamY, passCamZ, passInstanced, deferredPipeline());
    }

    private void flushNow() {
        final RetainedTesrGroups hook = activePass >= 0 ? retained[activePass] : null;
        long tesrOpaqueToken = RenderProfiling.beginCpu(Z_TESR_OPAQUE);
        try {
            bufferSource.endBatchWithType(TransparencyType.OPAQUE, hook);
        } finally {
            RenderProfiling.endCpu(tesrOpaqueToken);
        }
        if (activePass == PASS_MAIN_0 && deferredPipeline() != null) {
            bufferSource.pauseBatch();
            pendingDeferredHook = hook;
            deferredFlushPending = true;
            activePass = -1;
            return;
        }
        long tesrBatchToken = RenderProfiling.beginCpu(Z_TESR_BATCH);
        try {
            bufferSource.endBatch(hook);
        } finally {
            RenderProfiling.endCpu(tesrBatchToken);
        }
        activePass = -1;
    }

    public void flushAfterDeferred() {
        BatchStateGuard.suspend();
        try {
            flushAfterDeferredNow();
        } finally {
            BatchStateGuard.resume();
        }
    }

    private void flushAfterDeferredNow() {
        if (!deferredFlushPending) return;
        deferredFlushPending = false;
        final RetainedTesrGroups hook = pendingDeferredHook;
        pendingDeferredHook = null;
        long tesrDeferredToken = RenderProfiling.beginCpu(Z_TESR_DEFERRED);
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
                boolean blockEntitiesBegun = false;
                if (wrap) {
                    GbufferPrograms.beginBlockEntities();
                    blockEntitiesBegun = true;
                }
                try {
                    bufferSource.endBatch(hook);
                    AngelicaBufferSource.rebindPass();
                        } finally {
                    if (blockEntitiesBegun) GbufferPrograms.endBlockEntities();
                    entityRenderer.disableLightmap();
                }
            } finally {
                GLSMAttribStack.popStateTo(deferredDepth);
            }
        } finally {
            RenderProfiling.endCpu(tesrDeferredToken);
        }
    }

    private long lastRebakes, lastRetainedDraws, lastStreamed, lastInstInstances;
    private long lastSummaryNanos;

    public String getDebugSummaryLine() {
        long rebakes = 0, retainedDraws = 0, streamed = 0, instInstances = 0, retainedBytes = 0;
        int groupCount = 0, streamingCount = 0;
        for (int i = 0; i < PASS_COUNT; i++) {
            final RetainedTesrGroups r = retained[i];
            rebakes += r.rebakes;
            retainedDraws += r.retainedDraws;
            streamed += r.streamedInstances;
            instInstances += r.instancedInstances;
            retainedBytes += r.retainedBytes();
            groupCount += r.groupCount();
            streamingCount += r.streamingGroupCount();
        }
        final long now = System.nanoTime();
        final long elapsed = now - lastSummaryNanos;
        final String line = String.format("TESR: %d grp (%d strm), reb %d/s, drw %d/s, inst %d/s, stream %d/s, mem %.1fMB",
            groupCount, streamingCount,
            perSecond(rebakes - lastRebakes, elapsed),
            perSecond(retainedDraws - lastRetainedDraws, elapsed),
            perSecond(instInstances - lastInstInstances, elapsed),
            perSecond(streamed - lastStreamed, elapsed),
            (retainedBytes + bufferSource.allocatedBytes() + instancedRenderer.meshBytes()) / 1048576.0);
        lastSummaryNanos = now;
        lastRebakes = rebakes;
        lastRetainedDraws = retainedDraws;
        lastStreamed = streamed;
        lastInstInstances = instInstances;
        return line;
    }

    private static long perSecond(long delta, long elapsedNanos) {
        return elapsedNanos <= 0 ? 0 : delta * 1_000_000_000L / elapsedNanos;
    }

    public List<String> getDebugDetailStrings() {
        long retainedBytes = 0;
        for (int i = 0; i < PASS_COUNT; i++) {
            retainedBytes += retained[i].retainedBytes();
        }
        final String mem = String.format("TESR mem: ret %.1fMB, seg %.1fMB, tmpl %d/%.1fMB, cache %d",
            retainedBytes / 1048576.0, bufferSource.allocatedBytes() / 1048576.0,
            instancedRenderer.meshCount(), instancedRenderer.meshBytes() / 1048576.0,
            AngelicaTesrMeshCache.INSTANCE.size());
        final String attribution = rebakeAttributionLine();
        return attribution == null ? Arrays.asList(mem) : Arrays.asList(mem, attribution);
    }

    private final ObjectArrayList<RetainedTesrGroups.Group> rebakers = new ObjectArrayList<>();

    private String rebakeAttributionLine() {
        rebakers.clear();
        for (int i = 0; i < PASS_COUNT; i++) {
            retained[i].collectRebakers(rebakers);
        }
        if (rebakers.isEmpty()) return null;
        rebakers.sort((a, b) -> Integer.compare(b.rebakesWindow, a.rebakesWindow));
        final StringBuilder sb = new StringBuilder("TESR reb:");
        final int shown = Math.min(3, rebakers.size());
        for (int i = 0; i < shown; i++) {
            final RetainedTesrGroups.Group group = rebakers.get(i);
            if (i > 0) sb.append(',');
            sb.append(' ').append(group.rebakesWindow).append("x ").append(RetainedTesrGroups.attribution(group)).append(' ').append(group.builtVertexCount).append('v');
        }
        if (rebakers.size() > shown) {
            sb.append(" +").append(rebakers.size() - shown);
        }
        for (int i = 0, n = rebakers.size(); i < n; i++) {
            rebakers.get(i).rebakesWindow = 0;
        }
        rebakers.clear();
        return sb.toString();
    }

    public long statRebakes() { return sumStat(0); }
    public long statRetainedDraws() { return sumStat(1); }
    public long statInstancedDraws() { return sumStat(2); }
    public long statInstancedInstances() { return sumStat(3); }
    public long statStreamedInstances() { return sumStat(4); }
    public long statVolatilePromotions() { return sumStat(5); }

    private long sumStat(int which) {
        long v = 0;
        for (int i = 0; i < PASS_COUNT; i++) {
            final RetainedTesrGroups r = retained[i];
            v += switch (which) {
                case 0 -> r.rebakes;
                case 1 -> r.retainedDraws;
                case 2 -> r.instancedDraws;
                case 3 -> r.instancedInstances;
                case 4 -> r.streamedInstances;
                default -> r.streamPromotions;
            };
        }
        return v;
    }

    public long statRetainedBytes() {
        long v = 0;
        for (int i = 0; i < PASS_COUNT; i++) {
            v += retained[i].retainedBytes();
        }
        return v;
    }

    public long statBufferSourceBytes() {
        return bufferSource.allocatedBytes() + (softwareTransforms == null ? 0 : softwareTransforms.allocatedBytes());
    }

    /** Counts vertices processed by the optional GPU software path. */
    public long statGpuSoftwareVertices() {
        return softwareTransforms == null ? 0 : softwareTransforms.transformedVertices();
    }

    /** Counts completed software-vertex GPU preparation batches. */
    public long statGpuSoftwareBatches() {
        return softwareTransforms == null ? 0 : softwareTransforms.preparedBatches();
    }

    private final MeshBuffer immediateMesh = new MeshBuffer();
    private ByteBuffer immediateScratch;
    private final NumericBuffer immediateView = NumericKernels.buffer();

    private void drawImmediate(TemplateBuffer template, ResourceLocation texture, TesrMaterial material, int packedLight, int colorABGR) {
        final int vertexCount = template.vertexCount;
        if (vertexCount == 0) return;
        final VertexFormat format = SegmentedBufferBuilder.FORMAT;
        final RenderLayer layer = noPassLayerFor(texture, material);
        final int d = GLSMAttribStack.pushState(StateSet.BATCH);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            boolean layerStarted = false;
            Throwable failure = null;
            try {
                layer.startDrawing();
                layerStarted = true;
                BatchStateGuard.beforeDraw();
                final SoftwareVertexTransforms transforms = softwareTransforms(format);
                final int tiles = (vertexCount + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
                int source = 0;
                boolean gpu = false;
                if (transforms != null && transforms.prefersCompute(vertexCount, 1, 0, tiles)) {
                    source = template.softwareSource(transforms);
                    gpu = transforms.prefersCompute(vertexCount, 1, source == 0 ? vertexCount : 0, tiles);
                }
                if (gpu) {
                    transforms.begin(vertexCount, 1);
                    addSoftwareTemplate(transforms, template, source, identity, colorABGR, packedLight, null);
                    transforms.prepare();
                    immediateMesh.borrowGpu(format, template.drawMode, transforms.bufferId(), transforms.outputOffset(), vertexCount);
                } else {
                    final int bytes = format.getVertexSize() * vertexCount;
                    immediateScratch = MeshBuffer.ensureCapacity(immediateScratch, bytes, false);
                    immediateScratch.clear();
                    immediateView.bind(immediateScratch);
                    immediateScratch.position(VertexTransform.writeInstance(immediateView, 0, format, template,
                        identity, scratchVec, colorABGR, packedLight, null));
                    immediateScratch.flip();
                    immediateMesh.upload(format, template.drawMode, immediateScratch, vertexCount);
                }
                immediateMesh.render();
            } catch (Throwable t) {
                failure = t;
            } finally {
                if (layerStarted) {
                    try {
                        layer.endDrawing();
                    } catch (Throwable cleanup) {
                        failure = RenderFailures.suppress(failure, cleanup);
                    }
                }
            }
            if (failure != null) RenderFailures.rethrow(failure);
        } finally {
            GLSMAttribStack.popStateTo(d);
        }
    }
}
