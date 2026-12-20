package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

/** Reconstructs camera motion into an input-sized texture that later passes may update in place. */
final class CameraMotionVectors implements AutoCloseable {
    private final CameraReprojection reprojection = new CameraReprojection();
    private final WorldColorTarget target = new WorldColorTarget();
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private WorldRenderProgram program;
    private int current;
    private int previous;
    private int sky;
    private int vao;
    private MotionVectorFrame output;
    private boolean closed;

    /** The returned texture belongs to this pass and stays valid until the next render or close. */
    MotionVectorFrame render(RenderSize size, int depth, CameraMatrices camera) {
        if (closed) throw new IllegalStateException("Camera motion pass has been closed");
        if (depth <= 0) throw new IllegalArgumentException("Camera motion requires a depth texture");
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            if (vao == 0) vao = GLSMVertexInput.glGenVertexArrays();
            target.bind(size, GL30.GL_RG16F);
            if (output == null || !output.size().equals(size)) {
                output = new MotionVectorFrame(target.texture(), size, Coverage.CAMERA);
            }
            try (var state = new WorldFullscreenState(vao, size, 1)) {
                if (camera.previous() == null) {
                    GLSMBlend.glClearColor(0, 0, 0, 0);
                    GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                } else {
                    reprojection.update(camera.current(), camera.previous());
                    state.bindTexture(0, depth);
                    draw();
                }
            }
            return output;
        }
    }

    private void draw() {
        if (program == null) {
            program = WorldRenderProgram.fullscreen("actinium:camera_motion.frag", "motion");
            current = program.uniform("currentClip");
            previous = program.uniform("previousClip");
            sky = program.uniform("previousSkyClip");
            program.bind();
            GLSMPrograms.glUniform1i(program.uniform("sceneDepth"), 0);
        } else {
            program.bind();
        }
        GLSMPrograms.glUniformMatrix4(current, false, reprojection.current().get(0, matrix));
        GLSMPrograms.glUniformMatrix4(previous, false, reprojection.previous().get(0, matrix));
        GLSMPrograms.glUniformMatrix4(sky, false, reprojection.sky().get(0, matrix));
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    void abandon() {
        closed = true;
        if (program != null) program.abandon();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (program != null) program.close();
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        target.close();
    }
}
