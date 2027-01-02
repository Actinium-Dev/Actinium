package net.coderbot.iris.gl.framebuffer;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

public final class MinecraftFramebufferHelper {
    private MinecraftFramebufferHelper() {
    }

    public static void bindMainFramebuffer(boolean setViewport) {
        bindMinecraftFramebuffer(Minecraft.getMinecraft().getFramebuffer(), setViewport);
    }

    /** Only a full, opaque framebuffer copy can replace the vanilla textured quad. */
    public static boolean tryPresent(Framebuffer source, int width, int height, boolean disableBlend) {
        if (!disableBlend || width != source.framebufferWidth || height != source.framebufferHeight
                || width != source.framebufferTextureWidth || height != source.framebufferTextureHeight
                || !GLSMFramebuffer.tryShowTexture(source.framebufferTexture)) return false;
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.glColorMask(true, true, true, true);
        return true;
    }

    public static void bindWorldFramebuffer(boolean setViewport) {
        bindMinecraftFramebuffer(WorldViewBridge.framebuffer(), setViewport);
    }

    private static void bindMinecraftFramebuffer(Framebuffer target, boolean setViewport) {
        if (!OpenGlHelper.isFramebufferEnabled()) {
            return;
        }
        // Vanilla binds can redirect to the active world target or an open translucency layer.
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.framebufferObject);
        if (target.framebufferObject == 0) {
            restoreDefaultFramebufferBuffers();
        } else {
            restoreMinecraftFramebufferBuffers();
        }
        if (setViewport) {
            GLSMRasterizer.glViewport(0, 0, target.framebufferWidth, target.framebufferHeight);
        }
    }

    public static void restoreMainFramebuffer(boolean setViewport) {
        // The splash drawable shares textures and programs, but not Minecraft's framebuffer.
        if (GLStateManager.isPrimaryContext()) bindMainFramebuffer(setViewport);
        else GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        resetDrawState();
    }

    public static void restoreWorldFramebuffer(boolean setViewport) {
        bindWorldFramebuffer(setViewport);
        resetDrawState();
    }

    private static void resetDrawState() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    public static void restoreMinecraftFramebufferBuffers() {
        GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
    }

    public static void restoreDefaultFramebufferBuffers() {
        // Single-buffered drawables have no back buffer. Keep the display's initial selections.
        GLSMFramebuffer.glDrawBuffer(GLStateManager.DEFAULT_DRAW_BUFFER);
        GLSMFramebuffer.glReadBuffer(GLStateManager.DEFAULT_READ_BUFFER);
    }

    public static void bindDefaultFramebuffer() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        restoreDefaultFramebufferBuffers();
    }
}
