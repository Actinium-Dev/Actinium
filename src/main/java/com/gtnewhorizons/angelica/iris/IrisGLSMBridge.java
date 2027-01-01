package com.gtnewhorizons.angelica.iris;

import java.util.Map;
import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredAlphaHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.LineDrawHandler;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaBooleanLayer;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaStateLayer;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gbuffer_overrides.state.StateTracker;
import net.coderbot.iris.gl.blending.AlphaTestStorage;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintUniforms;
import net.coderbot.iris.vertices.ImmediateState;
import net.minecraft.client.renderer.OpenGlHelper;

public final class IrisGLSMBridge {
    private static final MultiListenerNotifier alphaFuncListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier alphaTestListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier blendFuncListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier fogModeListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier fogStartListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier fogEndListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier fogDensityListener = new MultiListenerNotifier();
    private static final MultiListenerNotifier colorModulatorListener = new MultiListenerNotifier();
    private static boolean registered;
    private static boolean inputsDeferred;
    private static boolean blendDeferred;

    static {
        StateUpdateNotifiers.alphaFuncNotifier = alphaFuncListener;
        StateUpdateNotifiers.alphaTestNotifier = alphaTestListener;
        StateUpdateNotifiers.blendFuncNotifier = blendFuncListener;
        StateUpdateNotifiers.fogModeNotifier = fogModeListener;
        StateUpdateNotifiers.fogStartNotifier = fogStartListener;
        StateUpdateNotifiers.fogEndNotifier = fogEndListener;
        StateUpdateNotifiers.fogDensityNotifier = fogDensityListener;
        StateUpdateNotifiers.colorModulatorNotifier = colorModulatorListener;
    }

    private IrisGLSMBridge() {
    }

    public static void onTextureUtilBind(int textureId) {
        if (!Iris.enabled || GLStateManager.getActiveTextureUnitForServerState() != IrisSamplers.ALBEDO_TEXTURE_UNIT) {
            return;
        }
        if (GLStateManager.isCachingEnabled()) {
            // A cache hit after allocation can expose new dimensions without another GL bind event.
            TextureTracker.INSTANCE.onBindTexture();
        } else {
            onAlbedoBind(textureId);
        }
    }

