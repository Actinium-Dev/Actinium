package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.FragmentKey;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;

import java.util.Arrays;

/** Reuses captured instance records across armor and item glint material passes. */
public final class GlintCapture {
    private static final class Range {
        RetainedTesrGroups.Group group;
        RetainedTesrGroups.InstanceColumns columns;
        RetainedTesrGroups.TexRun source;
        int start, end, instances;
    }

    private final ObjectArrayList<Range> ranges = new ObjectArrayList<>();
    private final Matrix4f parent = new Matrix4f();
    private final long[] fragment = new long[4], scratch = new long[4];
    private final BlendState blend = new BlendState(), scratchBlend = new BlendState();
    private boolean blendEnabled, depthMask;
    private int depthFunc;
    private int used, texture, color, light, overlay, fragmentLength;
    private long draws;
    private long pass;
    private RetainedTesrGroups owner;
    private boolean valid;
    private boolean base;
    private boolean trusted;
    private boolean poseRestored;
    private int restoredGeneration;
    private boolean uniformLight;
    private int replayStart = -1, replayEnd = -1;

    public void reset() {
        if (owner != null && owner.glintCapture == this) {
            ModelPartBatcher.INSTANCE.invalidateModelSubmission();
            owner.glintCapture = null;
        }
        final Object[] rangesArray = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray[i];
            range.group = null;
            range.columns = null;
            range.source = null;
        }
        used = 0;
        valid = false;
        owner = null;
        base = false;
        trusted = false;
        poseRestored = false;
        replayStart = replayEnd = -1;
    }

    boolean begin(RetainedTesrGroups groups) {
        if (!open(groups)) return false;
        parent.set(GLSMMatrices.getModelViewMatrix());
        texture = GLSMTextures.getBoundTextureForServerState();
        color = currentColor();
        light = GLSMConfig.packedLastBrightness();
        fragmentLength = FragmentKey.packFromState(fragment);
        GLSMBlend.getEffectiveBlendState(blend);
        blendEnabled = GLSMBlend.isEffectiveBlendEnabled();
        depthMask = GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled();
        depthFunc = GLSMDepthStencilAlpha.getDepthState().getFunc();
        return true;
    }

    /**
     * Base passes are only copied under the same parent pose. Light and overlay are recorded so the glint can draw the base instances in place when every part still carries them.
     */
    boolean beginBase(RetainedTesrGroups groups, int overlay) {
        if (!open(groups)) return false;
        parent.set(GLSMMatrices.getModelViewMatrix());
        light = GLSMConfig.packedLastBrightness();
        this.overlay = overlay;
        allowBase();
        return true;
    }

    void beginShadowReplay() {
        final boolean keptUpload = keepsBaseUpload();
        replayStart = EntityShadowReplay.splitCommands();
        if (keptUpload != keepsBaseUpload()) ModelPartBatcher.INSTANCE.invalidateModelSubmission();
    }

    /** For records queued without running model or mod code; the caller replays before any GL state changes. */
    boolean beginTrusted(RetainedTesrGroups groups) {
        if (!open(groups)) return false;
        trusted = true;
        return true;
    }

    private boolean open(RetainedTesrGroups groups) {
        if (groups.glintCapture != null) return false;
        reset();
        owner = groups;
        pass = groups.captureVersion();
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        groups.glintCapture = this;
        draws = GLSMDraws.drawCalls;
        valid = true;
        uniformLight = true;
        return true;
    }

    void invalidate() {
        if (keepsBaseUpload()) ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        valid = false;
    }

    void allowBase() {
        final boolean keptUpload = keepsBaseUpload();
        base = true;
        if (keptUpload != keepsBaseUpload()) ModelPartBatcher.INSTANCE.invalidateModelSubmission();
    }
    boolean capturesBase() { return base && valid; }
    boolean keepsBaseUpload() { return capturesBase() && replayStart < 0; }

    void record(RetainedTesrGroups.Group group, RetainedTesrGroups.InstanceColumns columns, RetainedTesrGroups.TexRun source, int start, int end, int instances) {
        if (!valid) return;
        if (!base && group.material != EntityMaterials.GLINT && group.material != EntityMaterials.ITEM_GLINT) {
            invalidate();
            return;
        }
        Range range = used > 0 ? ranges.get(used - 1) : null;
        if (range == null || range.group != group || range.columns != columns || range.source != source || range.end != start) {
            if (used == ranges.size()) ranges.add(new Range());
            range = ranges.get(used++);
            range.group = group;
            range.columns = columns;
            range.source = source;
            range.start = start;
            range.instances = 0;
        }
        range.end = end;
        range.instances += instances;
        if (base && uniformLight) {
            final var columnsLightsArray = columns.lights.elements();
            final var columnsOverlaysArray = columns.overlays.elements();
            for (int i = start; i < end; i++) {
                if (columnsLightsArray[i] != light || columnsOverlaysArray[i] != overlay) {
                    uniformLight = false;
                    break;
                }
            }
        }
    }

    public void end() {
        close(false);
    }

    public void endWithRestoredPose() {
        close(true);
    }

    private void close(boolean poseRestored) {
        if (owner == null || owner.glintCapture != this) return;
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        owner.glintCapture = null;
        valid &= GLSMDraws.drawCalls == draws && used > 0;
        this.poseRestored = poseRestored;
        restoredGeneration = GLSMMatrices.getMvGeneration();
        if (replayStart >= 0) replayEnd = EntityShadowReplay.splitCommands();
    }

    private boolean sameParentPose() {
        return poseRestored && restoredGeneration == GLSMMatrices.getMvGeneration() || parent.equals(GLSMMatrices.getModelViewMatrix());
    }

    boolean replay(RetainedTesrGroups groups) {
        return replay(groups, GLStateManager.getTextures().getTextureUnitMatrix(0));
    }

    boolean replay(RetainedTesrGroups groups, Matrix4f textureMatrix) {
        if (base || !valid || owner != groups || pass != groups.captureVersion() || groups.glintCapture != null || GLSMDraws.drawCalls != draws) return false;
        if (!trusted && (blendEnabled != GLSMBlend.isEffectiveBlendEnabled() || depthMask != GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled() || depthFunc != GLSMDepthStencilAlpha.getDepthState().getFunc()
            || !blend.sameAs(GLSMBlend.getEffectiveBlendState(scratchBlend)) || !sameParentPose() || texture != GLSMTextures.getBoundTextureForServerState() || color != currentColor() || light != GLSMConfig.packedLastBrightness()
            || fragmentLength != FragmentKey.packFromState(scratch) || !Arrays.equals(fragment, 0, fragmentLength, scratch, 0, fragmentLength))) return false;
        final Object[] rangesArray = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray[i];
            if (!groups.captureStillValid(range.group)) return false;
        }
        final Object[] rangesArray2 = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray2[i];
            groups.replayRange(range.group, range.columns, range.source, range.start, range.end, range.instances, textureMatrix);
        }
        invalidate();
        return true;
    }

    boolean copyBase(ModelPartBatcher batcher, RetainedTesrGroups groups) {
        if (!baseStillValid(groups) || EntityMaterials.fromCurrentState(false) != EntityMaterials.GLINT || !batcher.prepareArmorGlint()) return false;
        final boolean inPlace = sameLightAndOverlay(batcher.currentOverlay());
        final Object[] rangesArray = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray[i];
            batcher.copyArmorGlint(range.columns, range.start, range.end, inPlace);
        }
        invalidate();
        return true;
    }

    boolean queueBothLayers(ModelPartBatcher batcher, RetainedTesrGroups groups, ResourceLocation glintTexture) {
        if (!baseStillValid(groups) || !sameLightAndOverlay(batcher.currentOverlay()) || !batcher.prepareSkippedArmorGlint(glintTexture)) return false;
        queueLayers(batcher);
        return true;
    }

    boolean recordBothLayers(ModelPartBatcher batcher, RetainedTesrGroups groups, ResourceLocation glintTexture) {
        if (!baseStillValid(groups) || !sameLightAndOverlay(batcher.currentOverlay())
            || !batcher.recordArmorGlint(replayStart, replayEnd, glintTexture)) return false;
        invalidate();
        return true;
    }

    void queueLayers(ModelPartBatcher batcher) {
        final Object[] rangesArray = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray[i];
            batcher.queueArmorGlintLayers(range.columns, range.source, range.start, range.end);
        }
        invalidate();
    }

    private boolean baseStillValid(RetainedTesrGroups groups) {
        if (!valid || !base || owner != groups || pass != groups.captureVersion() || !groups.canCopyInstances(EntityMaterials.GLINT) || !sameParentPose()) return false;
        final Object[] rangesArray = ranges.elements();
        for (int i = 0; i < used; i++) {
            final Range range = (Range) rangesArray[i];
            if (!groups.captureStillValid(range.group) || range.end > range.columns.size) return false;
        }
        return true;
    }

    private boolean sameLightAndOverlay(int currentOverlay) {
        return uniformLight && light == GLSMConfig.packedLastBrightness() && overlay == currentOverlay;
    }

    private static int currentColor() {
        final var c = GLSMCurrentAttribs.getColor();
        return AngelicaBufferSource.packAbgr(c.getRed(), c.getGreen(), c.getBlue(), c.getAlpha());
    }
}
