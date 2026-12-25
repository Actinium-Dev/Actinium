package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.mitchej123.lwjgl.GLExtension;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Checks the actual level-zero storage of addon-owned input and presentation images. */
final class WorldTexture {
    private WorldTexture() {}

    /** A sampler2D cannot read integer images and depth-only attachments have no color channel. */
    static void requireRed(int texture, RenderSize size, String name) {
        int type = requireParameter(texture, size, name, GL30.GL_TEXTURE_RED_TYPE);
        if (type == GL11.GL_INT || type == GL11.GL_UNSIGNED_INT || type == GL11.GL_NONE) {
            throw new IllegalArgumentException(name + " requires a floating-point or normalized red channel");
        }
    }

    static int require(int texture, RenderSize size, String name) {
        return requireParameter(texture, size, name, GL11.GL_TEXTURE_INTERNAL_FORMAT);
    }

    private static int requireParameter(int texture, RenderSize size, String name, int parameter) {
        if (texture <= 0 || !GLSMTextures.glIsTexture(texture)) {
            throw new IllegalArgumentException(name + " is not a texture");
        }
        // Native interop allocations can bypass GLSM. A failed bind would leave the previous image selected.
        boolean direct = LWJGL.isOpenGLVersionSupported(4, 5) || LWJGL.isExtensionSupported(GLExtension.ARB_direct_state_access);
        if (direct) {
            if (RENDER_BACKEND.getTextureParameteri(texture, GL11.GL_TEXTURE_2D, GL45.GL_TEXTURE_TARGET) != GL11.GL_TEXTURE_2D) {
                throw new IllegalArgumentException(name + " must be a GL_TEXTURE_2D");
            }
        } else {
            var info = TextureInfoCache.INSTANCE.peekInfo(texture);
            if (info == null || info.getTarget() != GL11.GL_TEXTURE_2D) {
                throw new IllegalArgumentException(name + " must be a GL_TEXTURE_2D bound through GLSM on this driver");
            }
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        }
        if (level(texture, direct, GL11.GL_TEXTURE_WIDTH) != size.width()
            || level(texture, direct, GL11.GL_TEXTURE_HEIGHT) != size.height()) {
            throw new IllegalArgumentException(name + " must be " + size.width() + " x " + size.height());
        }
        return level(texture, direct, parameter);
    }

    private static int level(int texture, boolean direct, int key) {
        return direct ? RENDER_BACKEND.getTextureLevelParameteri(texture, 0, key)
            : RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, key);
    }
}