    private static void onAlbedoBind(int textureId) {
        WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline != null) {
            pipeline.onBindTexture(textureId);
        }
        // PBR uploads can temporarily bind other textures before restoring the albedo texture.
        TextureTracker.INSTANCE.onBindTexture();
    }

    private static VanillaBooleanLayer gated(VanillaBooleanLayer layer) {
        return new VanillaBooleanLayer() {
            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && layer.isOverrideHeld();
            }

            @Override
            public boolean getVanilla() {
                return layer.getVanilla();
            }

            @Override
            public void setVanilla(boolean enabled) {
                layer.setVanilla(enabled);
            }
        };
    }

    private static <T> VanillaStateLayer<T> gated(VanillaStateLayer<T> layer) {
        return new VanillaStateLayer<>() {
            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && layer.isOverrideHeld();
            }

            @Override
            public void readVanilla(T into) {
                layer.readVanilla(into);
            }

            @Override
            public void writeVanilla(T from) {
                layer.writeVanilla(from);
            }
        };
    }

    private static void refreshBlendCondition() {
        WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline instanceof DeferredWorldRenderingPipeline deferredPipeline) {
            deferredPipeline.onVanillaBlendChanged();
        }
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;

        if (IrisGlDebug.isEnabled()) IrisGlDebug.event("glsm_bridge", Map.of(
            "defaultTexUnit", OpenGlHelper.defaultTexUnit, "lightmapTexUnit", OpenGlHelper.lightmapTexUnit));

        IrisSamplers.initRenderer();
        GlintUniforms.install(ShaderGlint::inlineTexture, GlintClock::inlineTransform, ShaderGlint::strength);
        GLSMHooks.immediateExtendedHandler = new ImmediateExtendedAttribs();
        GLSMHooks.shaderPackReloaded = ImmediateExtendedAttribs::onShaderPackChanged;
        GLSMHooks.PROGRAM_DELETE.addListener(event -> {
            if (GLStateManager.isMainThread()) ImmediateExtendedAttribs.onProgramDeleted(event.program);
        });

        GLSMHooks.lineDrawHandler = new LineDrawHandler() {
            private DeferredWorldRenderingPipeline boundPipeline;

            @Override
            public boolean bindLineProgram() {
                if (boundPipeline != null || !Iris.enabled
                    || !(Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline)
                    || !pipeline.bindLineProgram()) {
                    return false;
                }
                boundPipeline = pipeline;
                return true;
            }

            @Override
            public void restoreProgram() {
                final DeferredWorldRenderingPipeline pipeline = boundPipeline;
                try {
                    pipeline.restoreAfterLines();
                } finally {
                    boundPipeline = null;
                }
            }
        };
        IrisDisplayListStateRecorder.install();

        final CapturedRenderingState capturedState = CapturedRenderingState.INSTANCE;
        capturedState.setEntityIdsListener(() -> GLStateManager.setEntityInputs(
            capturedState.entityInfo(capturedState.getCurrentRenderedItem())));

        GLSMHooks.blendHandler = new DeferredBlendHandler() {
            @Override
            public boolean isBlendLocked() {
                return Iris.enabled && BlendModeStorage.isBlendLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && BlendModeStorage.isOverrideHeld();
            }

            @Override
            public void deferBlendModeToggle(boolean enabled) {
                BlendModeStorage.deferBlendModeToggle(enabled);
            }

            @Override
            public void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
                BlendModeStorage.deferBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
            }

            @Override
            public void flushDeferredBlend() {
                BlendModeStorage.flushDeferredBlend();
            }
        };

        GLStateManager.getBlendMode().setVanillaLayer(gated(BlendModeStorage.ENABLE_LAYER));
        GLStateManager.getBlendState().setVanillaLayer(gated(BlendModeStorage.FUNC_LAYER));
        GLStateManager.getAlphaTest().setVanillaLayer(gated(AlphaTestStorage.ENABLE_LAYER));
        GLStateManager.getAlphaState().setVanillaLayer(gated(AlphaTestStorage.FUNC_LAYER));
        GLStateManager.getDepthState().setVanillaLayer(gated(DepthColorStorage.DEPTH_LAYER));
        GLStateManager.getColorMask().setVanillaLayer(gated(DepthColorStorage.COLOR_LAYER));

        GLSMHooks.alphaHandler = new DeferredAlphaHandler() {
            @Override
            public boolean isAlphaTestLocked() {
                return Iris.enabled && AlphaTestStorage.isAlphaTestLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && AlphaTestStorage.isOverrideHeld();
            }

            @Override
            public void deferAlphaTestToggle(boolean enabled) {
                AlphaTestStorage.deferAlphaTestToggle(enabled);
            }

            @Override
            public void deferAlphaFunc(int function, float reference) {
                AlphaTestStorage.deferAlphaFunc(function, reference);
            }
        };

        GLSMHooks.depthColorHandler = new DeferredDepthColorHandler() {
            @Override
            public boolean isDepthColorLocked() {
                return Iris.enabled && DepthColorStorage.isDepthColorLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && DepthColorStorage.isOverrideHeld();
            }

            @Override
            public void deferDepthEnable(boolean enabled) {
                DepthColorStorage.deferDepthEnable(enabled);
            }

            @Override
            public void deferColorMask(boolean r, boolean g, boolean b, boolean a) {
                DepthColorStorage.deferColorMask(r, g, b, a);
            }
        };

        GLSMHooks.ALPHA_STATE_CHANGE.addListener(event -> {
            if (!Iris.enabled) {
                return;
            }
            alphaFuncListener.run();
            alphaTestListener.run();
        });

        GLSMHooks.SHADER_COLOR_CHANGE.addListener(event -> {
            if (Iris.enabled) {
                colorModulatorListener.run();
            }
        });

        GLSMHooks.BLEND_FUNC_CHANGE.addListener(event -> {
            if (Iris.enabled) {
                blendFuncListener.run();
            }
        });

        GLSMHooks.FOG_STATE_CHANGE.addListener(event -> {
            if (!Iris.enabled) {
                return;
            }
            fogModeListener.run();
            fogStartListener.run();
            fogEndListener.run();
            fogDensityListener.run();
        });

        GLSMHooks.TEXTURE_BIND.addListener(event -> {
            if (Iris.enabled) {
                onAlbedoBind(event.textureId);
            }
        });

        GLSMHooks.TEXTURE_DELETE.addListener(event -> {
            if (Iris.enabled) {
                PBRTextureManager.INSTANCE.onDeleteTexture(event.textureId);
            }
        });

        GLSMHooks.TEXTURE_UNIT_STATE.addListener(event -> {
            if (!Iris.enabled) {
                return;
            }

            boolean updatePipeline = false;
            if (event.unit == IrisSamplers.ALBEDO_TEXTURE_UNIT) {
                StateTracker.INSTANCE.albedoSampler = event.enabled;
                updatePipeline = true;
            } else if (event.unit == IrisSamplers.LIGHTMAP_TEXTURE_UNIT) {
                StateTracker.INSTANCE.lightmapSampler = event.enabled;
                updatePipeline = true;
            }

            if (IrisGlDebug.isEnabled() && (event.unit == IrisSamplers.ALBEDO_TEXTURE_UNIT || event.unit == IrisSamplers.LIGHTMAP_TEXTURE_UNIT)) {
                IrisGlDebug.event("texture_unit_state", Map.of("unit", event.unit, "target", event.target,
                    "enabled", event.enabled, "activeUnit", GLStateManager.getActiveTextureUnit(),
                    "albedo", StateTracker.INSTANCE.albedoSampler, "lightmap", StateTracker.INSTANCE.lightmapSampler));
            }

            if (updatePipeline && GLStateManager.isForeignDraw()) {
                inputsDeferred = true;
                return;
            }
            if (updatePipeline) {
                if (IrisGlDebug.isEnabled()) {
                    IrisGlDebug.event("pipeline_input_update", Map.of("albedo", StateTracker.INSTANCE.albedoSampler, "lightmap", StateTracker.INSTANCE.lightmapSampler));
                }
                WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
                if (pipeline != null) {
                    pipeline.setInputs(StateTracker.INSTANCE.getInputs());
                }
            }
        });

        GLSMHooks.VANILLA_BLEND_CHANGE.addListener(event -> {
            if (!Iris.enabled) {
                return;
            }
            if (GLStateManager.isForeignDraw()) {
                blendDeferred = true;
                return;
            }
            refreshBlendCondition();
        });

        GLSMHooks.CLIP_PLANES_IN_USE.addListener(event -> {
            if (Iris.enabled && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline) {
                pipeline.onClipPlanesInUseChanged();
            }
        });

        GLSMHooks.FOREIGN_DRAW_END.addListener(event -> {
            if (!Iris.enabled) {
                return;
            }
            if (inputsDeferred) {
                inputsDeferred = false;
                WorldRenderingPipeline deferredPipeline = Iris.getPipelineManager().getPipelineNullable();
                if (deferredPipeline != null) {
                    deferredPipeline.setInputs(StateTracker.INSTANCE.getInputs());
                }
            }
            if (blendDeferred) {
                blendDeferred = false;
                refreshBlendCondition();
            }
            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline instanceof DeferredWorldRenderingPipeline deferredPipeline) {
                deferredPipeline.restorePassAfterForeignDraw();
            }
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!GLStateManager.isMainThread() || !Iris.enabled) return;
            if (event.postBind) {
                ImmediateExtendedAttribs.onProgramBound(event.newProgram);
            } else {
                ProgramUniforms.clearActiveUniforms();
            }
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!GLStateManager.isMainThread() || !Iris.enabled) {
                return;
            }
            if (event.postBind) {
                return;
            }

            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof DeferredWorldRenderingPipeline deferredPipeline)
                || deferredPipeline.isBindingProgramVariant()) {
                return;
            }
            boolean shouldOverrideShaders = deferredPipeline.shouldOverrideShaders();
            if (!shouldOverrideShaders) {
                IrisGlDebug.logProgramOverrideDecision(
                        "program-change-skip",
                        deferredPipeline.getPhase().name(),
                        event.previousProgram,
                        event.newProgram,
                        deferredPipeline.getActivePassProgramId(),
                        false,
                        ImmediateState.isRenderingLevel,
                        DepthColorStorage.isOwnedProgram(event.newProgram),
                        false,
                        false
                );
                return;
            }
            int activePassProgramId = deferredPipeline.getActivePassProgramId();
            boolean ownedProgram = DepthColorStorage.isOwnedProgram(event.newProgram);
            DepthColorStorage.unlockDepthColor();
            if (event.newProgram == 0 || ownedProgram) {
                IrisGlDebug.logProgramOverrideDecision(
                        "program-change-unlock-depth-color",
                        deferredPipeline.getPhase().name(),
                        event.previousProgram,
                        event.newProgram,
                        activePassProgramId,
                        true,
                        ImmediateState.isRenderingLevel,
                        ownedProgram,
                        true,
                        false
                );
            } else {
                IrisGlDebug.logProgramOverrideDecision(
                        "program-change-mod-override",
                        deferredPipeline.getPhase().name(),
                        event.previousProgram,
                        event.newProgram,
                        activePassProgramId,
                        true,
                        ImmediateState.isRenderingLevel,
                        false,
                        false,
                        true
                );
                deferredPipeline.onModProgramOverride();
            }
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!GLStateManager.isMainThread() || !Iris.enabled || !event.postBind) {
                return;
            }

            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof DeferredWorldRenderingPipeline deferredPipeline)
                || deferredPipeline.isBindingProgramVariant() || !deferredPipeline.shouldOverrideShaders()) {
                return;
            }

            if (GLStateManager.isForeignDraw()) {
                return;
            }
            deferredPipeline.restorePassAfterModProgram(event.newProgram);
        });
    }

}
