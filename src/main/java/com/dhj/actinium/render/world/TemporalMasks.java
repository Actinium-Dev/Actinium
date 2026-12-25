package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.IntBuffer;

import static com.dhj.actinium.render.world.WorldFramebufferAttachments.attach;
import static com.dhj.actinium.render.world.WorldFramebufferAttachments.checkComplete;
import static com.dhj.actinium.render.world.WorldFramebufferAttachments.defineTexture;
import static com.dhj.actinium.render.world.WorldFramebufferAttachments.textureFormat;

/** Estimates late world changes and preserves the exact alpha produced by layered translucency. */
final class TemporalMasks implements AutoCloseable {
    private WorldRenderProgram program;
    private int compareColor;
    private int vao;
    private int framebuffer;
    private int reactive;
    private int transparency;
    private RenderSize size;
    private int opaqueFramebuffer;
    private int opaqueColor;
    private int opaqueDepth;
    private int compositeFramebuffer;
    private Framebuffer scene;
    private boolean captured;
    private boolean composited;
    private boolean closed;

    void begin() {
        if (closed) throw new IllegalStateException("Temporal masks are closed");
        reset();
    }

    void reset() {
        captured = false;
        composited = false;
    }

    /** Saves the unshaded scene before particles, weather and translucent terrain draw into it. */
    void capture(Framebuffer world) {
        if (closed || captured) throw new IllegalStateException("Unexpected opaque scene capture");
        if (!(world instanceof IRenderTargetExt target) || world.framebufferObject <= 0
                || world.framebufferTexture <= 0 || target.iris$getDepthTextureId() <= 0) {
            throw new IllegalArgumentException("Opaque capture requires texture-backed scene color and depth");
        }
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            if (world != scene) {
                allocateOpaque(world, target.iris$getDepthTextureId());
            }
            GLSMRasterizer.disableScissorTest();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, world.framebufferObject);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, opaqueFramebuffer);
            GLSMFramebuffer.glBlitFramebuffer(0, 0, size.width(), size.height(), 0, 0, size.width(), size.height(),
                    GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            captured = true;
        }
    }

    private void allocateOpaque(Framebuffer world, int depth) {
        RenderSize input = new RenderSize(world.framebufferWidth, world.framebufferHeight);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        allocateMasks(input);
        if (opaqueFramebuffer == 0) {
            opaqueFramebuffer = GLSMFramebuffer.glGenFramebuffers();
            opaqueColor = GLSMTextures.glGenTextures();
            opaqueDepth = GLSMTextures.glGenTextures();
        }
        // Blitting depth requires the source and snapshot to have identical storage formats.
        DepthBufferFormat format = DepthBufferFormat.fromGlEnum(textureFormat(depth));
        if (format == null) throw new IllegalStateException("Unsupported scene depth format");
        defineTexture(opaqueColor, input, textureFormat(world.framebufferTexture), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        defineTexture(opaqueDepth, input, format.getGlInternalFormat(), format.getGlType(), format.getGlFormat());
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, opaqueFramebuffer);
        attach(GL30.GL_COLOR_ATTACHMENT0, opaqueColor);
        attach(GL30.GL_DEPTH_ATTACHMENT, opaqueDepth);
        checkComplete();
        if (compositeFramebuffer != 0) {
            GLSMFramebuffer.glDeleteFramebuffers(compositeFramebuffer);
            compositeFramebuffer = 0;
        }
        scene = world;
    }

    private void allocateMasks(RenderSize input) {
        if (input.equals(size)) return;
        if (framebuffer == 0) {
            framebuffer = GLSMFramebuffer.glGenFramebuffers();
            reactive = GLSMTextures.glGenTextures();
            transparency = GLSMTextures.glGenTextures();
        }
        defineTexture(reactive, input, GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        defineTexture(transparency, input, GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        attach(GL30.GL_COLOR_ATTACHMENT0, reactive);
        attach(GL30.GL_COLOR_ATTACHMENT1, transparency);
        drawBuffers(2);
        size = input;
    }

    private static void drawBuffers(int count) {
        // The LWJGL 2 drawBuffers entry point requires a direct buffer.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer attachments = stack.mallocInt(count);
            for (int i = 0; i < count; i++) attachments.put(i, GL30.GL_COLOR_ATTACHMENT0 + i);
            GLSMFramebuffer.glDrawBuffers(attachments);
        }
        checkComplete();
    }

    /** Shares scene color and depth with the composite pass, leaving the world's attachment list intact. */
    int layeredFramebuffer(int targetFramebuffer) {
        if (!captured || scene.framebufferObject != targetFramebuffer) return targetFramebuffer;
        if (composited) throw new IllegalStateException("Translucency has already been composited");
        int depth = ((IRenderTargetExt) scene).iris$getDepthTextureId();
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            draw(scene.framebufferTexture, depth, opaqueDepth);
            if (compositeFramebuffer == 0) {
                compositeFramebuffer = GLSMFramebuffer.glGenFramebuffers();
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, compositeFramebuffer);
                attach(GL30.GL_COLOR_ATTACHMENT0, scene.framebufferTexture);
                attach(GL30.GL_COLOR_ATTACHMENT1, reactive);
                attach(GL30.GL_COLOR_ATTACHMENT2, transparency);
                attach(GL30.GL_DEPTH_ATTACHMENT, depth);
                drawBuffers(3);
            }
            composited = true;
            return compositeFramebuffer;
        }
    }

    /** Iris supplies pre-translucent depth. Color deltas are meaningful only without intervening shader passes. */
    TemporalInputs resolve(TemporalInputs inputs, WorldRenderFrame frame, int depthBeforeTranslucents) {
        if (closed) throw new IllegalStateException("Temporal masks are closed");
        if (inputs.reactiveMaskTexture() != null && inputs.transparencyMaskTexture() != null) return inputs;
        if (!captured && depthBeforeTranslucents == 0) return inputs;

        var gl = frame.openGl();
        if (captured && (scene.framebufferTexture != gl.sourceColorTexture() || !size.equals(frame.source().size()))) {
            throw new IllegalStateException("The captured scene changed before mask generation");
        }
        if (!composited) {
            try (WorldFramebufferState ignored = new WorldFramebufferState()) {
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                allocateMasks(frame.source().size());
                draw(gl.sourceColorTexture(), gl.sourceDepthTexture(), captured ? opaqueDepth : depthBeforeTranslucents);
            }
        }
        return inputs.withMasks(inputs.reactiveMaskTexture() == null ? reactive : inputs.reactiveMaskTexture(),
                inputs.transparencyMaskTexture() == null ? transparency : inputs.transparencyMaskTexture());
    }

    private void draw(int color, int depth, int beforeDepth) {
        if (program == null) {
            program = WorldRenderProgram.fullscreen("actinium:temporal_masks.frag", "reactivity", "transparency");
            program.bind();
            GLSMPrograms.glUniform1i(program.uniform("sceneDepth"), 0);
            GLSMPrograms.glUniform1i(program.uniform("opaqueDepth"), 1);
            GLSMPrograms.glUniform1i(program.uniform("sceneColor"), 2);
            GLSMPrograms.glUniform1i(program.uniform("opaqueColor"), 3);
            compareColor = program.uniform("compareColor");
            vao = GLSMVertexInput.glGenVertexArrays();
        } else {
            program.bind();
        }
        try (var state = new WorldFullscreenState(vao, size, captured ? 4 : 2)) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GLSMPrograms.glUniform1i(compareColor, captured ? 1 : 0);
            state.bindTexture(0, depth);
            state.bindTexture(1, beforeDepth);
            if (captured) {
                state.bindTexture(2, color);
                state.bindTexture(3, opaqueColor);
            }
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        }
    }

    /** The old context owns its GL names, including the framebuffer holding the previous world attachments. */
    void abandon() {
        if (closed) return;
        closed = true;
        scene = null;
        if (program != null) program.abandon();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        scene = null;
        if (program != null) program.close();
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (compositeFramebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(compositeFramebuffer);
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        if (opaqueFramebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(opaqueFramebuffer);
        if (reactive != 0) GLSMTextures.glDeleteTextures(reactive);
        if (transparency != 0) GLSMTextures.glDeleteTextures(transparency);
        if (opaqueColor != 0) GLSMTextures.glDeleteTextures(opaqueColor);
        if (opaqueDepth != 0) GLSMTextures.glDeleteTextures(opaqueDepth);
    }
}
