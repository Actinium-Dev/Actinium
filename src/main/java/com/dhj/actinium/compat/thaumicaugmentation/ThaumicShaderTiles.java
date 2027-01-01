package com.dhj.actinium.compat.thaumicaugmentation;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.dhj.actinium.render.terrain.TileEntityGlStateGuard;
import com.dhj.actinium.shadows.ShadowRenderingState;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import thecodex6824.thaumicaugmentation.client.event.RenderEventHandler;
import thecodex6824.thaumicaugmentation.core.ThaumicAugmentationCore;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Restores the shader tile callback in the part of renderEntities replaced by Actinium. */
public final class ThaumicShaderTiles implements WorldDrawStage.Drawer {
    // Only the conditional mixin reaches TA. World teardown also runs with TA absent.
    private static final class Hook {
        static final boolean ENABLED = ThaumicAugmentationCore.isEnabled()
            && !ThaumicAugmentationCore.getExcludedTransformers().contains(
                "thecodex6824.thaumicaugmentation.core.transformer.TransformerRenderEntities");

        static void render() {
            RenderEventHandler.onRenderEntities(0);
        }
    }

    private static final ThaumicShaderTiles INSTANCE = new ThaumicShaderTiles(Hook::render,
        () -> Iris.enabled && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline);
    private final Runnable render;
    private final BooleanSupplier defer;
    private List<? extends List<?>> pending;
    private Runnable resetFlag;
    private boolean registered;
    private long deferredView;

    ThaumicShaderTiles(Runnable render, BooleanSupplier defer) {
        this.render = render;
        this.defer = defer;
    }

    /** TA shares its lists between views. Shadow and recursive TESRs must not append a second copy. */
    public static boolean beforeQueue(List<? extends List<?>> queues, Runnable resetFlag) {
        return !Hook.ENABLED || INSTANCE.enqueue(queues, resetFlag, ShadowRenderingState.areShadowsCurrentlyBeingRendered());
    }

    boolean enqueue(List<? extends List<?>> queues, Runnable resetFlag, boolean shadow) {
        if (shadow || !RenderWorldRecursionGuard.isMainView()) return false;
        if (!registered) {
            WorldDrawStage.register(this);
            registered = true;
        }
        pending = queues;
        this.resetFlag = resetFlag;
        return true;
    }

    /** A frame can end before the stage runs, leaving TA with references to unloaded tiles. */
    public static void discardPending() {
        INSTANCE.discard();
    }

    void discard() {
        if (!registered) return;
        WorldDrawStage.unregister(this);
        registered = false;
        deferredView = 0;
        if (pending != null) {
            for (List<?> queue : pending) queue.clear();
            resetFlag.run();
            pending = null;
            resetFlag = null;
        }
    }

    @Override
    public boolean drawsInPass(int pass) {
        // Obelisks enqueue in pass 1. TA consumes them on the next pass 0, alongside glass and barriers.
        return pass == 0;
    }

    @Override
    public void draw(int pass, float partialTicks) {
        if (!drawsInPass(pass) || !RenderWorldRecursionGuard.isMainView()) return;
        if (pending == null) {
            discard();
            return;
        }
        if (defer.getAsBoolean()) {
            deferredView = RenderWorldRecursionGuard.outerPassId();
            return;
        }
        flush(null, null);
    }

    /** Only a main-view pass 0 can arm this draw. Bloom may repeat the translucent prelude. */
    public static void afterDeferred(WorldRenderingPipeline pipeline) {
        if (INSTANCE.readyForDeferred() && pipeline instanceof DeferredWorldRenderingPipeline deferred) {
            // The deferred renderer has released its program. Keep foreign-draw cleanup from
            // selecting a new geometry pass until the caller actually starts that pass.
            deferred.beginPostChain();
            try {
                INSTANCE.drawDeferred(deferred::getPostDeferredColorFramebuffer, deferred::refreshPostDeferredDepth);
            } finally {
                deferred.endPostChain();
            }
        }
    }

    private boolean readyForDeferred() {
        return deferredView != 0 && deferredView == RenderWorldRecursionGuard.outerPassId()
            && RenderWorldRecursionGuard.isMainView();
    }

    void drawDeferred(Supplier<GlFramebuffer> target, Runnable publishDepth) {
        if (readyForDeferred()) flush(target, publishDepth);
    }

    private void flush(Supplier<GlFramebuffer> target, Runnable publishDepth) {
        deferredView = 0;
        try {
            if (target == null) drawBatch(null);
            else drawSceneColor(target, publishDepth);
            pending = null;
            resetFlag = null;
        } catch (RuntimeException | Error failure) {
            discard();
            throw failure;
        }
    }

    private void drawSceneColor(Supplier<GlFramebuffer> target, Runnable publishDepth) {
        int read = GLSMFramebuffer.getReadFramebuffer();
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        GLStateManager.beginForeignDraw();
        Throwable failure = null;
        try {
            drawBatch(target);
            // Photon treats a stale depthtex1 over sky as a transparent layer with far-plane fog.
            publishDepth.run();
        } catch (RuntimeException | Error drawFailure) {
            failure = drawFailure;
        }
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        } catch (RuntimeException | Error cleanup) {
            failure = RenderFailures.suppress(failure, cleanup);
        }
        try {
            GLStateManager.endForeignDraw();
        } catch (RuntimeException | Error cleanup) {
            failure = RenderFailures.suppress(failure, cleanup);
        }
        RenderFailures.rethrow(failure);
    }

    private void drawBatch(Supplier<GlFramebuffer> target) {
        int program = GLSMPrograms.getActiveProgram();
        int depth = WorldRenderRecovery.modelViewDepth();
        TileEntityGlStateGuard.push();
        Throwable failure = null;
        try {
            if (target != null) {
                target.get().bindAsDrawBuffer();
                GLSMPrograms.glUseProgram(0);
                GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
                GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
                GLSMDepthStencilAlpha.glDepthMask(true);
            }
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            render.run();
        } catch (RuntimeException | Error drawFailure) {
            failure = drawFailure;
            WorldRenderRecovery.restoreFrameModelView(depth, failure);
        }
        try {
            TileEntityGlStateGuard.pop();
        } catch (RuntimeException | Error cleanup) {
            failure = RenderFailures.suppress(failure, cleanup);
        }
        // TA unbinds its ARB program. Attribute stacks do not include the enclosing Iris program.
        try {
            if (GLSMPrograms.getActiveProgram() != program) GLSMPrograms.glUseProgram(program);
        } catch (RuntimeException | Error cleanup) {
            failure = RenderFailures.suppress(failure, cleanup);
        }
        RenderFailures.rethrow(failure);
    }
}
