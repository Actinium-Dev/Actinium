package com.dhj.actinium.gui.rso.compat;

import com.dhj.actinium.gui.svg.SvgIcon;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/** Adapts Reese's Sodium Options drawing to Minecraft 1.12.2 GUI primitives. */
public final class GuiGraphicsExtractor {

    private int scaleFactor;
    private int batchDepth;
    private GuiPrimitiveBatch primitives;

    /** Opens a GUI extraction scope whose adjacent compatible primitives share a draw. */
    public void beginBatch() {
        if (batchDepth++ == 0) scaleFactor = 0;
    }

    /** Consumes the outer extraction scope before subsequent immediate GUI rendering. */
    public void endBatch() {
        if (batchDepth == 0) throw new IllegalStateException("GUI batch scope is not open");
        if (--batchDepth == 0) flush();
    }

    /** Consumes pending primitives before an operation observes or changes rendering state. */
    public void flush() {
        if (primitives != null) primitives.flush();
    }

    /** Keeps immediate custom rendering between the surrounding extracted primitives. */
    public void callback(Runnable action) {
        if (primitives != null) primitives.callback(action);
        else {
            try {
                action.run();
            } finally {
                flush();
            }
        }
    }

    private void quad(int pipeline, ResourceLocation texture, float x1, float y1, float x2, float y2,
        float u1, float v1, float u2, float v2, int color) {
        if (primitives == null) primitives = new GuiPrimitiveBatch(new GuiPrimitiveBatchRendererImpl());
        final var scissor = GLSMRasterizer.getScissorState();
        primitives.add(pipeline, texture, GLSMFramebuffer.getDrawFramebuffer(), GLSMRasterizer.getScissorTest().isEnabled(),
            scissor.x, scissor.y, scissor.width, scissor.height, x1, y1, x2, y2, u1, v1, u2, v2, color);
    }

    private int scaleFactor() {
        if (scaleFactor == 0) {
            scaleFactor = new ScaledResolution(Minecraft.getMinecraft()).getScaleFactor();
        }
        return scaleFactor;
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        fill(0, x1, y1, x2, y2, color);
    }

    public void fill(int pipeline, int x1, int y1, int x2, int y2, int color) {
        if (batchDepth == 0) {
            Gui.drawRect(x1, y1, x2, y2, color);
            return;
        }
        quad(pipeline, null, Math.max(x1, x2), Math.max(y1, y2), Math.min(x1, x2), Math.min(y1, y2),
            0, 0, 0, 0, color);
    }

    public void text(Font font, String text, int x, int y, int color) {
        this.text(font, text, x, y, color, false);
    }

    public void text(Font font, String text, int x, int y, int color, boolean shadow) {
        this.drawText(font, text, x, y, color, shadow);
    }

    public void text(Font font, Component text, int x, int y, int color) {
        this.text(font, text, x, y, color, false);
    }

    public void text(Font font, Component text, int x, int y, int color, boolean shadow) {
        Style rgbStyle = text.rgbStyle();
        if (rgbStyle != null && rgbStyle.rgbColor() != null) {
            // The 1.12.2 renderer cannot express arbitrary RGB inside legacy
            // formatting codes; pass the color through the draw color instead.
            this.drawText(font, text.getString(), x, y, rgbStyle.rgbColor(), shadow);
        } else {
            this.drawText(font, text.getFormattedString(), x, y, color, shadow);
        }
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color) {
        this.text(font, text, x, y, color, false);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow) {
        Style style = text.style();
        if (style != null && style.rgbColor() != null) {
            this.drawText(font, text.getString(), x, y, style.rgbColor(), shadow);
        } else {
            this.drawText(font, style != null && style != Style.EMPTY
                    ? style.legacyPrefix() + style.legacyFlags() + text.getString()
                    : text.getString(), x, y, color, shadow);
        }
    }

    public void centeredText(Font font, Component text, int x, int y, int color) {
        int width = font.width(text);
        this.text(font, text, x - width / 2, y, color);
    }

    public void blit(ResourceLocation texture, int x, int y, float u, float v, int width, int height,
                     int textureWidth, int textureHeight) {
        this.blit(texture, x, y, u, v, width, height, textureWidth, textureHeight, 0xFFFFFFFF);
    }

    public void blit(SvgIcon icon, int x, int y, int width, int height, int color) {
        flush();
        int scale = scaleFactor();
        ResourceLocation texture = icon.texture(width * scale, height * scale);
        if (texture != null) {
            this.blit(texture, x, y, 0.0F, 0.0F, width, height, width, height, color);
        }
    }

    public void blit(ResourceLocation texture, int x, int y, float u, float v, int width, int height,
                     int textureWidth, int textureHeight, int color) {
        if (batchDepth != 0) {
            final float uScale = 1.0F / textureWidth;
            final float vScale = 1.0F / textureHeight;
            quad(0, texture, x, y, x + width, y + height, u * uScale, v * vScale,
                (u + width) * uScale, (v + height) * vScale, color);
            return;
        }
        boolean blendWasEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        float red = (color >> 16 & 255) / 255.0F;
        float green = (color >> 8 & 255) / 255.0F;
        float blue = (color & 255) / 255.0F;
        float alpha = (color >> 24 & 255) / 255.0F;
        GlStateManager.color(red, green, blue, alpha);
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        Gui.drawModalRectWithCustomSizedTexture(x, y, u, v, width, height, textureWidth, textureHeight);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        if (!blendWasEnabled) {
            GlStateManager.disableBlend();
        }
    }

    public void enableScissor(int x, int y, int width, int height) {
        Minecraft mc = Minecraft.getMinecraft();
        int scale = scaleFactor();
        enableFramebufferScissor(x * scale, mc.displayHeight - (y + height) * scale, width * scale, height * scale);
    }

    /** Uses framebuffer coordinates for both parent and child clipping regions. */
    void enableFramebufferScissor(int x, int y, int width, int height) {
        flush();
        GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
        if (GLSMRasterizer.getScissorTest().isEnabled()) {
            var parent = GLSMRasterizer.getScissorState();
            int right = Math.min(x + width, parent.x + parent.width);
            int top = Math.min(y + height, parent.y + parent.height);
            x = Math.max(x, parent.x);
            y = Math.max(y, parent.y);
            width = Math.max(0, right - x);
            height = Math.max(0, top - y);
        }
        GLSMRasterizer.enableScissorTest();
        GLSMRasterizer.glScissor(x, y, width, height);
    }

    public void disableScissor() {
        flush();
        GLSMAttribStack.glPopAttrib();
    }

    /** Requests a cursor shape; a no-op on 1.12.2 which has no cursor API. */
    public void requestCursor(int cursorType) {
    }

    private void drawText(Font font, String text, int x, int y, int color, boolean shadow) {
        flush();
        boolean blendWasEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        font.getDelegate().drawString(text, x, y, color, shadow);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        if (!blendWasEnabled) {
            GlStateManager.disableBlend();
        }
    }
}
