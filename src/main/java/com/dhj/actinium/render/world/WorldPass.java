package com.dhj.actinium.render.world;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.fps.GuiWorldFrames;
import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.RenderViewKind;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisGlDebug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;

/** Coordinates the world frame and draw bindings for an entity renderer. */
public final class WorldPass {
    private boolean worldFrameStarted;
    private boolean wireframeActive;

    public void render(Minecraft mc, int pass, float partialTicks, Runnable draw) {
        long view = GpuTimings.beginView(RenderViewKind.WORLD);
        long cpuToken = RenderProfiling.beginCpu(ProfilePoint.WORLD);
        long stageScope = IrisGlDebug.beginWorldPassTiming(pass);
        boolean leftOut = GLSMDraws.leaveOutUnbuiltDraws(ActiniumRuntime.options().advanced.asyncShaderCompilation);
        try {
            if (RenderWorldRecursionGuard.outerPassId() != 0 || RenderWorldRecursionGuard.isNested()) {
                Framebuffer outerWorld = WorldRenderFrames.active() ? WorldRenderFrames.target() : null;
                TranslucencyLayers.INSTANCE.renderNested(outerWorld, draw);
            } else {
                renderOuter(mc, pass, partialTicks, draw);
            }
        } finally {
            try {
                GLSMDraws.leaveOutUnbuiltDraws(leftOut);
                GpuTimings.endView(view);
            } finally {
                try {
                    IrisGlDebug.finishWorldPassTiming(stageScope);
                } finally {
                    RenderProfiling.endCpu(cpuToken);
                }
            }
        }
    }

    private void renderOuter(Minecraft mc, int pass, float partialTicks, Runnable draw) {
        boolean displayView = GuiWorldFrames.isDisplayTarget(mc.getFramebuffer());
        boolean layerFrame = !mc.gameSettings.anaglyph;
        Throwable interrupted = null;
        RenderWorldRecursionGuard.enter();
        try {
            if (displayView && pass == 2) {
                worldFrameStarted = true;
                WorldRenderFrames.begin(partialTicks);
            } else if (displayView && pass == 0 && !layerFrame) {
                WorldRenderFrames.skip();
            }
            if (displayView) {
                Framebuffer target = WorldRenderFrames.active() ? WorldRenderFrames.target() : mc.getFramebuffer();
                GLSMFramebuffer.markRedrawnEachFrame(Math.max(0, target.framebufferObject));
            }
            if (layerFrame) TranslucencyLayers.INSTANCE.beginFrame();
            wireframeActive = Iris.shouldActivateWireframe() && mc.isSingleplayer();
            if (wireframeActive) GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
            draw.run();
        } catch (Throwable failure) {
            interrupted = failure;
            WorldRenderRecovery.abort(failure);
            throw failure;
        } finally {
            try {
                try {
                    finishWireframe(interrupted);
                } finally {
                    if (layerFrame) TranslucencyLayers.INSTANCE.endFrame();
                }
            } finally {
                try {
                    if (worldFrameStarted) {
                        worldFrameStarted = false;
                        WorldRenderFrames.end();
                    }
                } finally {
                    RenderWorldRecursionGuard.exit();
                }
            }
        }
    }

    private void finishWireframe(Throwable failure) {
        if (wireframeActive) {
            wireframeActive = false;
            WorldRenderRecovery.restoreFill(failure);
        }
    }

    public void finish(Runnable finishOuter, Runnable finishNested) {
        if (RenderWorldRecursionGuard.isNested()) {
            finishNested.run();
            return;
        }
        TranslucencyLayers.INSTANCE.composite();
        if (worldFrameStarted && WorldRenderFrames.active()) finishWireframe(null);
        finishOuter.run();
        if (worldFrameStarted) {
            WorldRenderFrames.finish();
        }
    }

    /** Binds an active world target and returns the viewport owner, if any. */
    public static Framebuffer bindBeforeClear() {
        if (WorldRenderFrames.active()) {
            Framebuffer world = WorldRenderFrames.target();
            world.bindFramebuffer(false);
            return world;
        }
        return TranslucencyLayers.INSTANCE.nestedWorldTarget();
    }

    /** Returns whether a world draw target replaced the requested main framebuffer bind. */
    public static boolean redirectMainBind(Framebuffer requested, boolean setViewport) {
        boolean layerOpen = TranslucencyLayers.INSTANCE.redirectsMainBind();
        if (!layerOpen && !WorldRenderFrames.active()) return false;
        if (requested != Minecraft.getMinecraft().getFramebuffer()) return false;
        if (layerOpen) {
            TranslucencyLayers.INSTANCE.bindOpenLayer(setViewport);
        } else {
            WorldFramebuffer.bindNative(WorldRenderFrames.target(), setViewport);
        }
        return true;
    }
}
