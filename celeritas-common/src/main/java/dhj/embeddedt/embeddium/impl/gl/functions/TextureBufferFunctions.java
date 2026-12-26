package dhj.embeddedt.embeddium.impl.gl.functions;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.mitchej123.lwjgl.GLExtension;
import com.mitchej123.lwjgl.GL31;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Provides the texture buffer entry point supported by the active OpenGL context.
 */
public enum TextureBufferFunctions {
    CORE {
        @Override
        public void texBuffer(int target, int internalFormat, GlBuffer buffer) {
            LWJGL.glTexBuffer(target, internalFormat, buffer.handle());
        }
    },
    ARB {
        @Override
        public void texBuffer(int target, int internalFormat, GlBuffer buffer) {
            LWJGL.glTexBufferARB(target, internalFormat, buffer.handle());
        }
    },
    EXT {
        @Override
        public void texBuffer(int target, int internalFormat, GlBuffer buffer) {
            LWJGL.glTexBufferEXT(target, internalFormat, buffer.handle());
        }
    },
    NONE {
        @Override
        public void texBuffer(int target, int internalFormat, GlBuffer buffer) {
            throw new UnsupportedOperationException("Texture buffers are not supported");
        }
    };

    public abstract void texBuffer(int target, int internalFormat, GlBuffer buffer);

    public boolean isSupported() {
        return this != NONE;
    }

    public int queryMaxTexels() {
        return this.isSupported() ? GLSMQueries.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE) : 0;
    }

    public static TextureBufferFunctions pickBest(RenderDevice device) {
        if (!RenderSystem.isOpenGL()) return NONE;
        if (!LWJGL.isOpenGLVersionSupported(3, 2)
                && !LWJGL.isExtensionSupported(GLExtension.EXT_texture_buffer_object)) {
            return NONE;
        }

        if (LWJGL.isOpenGLVersionSupported(3, 1)) {
            return CORE;
        }
        if (LWJGL.isExtensionSupported(GLExtension.ARB_texture_buffer_object)) {
            return ARB;
        }
        if (LWJGL.isExtensionSupported(GLExtension.EXT_texture_buffer_object)) {
            return EXT;
        }
        return NONE;
    }
}
