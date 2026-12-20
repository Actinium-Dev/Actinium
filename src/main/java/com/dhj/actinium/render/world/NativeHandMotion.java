package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static com.dhj.actinium.render.world.WorldFramebufferAttachments.attach;
import static com.dhj.actinium.render.world.WorldFramebufferAttachments.checkComplete;
import static com.dhj.actinium.render.world.WorldFramebufferAttachments.defineTexture;

/** Captures the native first-person pass after vanilla clears world depth and before the GUI reuses it. */
final class NativeHandMotion implements AutoCloseable {
    private final DynamicMotion geometry = new DynamicMotion();
    private WorldRenderProgram program;
    private int vao;
    private int framebuffer;
    private int motion;
    private int coverage;
    private int depth;
    private MotionVectorFrame output;
    private RenderSize previousSize;
    private boolean ready;
    private boolean closed;

    void begin(boolean invalidate) {
        if (closed) throw new IllegalStateException("Native hand capture has been released");
        geometry.beginNativeHands(invalidate);
        ready = false;
    }

    void finish(Framebuffer main) {
        geometry.finishCapture();
        if (!(main instanceof IRenderTargetExt target) || main.framebufferObject <= 0 || !main.useDepth
            || target.iris$getDepthTextureId() <= 0 || main.framebufferWidth > main.framebufferTextureWidth
            || main.framebufferHeight > main.framebufferTextureHeight) {
            throw new IllegalArgumentException("Native hand motion requires a sampleable depth attachment");
        }

        RenderSize size = new RenderSize(main.framebufferWidth, main.framebufferHeight);
        try (var saved = new WorldFramebufferState()) {
            if (program == null) initialize();
            try (var draw = new WorldFullscreenState(vao, size, 1)) {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                if (output == null || !output.size().equals(size)) allocate(size);
                draw.bindTexture(0, target.iris$getDepthTextureId());
                program.bind();
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
        }

        if (size.equals(previousSize)) geometry.drawNativeHands(output, depth);
        ready = true;
    }

    private void initialize() {
        program = WorldRenderProgram.fullscreen("actinium:native_hand.frag", "motion", "coverage", "handDepth");
        program.bind();
        GLSMPrograms.glUniform1i(program.uniform("sceneDepth"), 0);
        vao = GLSMVertexInput.glGenVertexArrays();
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        motion = GLSMTextures.glGenTextures();
        coverage = GLSMTextures.glGenTextures();
        depth = GLSMTextures.glGenTextures();
    }

    private void allocate(RenderSize size) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        defineTexture(motion, size, GL30.GL_RG16F, GL30.GL_RG, GL11.GL_FLOAT);
        defineTexture(coverage, size, GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        defineTexture(depth, size, GL30.GL_R32F, GL11.GL_RED, GL11.GL_FLOAT);
        attach(GL30.GL_COLOR_ATTACHMENT0, motion);
        attach(GL30.GL_COLOR_ATTACHMENT1, coverage);
        attach(GL30.GL_COLOR_ATTACHMENT2, depth);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var buffers = stack.mallocInt(3);
            buffers.put(0, GL30.GL_COLOR_ATTACHMENT0);
            buffers.put(1, GL30.GL_COLOR_ATTACHMENT1);
            buffers.put(2, GL30.GL_COLOR_ATTACHMENT2);
            GLSMFramebuffer.glDrawBuffers(buffers);
        }
        checkComplete();
        output = new MotionVectorFrame(motion, size, Coverage.DYNAMIC_OBJECTS, coverage);
    }

    @Nullable MotionVectorFrame vectors() {
        return ready ? output : null;
    }

    int depthTexture() {
        return ready ? depth : 0;
    }

    void commit() {
        if (!ready) throw new IllegalStateException("Native hand capture has not finished");
        geometry.commit();
        previousSize = output.size();
        ready = false;
    }

    void reset() {
        geometry.reset();
        previousSize = null;
        ready = false;
    }

    void abandon() {
        if (closed) return;
        closed = true;
        ready = false;
        geometry.abandon();
        if (program != null) program.abandon();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ready = false;
        geometry.close();
        if (program != null) program.close();
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        if (motion != 0) GLSMTextures.glDeleteTextures(motion);
        if (coverage != 0) GLSMTextures.glDeleteTextures(coverage);
        if (depth != 0) GLSMTextures.glDeleteTextures(depth);
    }
}
