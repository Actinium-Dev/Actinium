package com.dhj.actinium.gui.rso.compat;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Draws adjacent GUI quads through the existing Minecraft tessellator upload path. */
final class GuiPrimitiveBatchRendererImpl implements GuiPrimitiveBatch.Sink {
    @Override
    public void draw(int pipeline, ResourceLocation texture, int target, boolean scissor,
        int scissorX, int scissorY, int scissorWidth, int scissorHeight,
        float[] quads, int[] colors, int count) {
        final int previousTarget = GLSMFramebuffer.getDrawFramebuffer();
        final boolean previousScissor = GLSMRasterizer.getScissorTest().isEnabled();
        final var clip = GLSMRasterizer.getScissorState();
        final int previousX = clip.x, previousY = clip.y, previousWidth = clip.width, previousHeight = clip.height;
        if (previousTarget != target) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
        applyScissor(scissor, scissorX, scissorY, scissorWidth, scissorHeight);
        try {
            final boolean textured = texture != null;
            final boolean blendWasEnabled = GLSMBlend.getBlendMode().isEnabled();
            GLSMBlend.enableBlend();
            GLSMBlend.defaultBlendFunc();
            if (textured) Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            else GLSMTextures.disableTexture();
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            final Tessellator tessellator = Tessellator.getInstance();
            final BufferBuilder buffer = tessellator.getBuffer();
            buffer.begin(GL11.GL_QUADS, textured ? DefaultVertexFormats.POSITION_TEX_COLOR : DefaultVertexFormats.POSITION_COLOR);
            for (int i = 0; i < count; i++) {
                final int offset = i * 8;
                final int color = colors[i];
                final int red = color >> 16 & 255, green = color >> 8 & 255, blue = color & 255, alpha = color >>> 24;
                final float x1 = quads[offset], y1 = quads[offset + 1], x2 = quads[offset + 2], y2 = quads[offset + 3];
                if (textured) {
                    final float u1 = quads[offset + 4], v1 = quads[offset + 5], u2 = quads[offset + 6], v2 = quads[offset + 7];
                    buffer.pos(x1, y2, 0).tex(u1, v2).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x2, y2, 0).tex(u2, v2).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x2, y1, 0).tex(u2, v1).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x1, y1, 0).tex(u1, v1).color(red, green, blue, alpha).endVertex();
                } else {
                    buffer.pos(x1, y2, 0).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x2, y2, 0).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x2, y1, 0).color(red, green, blue, alpha).endVertex();
                    buffer.pos(x1, y1, 0).color(red, green, blue, alpha).endVertex();
                }
            }
            tessellator.draw();
            if (textured) {
                GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
                if (!blendWasEnabled) GLSMBlend.disableBlend();
            } else {
                final int last = colors[count - 1];
                GLSMCurrentAttribs.glColor4f((last >> 16 & 255) / 255.0F, (last >> 8 & 255) / 255.0F,
                    (last & 255) / 255.0F, (last >>> 24) / 255.0F);
                GLSMTextures.enableTexture();
                GLSMBlend.disableBlend();
            }
        } finally {
            applyScissor(previousScissor, previousX, previousY, previousWidth, previousHeight);
            if (previousTarget != target) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousTarget);
        }
    }

    private static void applyScissor(boolean enabled, int x, int y, int width, int height) {
        final var current = GLSMRasterizer.getScissorState();
        if (current.x != x || current.y != y || current.width != width || current.height != height) {
            GLSMRasterizer.glScissor(x, y, width, height);
        }
        if (enabled) GLSMRasterizer.enableScissorTest();
        else GLSMRasterizer.disableScissorTest();
    }
}
