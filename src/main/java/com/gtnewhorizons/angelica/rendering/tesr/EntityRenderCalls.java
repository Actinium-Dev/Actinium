package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.debug.MinecraftRenderCaptures;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.dhj.actinium.mixinterface.features.iris.LivingEntityLayerAccess;
import com.dhj.actinium.mixinterface.features.iris.RenderManagerBoundsAccess;
import com.dhj.actinium.mixinterface.features.iris.RenderManagerRendererAccess;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.entity.EntityLighting;
import com.dhj.actinium.render.entity.EntityRendererSelection;
import com.dhj.actinium.render.world.DynamicMotion;
import com.gtnewhorizons.angelica.rendering.DeferredEntityOverlay;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.EntityIdHelper;
import net.coderbot.iris.uniforms.GlintMode;
import net.coderbot.iris.uniforms.ItemIdManager;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderEntityItem;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;

/** Executes entity draw calls with primitive arguments and balanced shader and batch state. */
public final class EntityRenderCalls {
    private static final PassOverride LIGHTNING = PassOverride.of(SpecialCondition.LIGHTNING, null, WorldRenderingPhase.ENTITIES);

    private enum Draw {
        MODEL, EFFECTS, MULTIPASS, BOUNDS
    }

    private static int drawDepth;
    private static boolean outerEntityModel;

    private EntityRenderCalls() {
    }

    /** The two-argument RenderItem overload carries no entity, so only the owning draw can identify it. */
    static boolean insideWorldEntityModel() {
        return drawDepth == 1 && outerEntityModel && GbufferPrograms.isEntityLoopActive()
            && !RenderWorldRecursionGuard.isNested() && BatchEligibility.insideRenderer()
            && TesrBatchRenderer.INSTANCE.currentScope() == 0;
    }

    /** Reuses the visit's renderer while vanilla prepares coordinates, light and draw error reports. */
    public static void renderStatic(RenderManager manager, Render<Entity> renderer, Entity entity,
                                    float partialTicks, boolean fancy) {
        final EntityRendererSelection selection = ((RenderManagerRendererAccess) manager).actinium$rendererSelection();
        final int scope = selection.begin(entity, renderer);
        try {
            renderStatic(manager, entity, partialTicks, fancy);
        } finally {
            selection.end(scope);
        }
    }

    /** Gives the original multipass preparation the renderer retained by the existing entity list. */
    public static void renderManagerMultipass(RenderManager manager, Render<Entity> renderer, Entity entity,
                                              float partialTicks) {
        final EntityRendererSelection selection = ((RenderManagerRendererAccess) manager).actinium$rendererSelection();
        final int scope = selection.begin(entity, renderer);
        try {
            renderManagerMultipass(manager, entity, partialTicks);
        } finally {
            selection.end(scope);
        }
    }

    /** Begins light reuse before the manager samples packed light for the main renderer. */
    public static void renderStatic(RenderManager manager, Entity entity, float partialTicks, boolean fancy) {
        final EntityLighting lighting = EntityLighting.current();
        final int scope = lighting.begin(entity);
        try {
            manager.renderEntityStatic(entity, partialTicks, fancy);
        } finally {
            lighting.end(scope);
        }
    }

    /** Begins light reuse before the manager prepares a separate multipass draw. */
    public static void renderManagerMultipass(RenderManager manager, Entity entity, float partialTicks) {
        final EntityLighting lighting = EntityLighting.current();
        final int scope = lighting.begin(entity);
        try {
            manager.renderMultipass(entity, partialTicks);
        } finally {
            lighting.end(scope);
        }
    }

    /** Runs the main renderer under its Iris id and batch eligibility scope. */
    public static void renderEntity(Render<Entity> renderer, Entity entity, double x, double y, double z,
                                     float yaw, float partialTicks, boolean outlines) {
        final EntityLighting lighting = EntityLighting.current();
        final int scope = lighting.beginRenderer(entity);
        try {
            render(Draw.MODEL, null, renderer, entity, x, y, z, yaw, partialTicks, outlines);
        } finally {
            lighting.end(scope);
        }
    }

    /** Gives shadows and fire the same entity id and phase as the main renderer. */
    public static void renderEffects(Render<Entity> renderer, Entity entity, double x, double y, double z,
                                      float yaw, float partialTicks, boolean outlines) {
        render(Draw.EFFECTS, null, renderer, entity, x, y, z, yaw, partialTicks, outlines);
    }

    /** Preserves the multipass draw's Iris id without wrapping its interpolation work. */
    public static void renderMultipass(Render<Entity> renderer, Entity entity, double x, double y, double z,
                                        float yaw, float partialTicks) {
        final EntityLighting lighting = EntityLighting.current();
        final int scope = lighting.beginRenderer(entity);
        try {
            render(Draw.MULTIPASS, null, renderer, entity, x, y, z, yaw, partialTicks, false);
        } finally {
            lighting.end(scope);
        }
    }

    /** Keeps debug geometry in the entity shader scope. */
    public static void renderBounds(RenderManager manager, Entity entity, double x, double y, double z,
                                     float yaw, float partialTicks, boolean outlines) {
        render(Draw.BOUNDS, manager, manager.getEntityRenderObject(entity), entity, x, y, z, yaw, partialTicks, outlines);
    }

