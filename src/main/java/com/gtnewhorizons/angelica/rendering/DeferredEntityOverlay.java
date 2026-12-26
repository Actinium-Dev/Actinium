package com.gtnewhorizons.angelica.rendering;

import com.dhj.actinium.mixinterface.features.iris.LivingEntityLayerAccess;
import com.dhj.actinium.shadows.ShadowRenderingState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBrackets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.EntityIdHelper;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.layers.LayerCreeperCharge;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.entity.layers.LayerWitherAura;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.boss.EntityWither;
import net.minecraft.entity.monster.EntityCreeper;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * Defers registered overlay layers while retaining their renderer state for replay.
 */
public final class DeferredEntityOverlay {

    /** Decides whether one layer of one entity is worth deferring. */
    @FunctionalInterface
    public interface LayerPredicate {
        boolean shouldDefer(EntityLivingBase entity);
    }

    private static final int INITIAL_CAPACITY = 4;

    private static final LayerRule CREEPER_CHARGE = new LayerRule(LayerCreeperCharge.class,
        entity -> entity instanceof EntityCreeper creeper && creeper.getPowered(), true);
    private static final LayerRule WITHER_AURA = new LayerRule(LayerWitherAura.class,
        entity -> entity instanceof EntityWither wither && wither.isArmored(), true);
    private static final ObjectArrayList<DeferredEntry> deferred = new ObjectArrayList<>(INITIAL_CAPACITY);
    private static final List<DeferredEntry> pool = new ObjectArrayList<>(INITIAL_CAPACITY);

    private static final FloatBuffer MATRIX_BUF = BufferUtils.createFloatBuffer(16);
    private static final Matrix4f REPLAY_MATRIX = new Matrix4f();
    private static final Matrix4f RECORDED_MATRIX = new Matrix4f();

    private static boolean replaying;
    private static volatile LayerRules extensions;

    private DeferredEntityOverlay() {
    }

    /** Registers one deferred layer type. Subclasses of the registered type are deferred as well. */
    public static synchronized void register(Class<? extends LayerRenderer<?>> layerType, LayerPredicate predicate) {
        extensions = new LayerRules(extensions, new LayerRule(layerType, predicate, false));
    }

    /** Whether the given layer type is registered, so its layers may be deferred. */
    public static boolean isRegistered(Class<?> layerType) {
        return ruleFor(layerType) != null;
    }

    /**
     * Whether the given layer has to be deferred to the flush.
     *
     * <p>The shadow pass and the outline pass keep the layer inline; layers that are not registered,
     * and entities the registered predicate rejects, take vanilla's inline path.</p>
     */
    public static boolean canDefer(LayerRenderer<?> layer, EntityLivingBase entity, boolean outlineActive) {
        if (replaying || outlineActive) return false;
        if (ShadowRenderingState.areShadowsCurrentlyBeingRendered()) return false;
        return matches(layer, entity);
    }

    /** What the caller of {@link #beginLayer} has to do with the layer call. */
    public enum LayerAction {
        /** Run the layer inline; its model draws stay part of the shadow-pass record. */
        RUN,
        /** Run the layer inline, but keep only its overlay command in the record. */
        RUN_SUPPRESSED,
        /** The layer was captured for the flush; skip the call now. */
        SKIP
    }

