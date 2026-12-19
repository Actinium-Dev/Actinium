package com.dhj.actinium.render.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.ProjectedShadowWriter;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowInstanceWriter;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowReceiver;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLightCache;
import com.gtnewhorizons.angelica.rendering.tesr.VanillaEntityEffects;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;

/** Reuses block positions and emits one instance per vanilla shadow receiver. */
public final class EntityShadowRendererImpl implements EntityShadowRenderer {
    private static final NamespacedId ENTITY_SHADOW = new NamespacedId("minecraft", "entity_shadow");
    private final MutableBlockPos receiver = new MutableBlockPos();

    @Override
    public void render(RenderManager manager, float shadowSize, Entity entity, double x, double y, double z,
                       float shadowAlpha, float partialTicks) {
        final PipelineManager pipelines = Iris.getPipelineManagerNullable();
        final WorldRenderingPipeline pipeline = pipelines == null ? null : pipelines.getPipelineNullable();
        if (pipeline != null && pipeline.shouldDisableVanillaEntityShadows()) return;

        if (pipeline instanceof DeferredWorldRenderingPipeline) {
            drawTagged(manager, shadowSize, entity, x, y, z, shadowAlpha, partialTicks);
        } else {
            draw(manager, shadowSize, entity, x, y, z, shadowAlpha, partialTicks);
        }
    }

    void drawTagged(RenderManager manager, float shadowSize, Entity entity, double x, double y, double z,
                    float shadowAlpha, float partialTicks) {
        // Both instances and streamed vertices capture the ID before their batch is flushed.
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.pushCurrentEntityAndItem();
        try {
            state.setCurrentNamedEntity(ENTITY_SHADOW);
            draw(manager, shadowSize, entity, x, y, z, shadowAlpha, partialTicks);
        } finally {
            state.popCurrentEntityAndItem();
        }
    }

    private void draw(RenderManager manager, float shadowSize, Entity entity, double x, double y, double z,
                      float shadowAlpha, float partialTicks) {
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        final ShadowInstanceWriter writer = ModelPartBatcher.INSTANCE.beginEntityShadow(manager.renderEngine);
        if (writer == null) {
            GLSMEnable.glEnable(GL11.GL_BLEND);
            manager.renderEngine.bindTexture(VanillaEntityEffects.SHADOW_TEXTURE);
            GLSMDepthStencilAlpha.glDepthMask(false);
        }
        final int first = writer != null ? writer.size() : 0;
        final Tessellator tessellator = writer == null ? Tessellator.getInstance() : null;
        final BufferBuilder vertices = tessellator != null ? tessellator.getBuffer() : null;
        if (vertices != null) vertices.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        try {
            float size = shadowSize;
            if (entity instanceof EntityLiving living) {
                size *= living.getRenderSizeModifier();
                if (living.isChild()) size *= 0.5F;
            }
            final double ex = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
            final double ey = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
            final double ez = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;
            sample(manager.world, writer, vertices, x, y, z, shadowAlpha, size, ex, ey, ez);
            if (writer != null) {
                ModelPartBatcher.INSTANCE.endEntityShadow(writer, first);
            } else if (!ModelPartBatcher.INSTANCE.queueEntityEffect((ITessellatorData) vertices,
                VanillaEntityEffects.SHADOW_TEXTURE, false, entity)) {
                tessellator.draw();
            }
        } finally {
            GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMDepthStencilAlpha.glDepthMask(true);
        }
    }

