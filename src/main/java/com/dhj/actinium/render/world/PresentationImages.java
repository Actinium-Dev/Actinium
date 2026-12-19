package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.IntBuffer;
import java.util.Objects;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Owns the HUD-free world snapshot used by frame generation presentation. */
public final class PresentationImages implements AutoCloseable {
    private static final int COLOR_FORMAT = GL11.GL_RGBA;
    private static final int COLOR_TYPE = GL11.GL_UNSIGNED_BYTE;

    private int hudlessTexture;
    private int width;
    private int height;
    private boolean closed;

    /** Captures the native color attachment of the supplied main framebuffer. */
    public void capture(Framebuffer main) {
        requireOpen();
        Objects.requireNonNull(main, "main");
        final TextureSize source = validateMainFramebuffer(main);
        final SavedState saved = SavedState.capture();
        int temporaryFramebuffer = 0;
        int nextTexture = 0;
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            temporaryFramebuffer = GLSMFramebuffer.glGenFramebuffers();
            nextTexture = GLSMTextures.glGenTextures();
            defineSnapshotTexture(nextTexture, source);

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.framebufferObject);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            requireComplete(GL30.GL_READ_FRAMEBUFFER, "main framebuffer");

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, temporaryFramebuffer);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, nextTexture, 0);
            GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            requireComplete(GL30.GL_DRAW_FRAMEBUFFER, "snapshot framebuffer");
            GLSMFramebuffer.glBlitFramebuffer(0, 0, source.width(), source.height(),
                    0, 0, source.width(), source.height(), GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);

            detachColorAttachment(GL30.GL_DRAW_FRAMEBUFFER);
            GLSMFramebuffer.glDeleteFramebuffers(temporaryFramebuffer);
            temporaryFramebuffer = 0;
            replaceSnapshot(nextTexture, source);
            nextTexture = 0;
        } catch (RuntimeException | Error failure) {
            if (temporaryFramebuffer != 0) {
                detachColorAttachment(GL30.GL_DRAW_FRAMEBUFFER);
                GLSMFramebuffer.glDeleteFramebuffers(temporaryFramebuffer);
            }
            if (nextTexture != 0) GLSMTextures.glDeleteTextures(nextTexture);
            throw failure;
        } finally {
            saved.restore();
        }
    }

    /** Returns the owned 2D texture containing the latest HUD-free snapshot. */
    public int hudlessTexture() {
        requireOpen();
        if (hudlessTexture == 0) throw new IllegalStateException("No HUD-free frame has been captured");
        return hudlessTexture;
    }

    /** Blits an addon-owned texture to the window backbuffer without swapping buffers. */
    public void draw(int texture, RenderSize size) {
        requireOpen();
        Objects.requireNonNull(size, "size");
        validateExternalTexture(texture, size);
        final SavedState saved = SavedState.capture();
        int temporaryFramebuffer = 0;
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            temporaryFramebuffer = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, temporaryFramebuffer);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture, 0);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            requireComplete(GL30.GL_READ_FRAMEBUFFER, "generation-frame framebuffer");

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            MinecraftFramebufferHelper.restoreDefaultFramebufferBuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, temporaryFramebuffer);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GLSMFramebuffer.glBlitFramebuffer(0, 0, size.width(), size.height(),
                    0, 0, size.width(), size.height(), GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);

            detachColorAttachment(GL30.GL_READ_FRAMEBUFFER);
            GLSMFramebuffer.glDeleteFramebuffers(temporaryFramebuffer);
            temporaryFramebuffer = 0;
        } catch (RuntimeException | Error failure) {
            if (temporaryFramebuffer != 0) {
                detachColorAttachment(GL30.GL_READ_FRAMEBUFFER);
                GLSMFramebuffer.glDeleteFramebuffers(temporaryFramebuffer);
            }
            throw failure;
        } finally {
            saved.restore();
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (hudlessTexture != 0) {
            GLSMTextures.glDeleteTextures(hudlessTexture);
            hudlessTexture = 0;
        }
        width = 0;
        height = 0;
    }

    private void replaceSnapshot(int texture, TextureSize size) {
        if (hudlessTexture != 0) GLSMTextures.glDeleteTextures(hudlessTexture);
        hudlessTexture = texture;
        width = size.width();
        height = size.height();
    }

    private static void defineSnapshotTexture(int texture, TextureSize size) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12_CLAMP_TO_EDGE);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size.width(), size.height(), 0,
                COLOR_FORMAT, COLOR_TYPE, (java.nio.ByteBuffer) null);
    }

    private static final int GL12_CLAMP_TO_EDGE = 0x812F;

    private static TextureSize validateMainFramebuffer(Framebuffer main) {
        if (main.framebufferObject <= 0 || main.framebufferTexture <= 0) {
            throw new IllegalArgumentException("The main framebuffer has no native color attachment");
        }
        if (!GLSMTextures.glIsTexture(main.framebufferTexture)) {
            throw new IllegalArgumentException("The main framebuffer color attachment is not a texture");
        }
        final TextureSize textureSize = queryTextureSize(main.framebufferTexture);
        if (textureSize.width() != main.framebufferTextureWidth || textureSize.height() != main.framebufferTextureHeight
                || main.framebufferTextureWidth <= 0 || main.framebufferTextureHeight <= 0) {
            throw new IllegalArgumentException("The main framebuffer color attachment has invalid dimensions");
        }
        return textureSize;
    }

    private static void validateExternalTexture(int texture, RenderSize size) {
        if (texture <= 0 || !GLSMTextures.glIsTexture(texture)) {
            throw new IllegalArgumentException("The generated frame texture is not a valid texture");
        }
        final TextureSize textureSize = queryTextureSize(texture);
        if (textureSize.width() != size.width() || textureSize.height() != size.height()) {
            throw new IllegalArgumentException("The generated frame texture dimensions do not match the render size");
        }
        final int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture, 0);
            GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            requireComplete(GL30.GL_FRAMEBUFFER, "generation-frame texture");
        } finally {
            detachColorAttachment(GL30.GL_FRAMEBUFFER);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        }
    }

    private static TextureSize queryTextureSize(int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        final int width = RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        final int height = RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("The texture has no complete level zero image");
        return new TextureSize(width, height);
    }

    private static void requireComplete(int target, String description) {
        final int status = GLSMFramebuffer.glCheckFramebufferStatus(target);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException(description + " is incomplete: 0x" + Integer.toHexString(status));
        }
    }

    private static void detachColorAttachment(int target) {
        GLSMFramebuffer.glFramebufferTexture2D(target, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Presentation images are closed");
    }

    private record TextureSize(int width, int height) {}

    private record SavedState(int drawFramebuffer, int readFramebuffer, int drawBuffer, int readBuffer,
                              int viewportX, int viewportY, int viewportWidth, int viewportHeight,
                              int scissorX, int scissorY, int scissorWidth, int scissorHeight,
                              boolean scissorEnabled, int activeTextureUnit, int activeTextureBinding,
                              int unitZeroBinding) {
        static SavedState capture() {
            final int[] viewport = new int[4];
            final int[] scissor = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
            final int activeUnit = GLSMTextures.getActiveTextureUnit();
            final int activeBinding = GLSMTextures.getBoundTextureForServerState(activeUnit);
            final int unitZeroBinding = activeUnit == 0 ? activeBinding : GLSMTextures.getBoundTextureForServerState(0);
            return new SavedState(GLSMFramebuffer.getDrawFramebuffer(), GLSMFramebuffer.getReadFramebuffer(),
                    GL11.glGetInteger(GL11.GL_DRAW_BUFFER), GL11.glGetInteger(GL11.GL_READ_BUFFER),
                    viewport[0], viewport[1], viewport[2], viewport[3], scissor[0], scissor[1], scissor[2], scissor[3],
                    GL11.glIsEnabled(GL11.GL_SCISSOR_TEST), activeUnit, activeBinding, unitZeroBinding);
        }

        void restore() {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            if (drawFramebuffer == 0) MinecraftFramebufferHelper.restoreDefaultFramebufferBuffers();
            GLSMFramebuffer.glDrawBuffer(drawBuffer);
            GLSMFramebuffer.glReadBuffer(readBuffer);
            GLSMRasterizer.glViewport(viewportX, viewportY, viewportWidth, viewportHeight);
            GLSMRasterizer.glScissor(scissorX, scissorY, scissorWidth, scissorHeight);
            if (scissorEnabled) GLSMRasterizer.enableScissorTest();
            else GLSMRasterizer.disableScissorTest();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, unitZeroBinding);
            if (activeTextureUnit != 0) {
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + activeTextureUnit);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, activeTextureBinding);
            }
        }
    }
}