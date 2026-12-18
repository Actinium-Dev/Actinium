package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class WorldFramebufferAttachments implements AutoCloseable {
    private final WorldTarget world;
    private final WorldRenderTarget source;
    private int outputFramebuffer;

    WorldFramebufferAttachments(RenderSize size, int colorFormat, int depthFormat, int nativeColor) {
        DepthBufferFormat format = DepthBufferFormat.fromGlEnum(depthFormat);
        if (format == null) throw new IllegalStateException("Unsupported native depth format: " + depthFormat);
        source = new WorldRenderTarget(size, size, colorFormat);
        world = new WorldTarget(size, format.isCombinedStencil());
        try {
            world.framebufferTexture = GLSMTextures.glGenTextures();
            defineTexture(world.framebufferTexture, size, colorFormat, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            world.depthTexture = GLSMTextures.glGenTextures();
            // Iris names these accessors in reverse order relative to glTexImage2D.
            int pixelFormat = format.getGlType();
            int pixelType = format.getGlFormat();
            defineTexture(world.depthTexture, size, depthFormat, pixelFormat, pixelType);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);

            world.framebufferObject = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, world.framebufferObject);
            attach(GL30.GL_COLOR_ATTACHMENT0, world.framebufferTexture);
            attach(GL30.GL_DEPTH_ATTACHMENT, world.depthTexture);
            if (world.isStencilEnabled()) attach(GL30.GL_STENCIL_ATTACHMENT, world.depthTexture);
            checkComplete();

            replaceOutput(nativeColor);
        } catch (RuntimeException | Error failure) {
            try {
                close();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    static int textureFormat(int texture) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        return RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
    }

    private static void defineTexture(int texture, RenderSize size, int internalFormat, int format, int type) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, size.width(), size.height(), 0,
                format, type, (ByteBuffer) null);
    }

    private static void attach(int attachment, int texture) {
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }

    private static void checkComplete() {
        int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Incomplete world rendering framebuffer: 0x" + Integer.toHexString(status));
        }
    }

    WorldTarget world() {
        return world;
    }

    WorldRenderTarget source() {
        return source;
    }

    int outputFramebuffer() {
        return outputFramebuffer;
    }

    void replaceOutput(int nativeColor) {
        // The callback can write the native color without binding the native depth or stencil.
        int replacement = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, replacement);
            attach(GL30.GL_COLOR_ATTACHMENT0, nativeColor);
            checkComplete();
        } catch (RuntimeException | Error failure) {
            try {
                GLSMFramebuffer.glDeleteFramebuffers(replacement);
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        if (outputFramebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(outputFramebuffer);
        outputFramebuffer = replacement;
    }

    @Override
    public void close() {
        if (outputFramebuffer != 0) {
            GLSMFramebuffer.glDeleteFramebuffers(outputFramebuffer);
            outputFramebuffer = 0;
        }
        world.deleteFramebuffer();
    }

    static final class WorldTarget extends Framebuffer implements IRenderTargetExt {
        private final boolean stencil;
        private int depthTexture;
        private int attachmentVersion;

        private WorldTarget(RenderSize size, boolean stencil) {
            super(size.width(), size.height(), true);
            this.stencil = stencil;
            this.framebufferFilter = GL11.GL_NEAREST;
        }

        @Override
        public void createBindFramebuffer(int width, int height) {
            // The superclass constructor dispatches here before the world attachments are allocated.
            if (framebufferObject != -1 || attachmentVersion != 0) {
                throw new IllegalStateException("World target storage is owned by WorldFramebuffer");
            }
            framebufferWidth = framebufferTextureWidth = width;
            framebufferHeight = framebufferTextureHeight = height;
        }

        @Override
        public void bindFramebuffer(boolean setViewport) {
            WorldFramebuffer.bindNative(this, setViewport);
        }

        @Override
        public boolean isStencilEnabled() {
            return stencil;
        }

        @Override
        public boolean enableStencil() {
            return stencil;
        }

        @Override
        public void deleteFramebuffer() {
            if (framebufferObject > 0) GLSMFramebuffer.glDeleteFramebuffers(framebufferObject);
            if (framebufferTexture > 0) GLSMTextures.glDeleteTextures(framebufferTexture);
            if (depthTexture > 0) GLSMTextures.glDeleteTextures(depthTexture);
            framebufferObject = framebufferTexture = -1;
            depthTexture = 0;
            attachmentVersion++;
        }

        @Override
        public int iris$getDepthBufferVersion() {
            return attachmentVersion;
        }

        @Override
        public int iris$getColorBufferVersion() {
            return attachmentVersion;
        }

        @Override
        public int iris$getDepthTextureId() {
            return depthTexture;
        }
    }
}
