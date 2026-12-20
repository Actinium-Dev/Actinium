package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.Objects;
import java.util.function.Consumer;

/** Owns the world attachments and presents one rendered view to Minecraft's native framebuffer. */
public final class WorldFramebuffer implements WorldFrameTargets, AutoCloseable {
    private WorldFramebufferAttachments attachments;
    private NativeImage color;
    private NativeImage depth;
    private Framebuffer main;
    private WorldRenderTarget output;
    private boolean presenting;

    @Override
    public void begin(Framebuffer main, RenderSize input) {
        Objects.requireNonNull(main, "main");
        Objects.requireNonNull(input, "input");
        if (this.main != null) throw new IllegalStateException("A world framebuffer frame is already open");
        if (main.framebufferObject <= 0 || main.framebufferTexture <= 0 || !main.useDepth
                || !(main instanceof IRenderTargetExt ext) || ext.iris$getDepthTextureId() <= 0) {
            throw new IllegalStateException("The native framebuffer must have sampleable color and depth attachments");
        }

        int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
        int previousRead = GLSMFramebuffer.getReadFramebuffer();
        try {
            updateAttachments(main, ext, input);
            WorldRenderTarget nativeTarget = describeNativeTarget(main, color.format());
            clearWorld();
            GLSMRasterizer.glViewport(0, 0, input.width(), input.height());
            output = nativeTarget;
            this.main = main;
        } catch (RuntimeException | Error failure) {
            try {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static WorldRenderTarget describeNativeTarget(Framebuffer main, int colorFormat) {
        return new WorldRenderTarget(new RenderSize(main.framebufferWidth, main.framebufferHeight),
                new RenderSize(main.framebufferTextureWidth, main.framebufferTextureHeight), colorFormat);
    }

    private void updateAttachments(Framebuffer main, IRenderTargetExt ext, RenderSize input) {
        int colorId = main.framebufferTexture;
        int depthId = ext.iris$getDepthTextureId();
        int colorVersion = ext.iris$getColorBufferVersion();
        int depthVersion = ext.iris$getDepthBufferVersion();
        boolean colorChanged = color == null || !color.matches(main, colorId, colorVersion);
        boolean depthChanged = depth == null || !depth.matches(main, depthId, depthVersion);
        if (!colorChanged && !depthChanged && attachments.source().size().equals(input)) return;

        int state = GLSMAttribStack.getAttribDepth();
        GLSMAttribStack.pushState(GL11.GL_TEXTURE_BIT);
        try {
            NativeImage nextColor = colorChanged ? NativeImage.query(main, colorId, colorVersion) : color;
            NativeImage nextDepth = depthChanged ? NativeImage.query(main, depthId, depthVersion) : depth;
            WorldFramebufferAttachments replacement = new WorldFramebufferAttachments(
                    input, nextColor.format(), nextDepth.format(), colorId);
            WorldFramebufferAttachments previous = attachments;
            attachments = replacement;
            color = nextColor;
            depth = nextDepth;
            if (previous != null) previous.close();
        } finally {
            GLSMAttribStack.popStateTo(state);
        }
    }

    private void clearWorld() {
        int state = GLSMAttribStack.getAttribDepth();
        GLSMAttribStack.pushState(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT
                | GL11.GL_SCISSOR_BIT);
        try {
            Framebuffer world = attachments.world();
            bindNative(world, false);
            GLSMRasterizer.disableScissorTest();
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMBlend.glClearColor(world.framebufferColor[0], world.framebufferColor[1],
                    world.framebufferColor[2], world.framebufferColor[3]);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            int mask = GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT;
            if (world.isStencilEnabled()) {
                GLSMDepthStencilAlpha.glStencilMask(-1);
                GLSMDepthStencilAlpha.glClearStencil(0);
                mask |= GL11.GL_STENCIL_BUFFER_BIT;
            }
            GLSMFramebuffer.glClear(mask);
        } finally {
            GLSMAttribStack.popStateTo(state);
        }
    }

    @Override
    public Framebuffer target() {
        requireOpen();
        return attachments.world();
    }

    @Override
    public WorldRenderTarget source() {
        requireOpen();
        return attachments.source();
    }

    @Override
    public WorldRenderTarget output() {
        requireOpen();
        return output;
    }

    @Override
    public OpenGlFrame openGl() {
        requireOpen();
        return new OpenGlFrame(attachments.world().framebufferTexture, attachments.world().iris$getDepthTextureId(),
            main.framebufferTexture, attachments.outputFramebuffer());
    }

    @Override
    public void present(Consumer<OpenGlFrame> callback) {
        requireOpen();
        Objects.requireNonNull(callback, "callback");
        if (presenting) throw new IllegalStateException("World framebuffer presentation is already in progress");
        IRenderTargetExt ext = (IRenderTargetExt) main;
        boolean colorChanged = !color.matches(main, main.framebufferTexture, ext.iris$getColorBufferVersion());
        boolean depthChanged = !depth.matches(main, ext.iris$getDepthTextureId(), ext.iris$getDepthBufferVersion());
        boolean canCopyDepth = !depthChanged && main.framebufferObject > 0;
        boolean canCopyColor = !colorChanged && main.framebufferObject > 0;
        presenting = true;
        Throwable failure = null;
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            if (main.framebufferObject <= 0 || main.framebufferTexture <= 0 || ext.iris$getDepthTextureId() <= 0) {
                throw new IllegalStateException("The native framebuffer lost its attachments during world rendering");
            }
            if (colorChanged) refreshOutputColor();
            canCopyColor = true;
            if (depthChanged) requireCompatibleOutputDepth(ext.iris$getDepthTextureId());
            canCopyDepth = true;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, attachments.outputFramebuffer());
            MinecraftFramebufferHelper.restoreMinecraftFramebufferBuffers();
            GLSMRasterizer.glViewport(0, 0, output.size().width(), output.size().height());
            callback.accept(openGl());
        } catch (RuntimeException | Error thrown) {
            failure = thrown;
            throw thrown;
        } finally {
            try {
                finish(failure != null && canCopyColor, canCopyDepth);
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) throw cleanup;
                if (cleanup != failure) failure.addSuppressed(cleanup);
            } finally {
                presenting = false;
            }
        }
    }

