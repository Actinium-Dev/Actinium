package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Composes motion on Actinium-owned storage. A zero vector is valid independently of its coverage. */
final class MotionLayers implements AutoCloseable {
    private final WorldColorTarget copy = new WorldColorTarget();
    private WorldRenderProgram program;
    private int framebuffer;
    private int vao;
    private int mode;

    MotionVectorFrame copy(MotionVectorFrame source) {
        try (var saved = new WorldFramebufferState()) {
            copy.bind(source.size(), GL30.GL_RG16F);
            draw(source.size(), 0, source.texture(), 0);
            return new MotionVectorFrame(copy.texture(), source.size(), source.coverage());
        }
    }

    /** Hand pixels do not follow the world's camera. Matched geometry refines these vectors afterwards. */
    void excludeHand(MotionVectorFrame base, int beforeHand, int afterHand) {
        try (var saved = new WorldFramebufferState()) {
            attach(base.texture());
            draw(base.size(), 1, beforeHand, afterHand);
        }
    }

    MotionVectorFrame overlay(MotionVectorFrame base, MotionVectorFrame objects) {
        try (var saved = new WorldFramebufferState()) {
            attach(base.texture());
            draw(base.size(), 2, objects.texture(), objects.coverageMaskTexture());
            return new MotionVectorFrame(base.texture(), base.size(), Coverage.CAMERA_AND_DYNAMIC_OBJECTS);
        }
    }

    private void attach(int texture) {
        if (framebuffer == 0) framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, texture);
        WorldFramebufferAttachments.checkComplete();
    }

    private void draw(RenderSize size, int operation, int first, int second) {
        if (program == null) {
            program = WorldRenderProgram.fullscreen("actinium:motion_layers.frag");
            vao = GLSMVertexInput.glGenVertexArrays();
            program.bind();
            mode = program.uniform("mode");
            GLSMPrograms.glUniform1i(program.uniform("firstImage"), 0);
            GLSMPrograms.glUniform1i(program.uniform("secondImage"), 1);
        } else {
            program.bind();
        }
        try (var state = new WorldFullscreenState(vao, size, 2)) {
            state.bindTexture(0, first);
            state.bindTexture(1, second);
            GLSMPrograms.glUniform1i(mode, operation);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        }
    }

    void abandon() {
        if (program != null) program.abandon();
    }

    @Override
    public void close() {
        if (program != null) program.close();
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        copy.close();
    }
}
