package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.GeneratedFrame;
import com.dhj.actinium.api.render.framegeneration.VulkanFrameGenerationSession;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.frame.FramePacer;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import net.minecraft.client.shader.Framebuffer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Owns display resources and window swaps for one frame generation session. */
interface FramePresentation extends AutoCloseable {
    /** Reports whether generated images can be swapped independently of the real frame. */
    boolean doubleBuffered();

    /** Opens the session's optional second surface. Null keeps presentation on the GL window. */
    @Nullable FrameOutput openOutput(FrameGenerationSession session);

    /** Skips interpolation when the window is hidden or the renderer is retaining its backbuffer. */
    boolean suppressed();

    /** Preserves the caller's draw state around a provider callback. */
    State saveState();

    /** Saves the post-processed world and returns its HUD-free texture. */
    int capture(Framebuffer main);

    /** Ends UI capture before inspecting, presenting or discarding a frame. */
    void endCapture();

    /** Returns the UI layer for the current capture when the addon did not supply its own. */
    @Nullable Integer uiTexture(Framebuffer main);

    /** Checks borrowed textures before submitting any part of the batch to the window. */
    void validate(int texture, RenderSize size);

    /** A provider-supplied UI layer must include explicit RGB and alpha channels. */
    void validateUi(int texture, RenderSize size);

    /** Draws and swaps one intermediate image, leaving the real image to Minecraft. */
    void present(GeneratedFrame image, int index, int count);

    /** Forgets host registrations without deleting names in a different context. */
    void abandon();

    /** Releases the presentation resources while their original context is current. */
    @Override
    void close();

    /** Restores tracked graphics state on callback exit. */
    interface State extends AutoCloseable {
        /** Restores the state in the context in which it was captured. */
        @Override
        void close();
    }
}

final class FramePresentationImpl implements FramePresentation {
    private final PresentationImages images = new PresentationImages();

    @Override
    public @Nullable FrameOutput openOutput(FrameGenerationSession session) {
        return session instanceof VulkanFrameGenerationSession vulkan ? new VulkanFrameOutput(vulkan) : null;
    }

    @Override
    public boolean doubleBuffered() {
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            return GLSMQueries.glGetBoolean(GL11.GL_DOUBLEBUFFER);
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    @Override
    public boolean suppressed() {
        return RENDER_BACKEND.isPresentSuppressed() || !Display.isVisible();
    }

    @Override
    public State saveState() {
        long context = WorldFrameSupport.currentContext();
        WorldFramebufferState state = new WorldFramebufferState();
        return () -> {
            if (WorldFrameSupport.currentContext() == context) {
                state.close();
            }
        };
    }

    @Override
    public int capture(Framebuffer main) {
        images.capture(main);
        return images.hudlessTexture();
    }

    @Override
    public void endCapture() {
        images.endCapture();
    }

    @Override
    public Integer uiTexture(Framebuffer main) {
        return images.uiTexture(main);
    }

    @Override
    public void validate(int texture, RenderSize size) {
        images.validate(texture, size);
    }

    @Override
    public void validateUi(int texture, RenderSize size) {
        images.validateUi(texture, size);
    }

    @Override
    public void present(GeneratedFrame image, int index, int count) {
        images.draw(image.texture(), image.size());
        FramePacer.swapGenerated(index, count);
    }

    @Override
    public void abandon() {
        images.abandon();
    }

    @Override
    public void close() {
        images.close();
    }
}