    void sample(World world, ShadowInstanceWriter writer, BufferBuilder vertices,
                double x, double y, double z, float shadowAlpha, float size, double ex, double ey, double ez) {
        if (writer instanceof ProjectedShadowWriter projected && projected.projectsReceivers()) {
            sampleProjected(world, projected, x, y, z, shadowAlpha, size, ex, ey, ez);
            return;
        }
        final int minX = MathHelper.floor(ex - size);
        final int maxX = MathHelper.floor(ex + size);
        final int minY = MathHelper.floor(ey - size);
        final int maxY = MathHelper.floor(ey);
        final int minZ = MathHelper.floor(ez - size);
        final int maxZ = MathHelper.floor(ez + size);
        final double ox = x - ex;
        final double oy = y - ey;
        final double oz = z - ez;
        final float[] brightness = world.provider.getLightBrightnessTable();
        for (int bz = minZ; bz <= maxZ; bz++) {
            for (int by = minY; by <= maxY; by++) {
                for (int bx = minX; bx <= maxX; bx++) {
                    receiver.setPos(bx, by, bz);
                    final ShadowReceiver sample = TesrLightCache.getShadowReceiver(world, receiver);
                    final AxisAlignedBB bounds = sample.bounds();
                    if (bounds == null) continue;
                    double alpha = (shadowAlpha - (y - (by + oy)) / 2.0D) * 0.5D * brightness[sample.light()];
                    if (alpha < 0.0D) continue;
                    if (alpha > 1.0D) alpha = 1.0D;
                    final double qx0 = bx + bounds.minX + ox;
                    final double qx1 = bx + bounds.maxX + ox;
                    final double qy = by + bounds.minY + oy + 0.015625D;
                    final double qz0 = bz + bounds.minZ + oz;
                    final double qz1 = bz + bounds.maxZ + oz;
                    final float u0 = (float) ((x - qx0) / 2.0D / size + 0.5D);
                    final float u1 = (float) ((x - qx1) / 2.0D / size + 0.5D);
                    final float v0 = (float) ((z - qz0) / 2.0D / size + 0.5D);
                    final float v1 = (float) ((z - qz1) / 2.0D / size + 0.5D);
                    if (writer != null) {
                        writer.quad((float) qx0, (float) qy, (float) qz0, (float) qx1, (float) qz1,
                            u0, v0, u1, v1, 0xFFFFFF | (int) ((float) alpha * 255.0F) << 24);
                    } else {
                        vertices.pos(qx0, qy, qz0).tex(u0, v0).color(1F, 1F, 1F, (float) alpha).endVertex();
                        vertices.pos(qx0, qy, qz1).tex(u0, v1).color(1F, 1F, 1F, (float) alpha).endVertex();
                        vertices.pos(qx1, qy, qz1).tex(u1, v1).color(1F, 1F, 1F, (float) alpha).endVertex();
                        vertices.pos(qx1, qy, qz0).tex(u1, v0).color(1F, 1F, 1F, (float) alpha).endVertex();
                    }
                }
            }
        }
    }

    private void sampleProjected(World world, ProjectedShadowWriter writer, double x, double y, double z,
                                 float alpha, float size, double ex, double ey, double ez) {
        final int anchorX = MathHelper.floor(ex);
        final int anchorY = MathHelper.floor(ey);
        final int anchorZ = MathHelper.floor(ez);
        writer.projection((float) x, (float) y, (float) z, (float) (ex - anchorX),
            (float) (ey - anchorY), (float) (ez - anchorZ), size, alpha);
        final int minX = MathHelper.floor(ex - size);
        final int maxX = MathHelper.floor(ex + size);
        final int minY = MathHelper.floor(ey - size);
        final int maxY = MathHelper.floor(ey);
        final int minZ = MathHelper.floor(ez - size);
        final int maxZ = MathHelper.floor(ez + size);
        final float[] brightness = world.provider.getLightBrightnessTable();
        for (int bz = minZ; bz <= maxZ; bz++) {
            for (int by = minY; by <= maxY; by++) {
                for (int bx = minX; bx <= maxX; bx++) {
                    receiver.setPos(bx, by, bz);
                    final ShadowReceiver sample = TesrLightCache.getShadowReceiver(world, receiver);
                    final AxisAlignedBB bounds = sample.bounds();
                    if (bounds == null) continue;
                    writer.receiver((float) ((bx - anchorX) + bounds.minX),
                        (float) ((by - anchorY) + bounds.minY), (float) ((bz - anchorZ) + bounds.minZ),
                        (float) ((bx - anchorX) + bounds.maxX), (float) ((bz - anchorZ) + bounds.maxZ),
                        by - anchorY, brightness[sample.light()]);
                }
            }
        }
    }
}