    private void refreshOutputColor() {
        int format = queryTextureFormat(main.framebufferTexture);
        attachments.replaceOutput(main.framebufferTexture);
        output = describeNativeTarget(main, format);
    }

    private void requireCompatibleOutputDepth(int depthTexture) {
        if (queryTextureFormat(depthTexture) != depth.format()) {
            throw new IllegalStateException("The native depth format changed during world rendering");
        }
    }

    private static int queryTextureFormat(int texture) {
        int state = GLSMAttribStack.getAttribDepth();
        GLSMAttribStack.pushState(GL11.GL_TEXTURE_BIT);
        try {
            return WorldFramebufferAttachments.textureFormat(texture);
        } finally {
            GLSMAttribStack.popStateTo(state);
        }
    }

    @Override
    public void abort() {
        if (presenting) throw new IllegalStateException("Cannot abort during world framebuffer presentation");
        if (main != null) finish(false, false);
    }

    private void finish(boolean copyColor, boolean copyDepth) {
        Framebuffer nativeTarget = main;
        try (NativeOutput ignored = new NativeOutput(nativeTarget)) {
            if (copyColor || copyDepth) copyToMain(copyColor, copyDepth);
        }
    }

    @Override
    public void copyColor() {
        if (!presenting) throw new IllegalStateException("Color copy requires an active presentation");
        copyToMain(true, false);
    }

    private void copyToMain(boolean copyColor, boolean copyDepth) {
        int state = GLSMAttribStack.getAttribDepth();
        GLSMAttribStack.pushState(GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.disableScissorTest();
            Framebuffer world = attachments.world();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, world.framebufferObject);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            if (copyDepth) {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.framebufferObject);
                blit(world, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            }
            if (copyColor) {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, attachments.outputFramebuffer());
                GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                blit(world, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
            }
        } finally {
            GLSMAttribStack.popStateTo(state);
        }
    }

    private void blit(Framebuffer world, int mask, int filter) {
        GLSMFramebuffer.glBlitFramebuffer(0, 0, world.framebufferWidth, world.framebufferHeight,
                0, 0, output.size().width(), output.size().height(), mask, filter);
    }

    private void requireOpen() {
        if (main == null) throw new IllegalStateException("No world framebuffer frame is open");
    }

    /** Binds the given object without the vanilla main-target redirection. */
    public static void bindNative(Framebuffer framebuffer, boolean setViewport) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer.framebufferObject);
        if (framebuffer.framebufferObject == 0) {
            MinecraftFramebufferHelper.restoreDefaultFramebufferBuffers();
        } else {
            MinecraftFramebufferHelper.restoreMinecraftFramebufferBuffers();
        }
        if (setViewport) {
            GLSMRasterizer.glViewport(0, 0, framebuffer.framebufferWidth, framebuffer.framebufferHeight);
        }
    }

    @Override
    public void close() {
        try {
            abort();
        } finally {
            if (!presenting && attachments != null) {
                WorldFramebufferAttachments previous = attachments;
                attachments = null;
                color = depth = null;
                previous.close();
            }
        }
    }

    private record NativeImage(Framebuffer owner, int id, int version, int format) {
        static NativeImage query(Framebuffer owner, int id, int version) {
            return new NativeImage(owner, id, version, WorldFramebufferAttachments.textureFormat(id));
        }

        boolean matches(Framebuffer owner, int id, int version) {
            return this.owner == owner && this.id == id && this.version == version;
        }
    }

    private final class NativeOutput implements AutoCloseable {
        private final Framebuffer framebuffer;

        private NativeOutput(Framebuffer framebuffer) {
            this.framebuffer = framebuffer;
        }

        @Override
        public void close() {
            main = null;
            output = null;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, Math.max(0, framebuffer.framebufferObject));
            GLSMRasterizer.glViewport(0, 0, framebuffer.framebufferWidth, framebuffer.framebufferHeight);
        }
    }
}