    /**
     * Decides what happens to one layer call made by {@code renderLayers}.
     *
     * <p>The shadow map needs an eligible layer drawn inline, but the main view will not run the
     * renderer when the entity's draws replay, so the layer is recorded there and queued for the
     * flush instead. The model parts that inline call submits are dropped from the record, otherwise
     * the replay would draw them and the flushed overlay on top of them.</p>
     */
    public static LayerAction beginLayer(LivingEntityLayerAccess renderer, LayerRenderer<?> layer,
                                         EntityLivingBase entity, float limbSwing, float limbSwingAmount,
                                         float partialTicks, float ageInTicks, float netHeadYaw, float headPitch,
                                         float scale) {
        final boolean outlineActive = renderer.actinium$isRenderOutline();
        if (replaying || outlineActive) return LayerAction.RUN;
        final LayerRule rule = ruleFor(layer.getClass());
        if (rule == null) return LayerAction.RUN;
        if (!rule.predicate.shouldDefer(entity)) {
            return rule.skipInactive && layer.getClass() == rule.layerType ? LayerAction.SKIP : LayerAction.RUN;
        }

        if (ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
            if (EntityShadowReplay.isRecording()) {
                final DeferredEntry recorded = captureShadowOverlay(renderer, layer,
                    entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
                EntityShadowReplay.recordDeferredOverlay(recorded);
                recycle(recorded);
            }
            EntityShadowReplay.beginOverlayOnlyRecording();
            return LayerAction.RUN_SUPPRESSED;
        }

        final DeferredEntry entry = capture(renderer, layer, entity, limbSwing,
            limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
        entry.pass = PassOverride.capture();
        deferred.add(entry);
        return LayerAction.SKIP;
    }

    /** Closes the window a {@link LayerAction#RUN_SUPPRESSED} call opened, after the layer returns. */
    public static void endLayer() {
        EntityShadowReplay.endOverlayOnlyRecording();
    }

    /**
     * Captures one eligible layer for the shadow-pass record.
     *
     * <p>The caller has already established that the layer is deferred and that the shadow pass is
     * drawing it inline; the record outlives this entry, which the caller recycles right after
     * {@code EntityShadowReplay} copied it.</p>
     */
    public static DeferredEntry captureShadowOverlay(LivingEntityLayerAccess renderer, LayerRenderer<?> layer,
                                                     EntityLivingBase entity, float limbSwing, float limbSwingAmount,
                                                     float partialTicks, float ageInTicks, float netHeadYaw,
                                                     float headPitch, float scale) {
        return capture(renderer, layer, entity, limbSwing, limbSwingAmount,
            partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
    }

    /**
     * Queues an overlay recorded in the shadow pass for the main-view flush.
     *
     * <p>The recorded matrix is the shadow view's, so it is composed with the transform that maps
     * the shadow view onto the main view. The gbuffer pass is taken from the main view at queue
     * time, which is where the layer would have run had the entity not been replayed.</p>
     */
    public static void queueReplay(DeferredEntry recorded, Matrix4fc mainFromShadow) {
        final DeferredEntry entry = acquire();
        entry.copyFrom(recorded);
        // Same order as the model replay: the shadow-to-main transform is applied on the left.
        RECORDED_MATRIX.set(recorded.matrix);
        REPLAY_MATRIX.set(mainFromShadow).mul(RECORDED_MATRIX).get(entry.matrix);
        entry.pass = PassOverride.capture();
        deferred.add(entry);
    }

    /** Whether a replay is in progress. Layers must not defer their own replay. */
    public static boolean isReplaying() {
        return replaying;
    }

    /**
     * Drops every entry captured so far. Called at the start of Forge render pass 0, so an entry
     * from an aborted frame cannot reach the next one.
     */
    public static void clear() {
        recycle();
        replaying = false;
    }

    /** Replays every captured layer. Called once per render pass, before that pass's block entities. */
    public static void renderAll() {
        if (deferred.isEmpty()) return;

        final int count = deferred.size();
        try {
            final Object[] deferredArray = deferred.elements();
            for (int i = 0; i < count; i++) {
                replay((DeferredEntry) deferredArray[i]);
            }
        } finally {
            recycle();
        }
    }

    static void replay(DeferredEntry entry) {
        final EntityLivingBase entity = entry.entity;
        final ModelBase mainModel = entry.mainModel;

        // StateSet.BATCH does not carry the current colour, and the layers recolour themselves
        // without restoring it, so the colour is saved and put back explicitly.
        final var color = GLSMCurrentAttribs.getColor();
        final float colorRed = color.getRed();
        final float colorGreen = color.getGreen();
        final float colorBlue = color.getBlue();
        final float colorAlpha = color.getAlpha();
        final float savedSwingProgress = mainModel.swingProgress;
        final boolean savedIsRiding = mainModel.isRiding;
        final boolean savedIsChild = mainModel.isChild;

        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();

        boolean statePushed = false;
        int stateDepth = 0;
        boolean passApplied = false;
        boolean brightnessSet = false;
        boolean entityPushed = false;
        Throwable failure = null;
        replaying = true;
        GLSMConfig.forceDepthMaskOff = true;
        try {
            stateDepth = GLSMAttribStack.pushState(StateSet.BATCH);
            statePushed = true;

            MATRIX_BUF.clear();
            MATRIX_BUF.put(entry.matrix);
            MATRIX_BUF.flip();
            GLSMMatrices.glLoadMatrix(MATRIX_BUF);
            GLSMCurrentAttribs.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, entry.lightmapX, entry.lightmapY);

            entry.pass.apply();
            passApplied = true;
            CapturedRenderingState.INSTANCE.pushCurrentEntityAndItem();
            entityPushed = true;
            CapturedRenderingState.INSTANCE.setCurrentEntity(EntityIdHelper.getEntityId(entity));

            final GbufferPrograms.EntityPhase phase = GbufferPrograms.enterEntityPhase();
            try {
                mainModel.swingProgress = entry.swingProgress;
                mainModel.isRiding = entry.isRiding;
                mainModel.isChild = entry.isChild;

                brightnessSet = entry.applyBrightness();
                GLSMEnable.glDisable(GL11.GL_CULL_FACE);
                GLSMDepthStencilAlpha.glDepthMask(false);
                invokeLayer(entry.layer, entity, entry);
            } finally {
                if (brightnessSet) failure = restoreBrightness(failure, entry);
                failure = run(failure, phase::close);
                if (entityPushed) failure = run(failure, () -> CapturedRenderingState.INSTANCE.popCurrentEntityAndItem());
            }
        } catch (Throwable bodyFailure) {
            failure = RenderFailures.suppress(failure, bodyFailure);
        } finally {
            if (passApplied) failure = run(failure, entry.pass::clear);
            replaying = false;
            // The depth lock has to be off before the write state is restored, otherwise the restore
            // would be forced back to false as well.
            GLSMConfig.forceDepthMaskOff = false;
            failure = run(failure, () -> restoreColor(colorRed, colorGreen, colorBlue, colorAlpha));
            failure = run(failure, () -> restoreModel(mainModel, savedSwingProgress, savedIsRiding, savedIsChild));
            if (statePushed) {
                final int depth = stateDepth;
                failure = run(failure, () -> GLSMAttribStack.popStateTo(depth));
            }
            failure = run(failure, GLSMMatrices::glPopMatrix);
            RenderFailures.rethrowWrapped(failure);
        }
    }

    private static Throwable restoreBrightness(Throwable failure, DeferredEntry entry) {
        try {
            entry.restoreBrightness();
        } catch (Throwable cleanupFailure) {
            return RenderFailures.suppress(failure, cleanupFailure);
        }
        return failure;
    }

    private static void restoreColor(float red, float green, float blue, float alpha) {
        GLSMCurrentAttribs.glColor4f(red, green, blue, alpha);
    }

    private static void restoreModel(ModelBase model, float swingProgress, boolean isRiding, boolean isChild) {
        model.swingProgress = swingProgress;
        model.isRiding = isRiding;
        model.isChild = isChild;
    }

    /** Runs one cleanup step, keeping the first failure and attaching later ones to it. */
    private static Throwable run(Throwable failure, Runnable step) {
        try {
            step.run();
        } catch (Throwable cleanupFailure) {
            return RenderFailures.suppress(failure, cleanupFailure);
        }
        return failure;
    }

    private static void invokeLayer(LayerRenderer<?> layer, EntityLivingBase entity, DeferredEntry entry) {
        TesrBrackets.renderLayer(layer, entity, entry.limbSwing, entry.limbSwingAmount, entry.partialTicks,
            entry.ageInTicks, entry.netHeadYaw, entry.headPitch, entry.scale);
    }

    private static boolean matches(LayerRenderer<?> layer, EntityLivingBase entity) {
        final LayerRule rule = ruleFor(layer.getClass());
        return rule != null && rule.predicate.shouldDefer(entity);
    }

    private static LayerRule ruleFor(Class<?> layerType) {
        if (LayerCreeperCharge.class.isAssignableFrom(layerType)) return CREEPER_CHARGE;
        if (LayerWitherAura.class.isAssignableFrom(layerType)) return WITHER_AURA;
        final LayerRules custom = extensions;
        return custom == null ? null : custom.get(layerType);
    }

    /** Each registration publishes a fresh cache, including for misses inherited from an earlier rule set. */
    private static final class LayerRules extends ClassValue<LayerRule> {
        private final LayerRule[] rules;

        LayerRules(LayerRules previous, LayerRule added) {
            final int size = previous == null ? 0 : previous.rules.length;
            rules = new LayerRule[size + 1];
            if (previous != null) System.arraycopy(previous.rules, 0, rules, 0, size);
            rules[size] = added;
        }

        @Override
        protected LayerRule computeValue(Class<?> type) {
            for (LayerRule rule : rules) {
                if (rule.layerType.isAssignableFrom(type)) return rule;
            }
            return null;
        }
    }

    private static DeferredEntry capture(LivingEntityLayerAccess renderer, LayerRenderer<?> layer,
                                         EntityLivingBase entity, float limbSwing, float limbSwingAmount,
                                         float partialTicks, float ageInTicks, float netHeadYaw, float headPitch,
                                         float scale) {
        final DeferredEntry entry = acquire();
        final ModelBase mainModel = renderer.actinium$getMainModel();
        entry.renderer = renderer;
        entry.mainModel = mainModel;
        entry.layer = layer;
        entry.entity = entity;
        entry.limbSwing = limbSwing;
        entry.limbSwingAmount = limbSwingAmount;
        entry.partialTicks = partialTicks;
        entry.ageInTicks = ageInTicks;
        entry.netHeadYaw = netHeadYaw;
        entry.headPitch = headPitch;
        entry.scale = scale;
        entry.swingProgress = mainModel.swingProgress;
        entry.isRiding = mainModel.isRiding;
        entry.isChild = mainModel.isChild;
        entry.lightmapX = GLStateManager.getLastBrightnessX();
        entry.lightmapY = GLStateManager.getLastBrightnessY();
        GLSMMatrices.getModelViewMatrix().get(entry.matrix);
        return entry;
    }

    private static DeferredEntry acquire() {
        final int size = pool.size();
        if (size > 0) {
            return pool.remove(size - 1);
        }
        return new DeferredEntry();
    }

    private static void recycle(DeferredEntry entry) {
        entry.clear();
        pool.add(entry);
    }

    private static void recycle() {
        final var deferredSize = deferred.size();
        final Object[] deferredArray = deferred.elements();
        for (int i = 0; i < deferredSize; i++) {
            recycle((DeferredEntry) deferredArray[i]);
        }
        deferred.clear();
    }

    private static final class LayerRule {
        final Class<? extends LayerRenderer<?>> layerType;
        final LayerPredicate predicate;
        final boolean skipInactive;

        LayerRule(Class<? extends LayerRenderer<?>> layerType, LayerPredicate predicate, boolean skipInactive) {
            this.layerType = layerType;
            this.predicate = predicate;
            this.skipInactive = skipInactive;
        }
    }

    /**
     * One captured layer call: the layer, the entity, its anim state, and what the replay needs from
     * the renderer that made the call - the model whose state it saves and the brightness helpers it
     * applies around the layer.
     */
    public static final class DeferredEntry {
        final float[] matrix = new float[16];
        ModelBase mainModel;
        LivingEntityLayerAccess renderer;
        LayerRenderer<?> layer;
        EntityLivingBase entity;
        PassOverride pass;
        float limbSwing;
        float limbSwingAmount;
        float partialTicks;
        float ageInTicks;
        float netHeadYaw;
        float headPitch;
        float scale;
        float swingProgress;
        boolean isRiding;
        boolean isChild;
        float lightmapX;
        float lightmapY;

        private boolean applyBrightness() {
            return renderer.actinium$setBrightness(entity, partialTicks, layer.shouldCombineTextures());
        }

        private void restoreBrightness() {
            renderer.actinium$unsetBrightness();
        }

        /** Copies every field, including the matrix, so a record can outlive the capture it came from. */
        public void copyFrom(DeferredEntry source) {
            mainModel = source.mainModel;
            renderer = source.renderer;
            layer = source.layer;
            entity = source.entity;
            pass = source.pass;
            limbSwing = source.limbSwing;
            limbSwingAmount = source.limbSwingAmount;
            partialTicks = source.partialTicks;
            ageInTicks = source.ageInTicks;
            netHeadYaw = source.netHeadYaw;
            headPitch = source.headPitch;
            scale = source.scale;
            swingProgress = source.swingProgress;
            isRiding = source.isRiding;
            isChild = source.isChild;
            lightmapX = source.lightmapX;
            lightmapY = source.lightmapY;
            System.arraycopy(source.matrix, 0, matrix, 0, matrix.length);
        }

        /** Drops the fields so a pooled entry cannot keep a renderer, layer or entity alive. */
        public void clear() {
            mainModel = null;
            renderer = null;
            layer = null;
            entity = null;
            pass = null;
            swingProgress = 0.0F;
            isRiding = false;
            isChild = false;
        }
    }
}
