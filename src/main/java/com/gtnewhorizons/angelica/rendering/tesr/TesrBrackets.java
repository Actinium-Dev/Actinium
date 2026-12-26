package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.mixinterface.features.tesr.EntityBatchEligibilityAccess;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.model.PreparedModelAnimation;
import com.dhj.actinium.render.terrain.TileEntityBatchDrawGuard;
import com.dhj.actinium.render.terrain.TileEntityGlStateGuard;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.layers.LayerHeldBlock;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import org.joml.Matrix4f;

import java.util.function.IntSupplier;

/** Maintains batch attribution and eligibility around renderer calls. */
public final class TesrBrackets {

    private TesrBrackets() {
    }

    /** Only the loop that completed may submit its models. A phase change can itself request a flush. */
    public static void renderEntities(Runnable render) {
        GbufferPrograms.beginEntityLoop();
        try {
            ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES);
            render.run();
            GbufferPrograms.endEntityLoop();
            ModelPartBatcher.INSTANCE.flush();
        } catch (Throwable failure) {
            BatchStateGuard.suspend();
            try {
                TesrLifecycle.abortFrame(failure);
                if (GbufferPrograms.isEntityLoopActive()) GbufferPrograms.endEntityLoop();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            } finally {
                BatchStateGuard.resume();
            }
            throw failure;
        }
    }

    public static int renderBlockEntities(int pass, IntSupplier render) {
        return renderBlockEntities(pass, true, render);
    }

    /** Mod-supplied entries use the Forge dispatcher without opening a second chunk batch. */
    public static void renderAdditionalBlockEntities(int pass, Iterable<TileEntity> tiles, float partialTicks) {
        renderBlockEntities(pass, false, () -> {
            int count = 0;
            for (TileEntity tile : tiles) {
                if (tile.shouldRenderInPass(pass)) {
                    TileEntityRendererDispatcher.instance.render(tile, partialTicks, -1);
                    count++;
                }
            }
            return count;
        });
    }

    private static int renderBlockEntities(int pass, boolean chunkBatch, IntSupplier render) {
        final TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        final boolean ordered = chunkBatch && !RenderWorldRecursionGuard.isNested()
            && !ShaderProviderHolder.isShadowPass() && !DepthEcho.replaying();
        final int depth = GLSMAttribStack.getAttribDepth();
        boolean forgeBatch = false;
        TileEntityGlStateGuard.push();
        try {
            if (chunkBatch) {
                TesrBatchRenderer.INSTANCE.beginPass(pass <= 0 ? TesrBatchRenderer.PASS_MAIN_0 : TesrBatchRenderer.PASS_MAIN_1,
                    GLSMMatrices.getModelViewMatrix(), TileEntityRendererDispatcher.staticPlayerX,
                    TileEntityRendererDispatcher.staticPlayerY, TileEntityRendererDispatcher.staticPlayerZ);
                ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES);
                PendingTesrDraws.beginPass();
                if (ordered) {
                    TranslucentPeel.beginPass();
                    ImmediateDrawOrder.beginPass();
                }
            }
            dispatcher.preDrawBatch();
            forgeBatch = true;
            int count = render.getAsInt();
            TileEntityGlStateGuard.restoreForBatch();
            dispatcher.drawBatch(pass);
            forgeBatch = false;
            if (chunkBatch) {
                if (ordered) ImmediateDrawOrder.endPass();
                PendingTesrDraws.endPass();
                if (ordered) TranslucentPeel.flush();
                ModelPartBatcher.INSTANCE.flush();
                TesrBatchRenderer.INSTANCE.flush();
                if (ordered) TranslucentPeel.endPass();
            }
            TileEntityGlStateGuard.pop();
            return count;
        } catch (Throwable failure) {
            // The outer world handler runs too late to prevent submissions from a finally block.
            BatchStateGuard.suspend();
            try {
                TesrLifecycle.abortFrame(failure);
                if (forgeBatch) {
                    try {
                        TileEntityBatchDrawGuard.discard(dispatcher);
                    } catch (Throwable cleanup) {
                        RenderFailures.suppress(failure, cleanup);
                    }
                }
                // restoreForBatch pops before re-pushing. Never pop an enclosing view on failure.
                if (GLSMAttribStack.getAttribDepth() > depth) TileEntityGlStateGuard.pop();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(failure, cleanup);
            } finally {
                BatchStateGuard.resume();
            }
            throw failure;
        }
    }

    /** Runs a tile renderer inside its batch, attribution and glow scopes. */
    public static void renderTileEntity(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity te,
                                        double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        if (TesrGlowReplay.renderNested(renderer, te, x, y, z, partialTicks, destroyStage, alpha)) return;
        TesrBatchRenderer.INSTANCE.beginScope();
        final int blendDepth = GLSMAttribStack.pushState(StateSet.BLEND);
        final Class<?> previousRenderable = TesrAttribution.currentRenderable;
        TesrAttribution.currentRenderable = te == null ? null : te.getClass();
        try {
            PassRebindGate.rebindIfDirty();
            TesrGlowReplay.track(renderer, te, x, y, z, partialTicks, destroyStage, alpha);
        } finally {
            TesrAttribution.currentRenderable = previousRenderable;
            GLSMAttribStack.popStateTo(blendDepth);
            TesrBatchRenderer.INSTANCE.endScope();
        }
    }

    /** Draws an entity with primitive coordinates inside its batch and replay scope. */
    public static void renderEntity(Render<Entity> renderer, Entity entity, double x, double y, double z,
                                    float yaw, float partialTicks) {
        final int scope = beginEntity(renderer, entity, partialTicks);
        boolean completed = false;
        try {
            EntityRenderCalls.drawRenderer(renderer, entity, x, y, z, yaw, partialTicks);
            completed = true;
        } finally {
            endEntity(renderer, entity, scope, completed);
        }
    }

    private static int beginEntity(Render<?> renderer, Entity entity, float partialTicks) {
        final byte state = ((EntityBatchEligibilityAccess) entity).actinium$batchState(renderer);
        if (state != BatchEligibility.SAFE && !BatchEligibility.insideRenderer()
            && ModelPartBatcher.INSTANCE.entitiesActive() && ModelPartBatcher.INSTANCE.hasQueuedGeometry()) {
            // Keep the preceding entity's batch flush out of this immediate renderer's draw count.
            BatchStateGuard.beforeChange();
        }
        final boolean recording = AngelicaConfig.entityShadowReplayEnabled()
            && EntityShadowReplay.beginRenderer(renderer, entity, partialTicks, state);
        BatchEligibility.begin(state, GLSMDraws.drawCalls);
        return (state & 0xFF) | (recording ? 0x100 : 0);
    }

    private static void endEntity(Render<?> renderer, Entity entity, int scope, boolean completed) {
        final byte state = (byte) scope;
        final byte observed = BatchEligibility.end(state, GLSMDraws.drawCalls);
        final byte next = completed ? observed : BatchEligibility.DENIED;
        if ((scope & 0x100) != 0) {
            EntityShadowReplay.endRenderer(completed, next);
        }
        if (next != state) {
            ((EntityBatchEligibilityAccess) entity).actinium$setBatchState(renderer, next);
            BatchEligibility.onStateChange(renderer, next);
        }
    }

    /** Accounts for a model call without allocating a callback or boxed animation parameters. */
    public static void renderModel(ModelBase model, Entity entity, float swing, float amount, float age,
                                   float yaw, float pitch, float scale) {
        final boolean batching = ModelPartBatcher.isBatchingActive() && BatchEligibility.batchingAllowed();
        BatchEligibility.beginExpectedDraws(GLSMDraws.drawCalls);
        try {
            if (batching) ModelPartBatcher.INSTANCE.beginModelSubmission();
            try {
                PreparedModelAnimation.begin(model, entity);
                try {
                    model.render(entity, swing, amount, age, yaw, pitch, scale);
                } finally {
                    PreparedModelAnimation.end();
                }
            } finally {
                if (batching) ModelPartBatcher.INSTANCE.endModelSubmission();
            }
        } finally {
            BatchEligibility.endExpectedDraws(GLSMDraws.drawCalls);
        }
    }

    /** A layer's custom draws and state changes belong to that layer alone. */
    public static void renderLayer(LayerRenderer<?> layer, EntityLivingBase entity, float limbSwing,
                                   float limbSwingAmount, float partialTicks, float ageInTicks,
                                   float netHeadYaw, float headPitch, float scale) {
        final boolean isolated = ModelPartBatcher.INSTANCE.entitiesActive() && BatchEligibility.insideRenderer();
        final byte state = BatchEligibility.batchingAllowed() ? BatchEligibility.SAFE : BatchEligibility.UNKNOWN;
        if (isolated) BatchEligibility.beginIsolated(state, GLSMDraws.drawCalls);
        try {
            drawLayer(layer, entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
        } finally {
            if (isolated) BatchEligibility.endEntityLayer(state, GLSMDraws.drawCalls);
        }
    }

    @SuppressWarnings("unchecked")
    private static void drawLayer(LayerRenderer<?> layer, EntityLivingBase entity, float limbSwing,
                                  float limbSwingAmount, float partialTicks, float ageInTicks,
                                  float netHeadYaw, float headPitch, float scale) {
        final boolean batching = ModelPartBatcher.isBatchingActive() && BatchEligibility.batchingAllowed();
        if (batching) ModelPartBatcher.INSTANCE.beginModelSubmission();
        try {
            if (layer instanceof LayerHeldBlock && ModelPartBatcher.INSTANCE.entitiesActive()) {
                BatchStateGuard.beforeChange();
                EntityShadowReplay.rejectForeignDraw();
                BatchEligibility.beginExpectedDraws(GLSMDraws.drawCalls);
                try {
                    ((LayerRenderer<EntityLivingBase>) layer).doRenderLayer(entity, limbSwing, limbSwingAmount,
                        partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
                } finally {
                    BatchEligibility.endExpectedDraws(GLSMDraws.drawCalls);
                }
            } else {
                ((LayerRenderer<EntityLivingBase>) layer).doRenderLayer(entity, limbSwing, limbSwingAmount,
                    partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
            }
        } finally {
            if (batching) ModelPartBatcher.INSTANCE.endModelSubmission();
        }
    }

    /** Keeps nameplate arguments primitive while preserving draw attribution. */
    public static void renderNameplate(FontRenderer font, String name, float x, float y, float z, int offset,
                                       float viewYaw, float viewPitch, boolean reversePitch, boolean sneaking) {
        EntityShadowReplay.rejectForeignDraw();
        BatchEligibility.beginExpectedDraws(GLSMDraws.drawCalls);
        try {
            EntityRenderer.drawNameplate(font, name, x, y, z, offset, viewYaw, viewPitch, reversePitch, sneaking);
        } finally {
            BatchEligibility.endExpectedDraws(GLSMDraws.drawCalls);
        }
    }

    /** Runs the shadow pass block entities through the shadow batch bracket. */
    public static void shadowBlockEntities(Matrix4f baseModelView, double cameraX, double cameraY, double cameraZ,
                                           Runnable render) {
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_SHADOW, baseModelView, cameraX, cameraY, cameraZ);
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES, true);
        PendingTesrDraws.beginPass();
        try {
            render.run();
            PendingTesrDraws.endPass();
            ModelPartBatcher.INSTANCE.flush();
            TesrBatchRenderer.INSTANCE.flush();
        } catch (Throwable failure) {
            TesrLifecycle.abortFrame(failure);
            throw failure;
        }
    }

    /** Captures the replay reference after the shadow camera and model-view have been installed. */
    public static void beginShadowEntities() {
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES, true);
    }

    /** Submit only a completed loop, while its shadow camera and matrices are still installed. */
    public static void endShadowEntities(Throwable failure, Runnable restoreState) {
        if (failure != null) {
            abortShadowEntities(failure, restoreState);
            return;
        }
        try {
            ModelPartBatcher.INSTANCE.flush();
        } catch (Throwable submit) {
            abortShadowEntities(submit, restoreState);
            throw submit;
        }
        restoreState.run();
    }

    private static void abortShadowEntities(Throwable failure, Runnable restoreState) {
        BatchStateGuard.suspend();
        try {
            TesrLifecycle.abortFrame(failure);
            restoreState.run();
        } catch (Throwable cleanup) {
            RenderFailures.suppress(failure, cleanup);
        } finally {
            BatchStateGuard.resume();
        }
    }

    /** Runs one shadow-pass entity draw with its replay record, if the record accepts it. */
    public static void shadowEntity(RenderManager manager, Entity entity, float partialTicks, boolean fancy) {
        final boolean recording = AngelicaConfig.entityShadowReplayEnabled()
            && EntityShadowReplay.beginEntity(entity, partialTicks);
        boolean completed = false;
        try {
            EntityRenderCalls.renderStatic(manager, entity, partialTicks, fancy);
            completed = true;
        } finally {
            if (recording) {
                EntityShadowReplay.endEntity(completed);
            }
        }
    }
}
