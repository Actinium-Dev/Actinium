package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Owns the pre-HUD scene, UI extraction and presentation blits for one display context. */
public final class PresentationImages implements AutoCloseable {
    private final WorldColorTarget scene = new WorldColorTarget();
    private final WorldColorTarget ui = new WorldColorTarget();
    private WorldRenderProgram extract;
    private Framebuffer captured;
    private int colorVersion;
    private int colorTexture;
    private int target;
    private int vao;
    private int readFramebuffer;
    private int restoreAlpha;
    private boolean uiReady;
    private boolean closed;

    /** Leaves RGB intact so destination-dependent GUI blending still sees the scene. */
    public void capture(Framebuffer main) {
        requireOpen();
        if (captured != null) throw new IllegalStateException("Previous HUD capture still active");
        uiReady = false;
        if (main.framebufferObject <= 0 || main.framebufferTexture <= 0) {
            throw new IllegalArgumentException("The native framebuffer has no color attachment");
        }
        RenderSize size = new RenderSize(main.framebufferWidth, main.framebufferHeight);
        try (var ignored = new WorldFramebufferState()) {
            int format = WorldTexture.require(main.framebufferTexture,
                new RenderSize(main.framebufferTextureWidth, main.framebufferTextureHeight), "Presentation source");
            if (size.width() > main.framebufferTextureWidth || size.height() > main.framebufferTextureHeight) {
                throw new IllegalArgumentException("Presentation area exceeds texture storage");
            }
            if (extract == null) {
                extract = WorldRenderProgram.fullscreen("actinium:extract_ui.frag");
                extract.bind();
                GLSMPrograms.glUniform1i(extract.uniform("scene"), 0);
                GLSMPrograms.glUniform1i(extract.uniform("completeFrame"), 1);
                restoreAlpha = extract.uniform("restoreAlpha");
                vao = GLSMVertexInput.glGenVertexArrays();
            }
            ui.bind(size, GL11.GL_RGBA8);
            scene.bind(size, format == GL30.GL_RGBA16F || format == GL30.GL_RGBA32F ? format : GL11.GL_RGBA8);
            GLSMRasterizer.disableScissorTest();
            copyFrom(main.framebufferTexture, scene.framebuffer(), size);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.framebufferObject);
            GLSMBlend.glColorMask(false, false, false, true);
            GLSMBlend.glClearColor(0, 0, 0, 0);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            colorVersion = version(main);
            colorTexture = main.framebufferTexture;
            target = main.framebufferObject;
            captured = main;
            GLSMBlend.setCoverageFramebuffer(target);
        }
    }

    private static int version(Framebuffer main) {
        return main instanceof IRenderTargetExt ext ? ext.iris$getColorBufferVersion() : 0;
    }

    /** Stops coverage before other passes, extracts premultiplied UI and restores the original scene alpha. */
    public void endCapture() {
        Framebuffer main = captured;
        if (main == null) return;
        captured = null;
        boolean valid;
        try {
            GLSMBlend.setCoverageFramebuffer(0);
        } finally {
            valid = matches(main);
            if (valid) extractUi();
        }
        uiReady = valid;
    }

    private boolean matches(Framebuffer main) {
        RenderSize size = scene.description().size();
        return target == main.framebufferObject && colorTexture == main.framebufferTexture && colorVersion == version(main)
            && size.width() == main.framebufferWidth && size.height() == main.framebufferHeight;
    }

    private void extractUi() {
        RenderSize size = scene.description().size();
        try (var ignored = new WorldFramebufferState(); var draw = new WorldFullscreenState(vao, size, 2)) {
            ui.bind(size, GL11.GL_RGBA8);
            extract.bind();
            draw.bindTexture(0, scene.texture());
            try {
                draw.bindTexture(1, colorTexture);
                GLSMPrograms.glUniform1i(restoreAlpha, 0);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            } finally {
                draw.bindTexture(1, 0);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
                GLSMBlend.glColorMask(false, false, false, true);
                GLSMPrograms.glUniform1i(restoreAlpha, 1);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
        }
    }

    /** Returns the HUD-free scene borrowed until the next real frame. */
    public int hudlessTexture() {
        requireOpen();
        if (captured == null && !uiReady) throw new IllegalStateException("No HUD-free frame has been captured");
        return scene.texture();
    }

    /** Returns the premultiplied HUD for the same native attachment that was captured. */
    public int uiTexture(Framebuffer main) {
        requireOpen();
        if (!uiReady || !matches(main)) {
            throw new IllegalStateException("No completed UI capture for this framebuffer");
        }
        return ui.texture();
    }

    /** Checks whether a generated image can be blitted to the window. */
    public void validate(int texture, RenderSize size) {
        validate(texture, size, false);
    }

    /** A missing alpha channel samples as one and would cover the entire generated image. */
    void validateUi(int texture, RenderSize size) {
        validate(texture, size, true);
    }

    private void validate(int texture, RenderSize size, boolean ui) {
        requireOpen();
        try (var ignored = new WorldFramebufferState()) {
            WorldTexture.require(texture, size, "Presentation texture");
            bindReadTexture(texture);
            try {
                WorldFramebufferAttachments.checkComplete();
                int type = attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
                if (type == GL11.GL_INT || type == GL11.GL_UNSIGNED_INT) {
                    throw new IllegalArgumentException("Integer textures cannot be presented to the window");
                }
                if (ui && (attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE) == 0
                    || attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE) == 0
                    || attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE) == 0
                    || attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE) == 0)) {
                    throw new IllegalArgumentException("UI textures require RGBA channels");
                }
            } finally {
                WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, 0);
            }
        }
    }

    private static int attachment(int parameter) {
        return GLSMFramebuffer.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, parameter);
    }

    /** Draws an already validated provider texture to the backbuffer without processing window events. */
    public void draw(int texture, RenderSize size) {
        requireOpen();
        try (var ignored = new WorldFramebufferState()) {
            GLSMRasterizer.disableScissorTest();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            // GL_DRAW_BUFFER belongs to the window. GLSM's last draw-buffer selection can belong to a named FBO.
            int previous = RENDER_BACKEND.getInteger(GL11.GL_DRAW_BUFFER);
            try {
                if (previous != GL11.GL_BACK) RENDER_BACKEND.drawBuffer(GL11.GL_BACK);
                copyFrom(texture, 0, size);
            } finally {
                if (previous != GL11.GL_BACK) {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
                    RENDER_BACKEND.drawBuffer(previous);
                }
            }
        }
    }

    private void copyFrom(int texture, int destination, RenderSize size) {
        bindReadTexture(texture);
        try {
            WorldFramebufferAttachments.checkComplete();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, destination);
            GLSMFramebuffer.glBlitFramebuffer(0, 0, size.width(), size.height(), 0, 0, size.width(), size.height(),
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, readFramebuffer);
            WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, 0);
        }
    }

    private void bindReadTexture(int texture) {
        if (readFramebuffer == 0) readFramebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, readFramebuffer);
        WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, texture);
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Presentation images have been released");
    }

    void abandon() {
        closed = true;
        captured = null;
        if (extract != null) extract.abandon();
    }

    @Override
    public void close() {
        if (closed) return;
        try {
            endCapture();
        } finally {
            closed = true;
            if (extract != null) extract.close();
            if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
            if (readFramebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(readFramebuffer);
            scene.close();
            ui.close();
        }
    }
}