    private static void render(Draw draw, RenderManager manager, Render<Entity> renderer, Entity entity,
                                double x, double y, double z, float yaw, float partialTicks, boolean outlines) {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        final boolean model = !outlines && (draw == Draw.MODEL || draw == Draw.MULTIPASS);
        final int motion = DynamicMotion.beginObject(model ? entity : null);
        if (drawDepth++ == 0) outerEntityModel = draw == Draw.MODEL && !outlines && entity != null;
        try (CaptureScope ignored = MinecraftRenderCaptures.entity(entity, renderer, switch (draw) {
            case MODEL -> "entity_model";
            case EFFECTS -> "entity_effects";
            case MULTIPASS -> "entity_multipass";
            case BOUNDS -> "entity_bounds";
        })) {
            if (outlines || !IrisApiV0Impl.INSTANCE.isShaderPackInUse()) {
                invoke(draw, manager, renderer, entity, x, y, z, yaw, partialTicks, outlines);
                return;
            }
            final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
            final boolean nested = drawDepth > 1;
            final int previousEntity = state.getCurrentRenderedEntity();
            final WorldRenderingPhase previousPhase = GbufferPrograms.getCurrentPhase();
            GbufferPrograms.EntityPhase phase = null;
            boolean beganPhase = false;
            if (nested) state.pushEntityState();
            try {
                if (nested) {
                    state.setCurrentEntityColor(0, 0, 0, 0);
                    state.setInlineGlint(GlintMode.NONE);
                }
                state.setCurrentEntity(EntityIdHelper.getEntityId(entity));
                phase = GbufferPrograms.enterEntityPhase();
                beganPhase = phase.changedPhase();
                ShaderRegressionDebug.logEntityPhase(draw == Draw.MULTIPASS ? "renderMultipass:before" : "renderEntity:before",
                    entity, renderer, previousPhase.name(), beganPhase);
                invoke(draw, manager, renderer, entity, x, y, z, yaw, partialTicks, outlines);
            } finally {
                try {
                    if (phase != null) phase.close();
                } finally {
                    ShaderRegressionDebug.logEntityPhase(draw == Draw.MULTIPASS ? "renderMultipass:after" : "renderEntity:after",
                        entity, renderer, previousPhase.name(), beganPhase);
                    if (nested) state.popEntityState();
                    else state.setCurrentEntity(previousEntity);
                }
            }
        } finally {
            if (--drawDepth == 0) outerEntityModel = false;
            DynamicMotion.endObject(motion);
            ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        }
    }

    private static void invoke(Draw draw, RenderManager manager, Render<Entity> renderer, Entity entity,
                                 double x, double y, double z, float yaw, float partialTicks, boolean outlines) {
        switch (draw) {
            case MODEL -> {
                if (outlines) {
                    drawRenderer(renderer, entity, x, y, z, yaw, partialTicks);
                } else {
                    TesrBrackets.renderEntity(renderer, entity, x, y, z, yaw, partialTicks);
                }
            }
            case EFFECTS -> renderer.doRenderShadowAndFire(entity, x, y, z, yaw, partialTicks);
            case MULTIPASS -> renderer.renderMultipass(entity, x, y, z, yaw, partialTicks);
            case BOUNDS -> ((RenderManagerBoundsAccess) manager).actinium$renderDebugBoundingBox(
                entity, x, y, z, yaw, partialTicks);
        }
    }

    static void drawRenderer(Render<?> renderer, Entity entity, double x, double y, double z,
                              float yaw, float partialTicks) {
        if (EntityIdHelper.isLightningBolt(entity) && IrisApiV0Impl.INSTANCE.isRenderingShadowPass()) {
            // RenderLightningBolt changes lighting, texturing and additive blending even on the shadow pass.
            final int depth = GLSMAttribStack.pushState(StateSet.BATCH);
            try {
                LIGHTNING.apply();
                try {
                    invokeRenderer(renderer, entity, x, y, z, yaw, partialTicks);
                } finally {
                    LIGHTNING.clear();
                }
            } finally {
                GLSMAttribStack.popStateTo(depth);
            }
        } else if (renderer instanceof RenderEntityItem && entity instanceof EntityItem item) {
            ItemIdManager.setItemId(item.getItem());
            DroppedItemInstancer.enterScope(item);
            try {
                invokeRenderer(renderer, entity, x, y, z, yaw, partialTicks);
            } finally {
                DroppedItemInstancer.exitScope();
                ItemIdManager.resetItemId();
            }
        } else {
            invokeRenderer(renderer, entity, x, y, z, yaw, partialTicks);
        }
    }

    @SuppressWarnings("unchecked")
    private static void invokeRenderer(Render<?> renderer, Entity entity, double x, double y, double z,
                                         float yaw, float partialTicks) {
        try (CaptureScope ignored = MinecraftRenderCaptures.entity(entity, renderer, "entity_renderer")) {
            ((Render<Entity>) renderer).doRender(entity, x, y, z, yaw, partialTicks);
        }
    }

    /** Runs a layer inline or records its exact renderer state for the deferred overlay. */
    public static void renderLayer(LivingEntityLayerAccess renderer, LayerRenderer<?> layer, EntityLivingBase entity,
                                    float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                                    float netHeadYaw, float headPitch, float scale) {
        final DeferredEntityOverlay.LayerAction action = DeferredEntityOverlay.beginLayer(renderer, layer, entity,
            limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
        if (action == DeferredEntityOverlay.LayerAction.SKIP) return;
        try {
            TesrBrackets.renderLayer(layer, entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks,
                netHeadYaw, headPitch, scale);
        } finally {
            if (action == DeferredEntityOverlay.LayerAction.RUN_SUPPRESSED) DeferredEntityOverlay.endLayer();
        }
    }
}
