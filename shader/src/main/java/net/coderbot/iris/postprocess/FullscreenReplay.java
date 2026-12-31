package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.buffer.FragmentOutputBuffer;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.RwExtractMode;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

/** Dependent fragments compute their outputs once. Independent writes can follow the quad's reads. */
public final class FullscreenReplay implements AutoCloseable {
    private static final int REPLAY_BARRIER = GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
        | GL43.GL_SHADER_STORAGE_BARRIER_BIT;
    private final ComputeProgram program;
    private final boolean fragment;
    private final int size;
    private final int origin;
    private final int end;
    private final int firstProvoking;
    private final int words;
    private final int vertexWords;
    private final int capture;
    private final FragmentOutputBuffer outputs;

    FullscreenReplay(ComputeProgram program, RwExtractMode mode, int words, int vertexWords, FragmentOutputBuffer outputs) {
        this.program = program;
        this.words = words;
        this.vertexWords = vertexWords;
        this.outputs = outputs;
        fragment = mode == RwExtractMode.COMPOSITE_FSH;
        int id = program.getProgramId();
        capture = vertexWords > 0 ? GLSMPrograms.glGetUniformLocation(id, "_vg_capture_vertices") : -1;
        if (vertexWords > 0 && capture < 0) throw new IllegalStateException("Missing composite vertex capture uniform");
        size = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_target_size") : -1;
        origin = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_viewport_origin") : -1;
        end = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_viewport_end") : -1;
        firstProvoking = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_first_provoking") : -1;
    }

    public int activeImages() {
        return program.getActiveImages();
    }

    public void beforeDraw(CustomUniforms uniforms, int x, int y, int width, int height, int targetWidth, int targetHeight) {
        if (!fragment) dispatch(uniforms, 0, 0, 1, 1, 1, 1);
        else if (outputs != null) dispatchFragment(uniforms, x, y, width, height, targetWidth, targetHeight);
    }

    @Override
    public void close() {
        if (outputs != null) outputs.restore();
    }

    public void afterDraw(CustomUniforms uniforms, int x, int y, int width, int height, int targetWidth, int targetHeight) {
        if (fragment && outputs == null) dispatchFragment(uniforms, x, y, width, height, targetWidth, targetHeight);
    }

    private void dispatchFragment(CustomUniforms uniforms, int x, int y, int width, int height, int targetWidth, int targetHeight) {
        int right = (int) Math.min(targetWidth, (long) x + width);
        int top = (int) Math.min(targetHeight, (long) y + height);
        int visibleWidth = Math.max(0, right - Math.max(0, x));
        int visibleHeight = Math.max(0, top - Math.max(0, y));
        if ((visibleWidth == 0 || visibleHeight == 0) && capture < 0) return;
        GLStateManager.beforeUncapturedStateChange();
        if (outputs != null) outputs.bind(visibleWidth, visibleHeight, words, vertexWords);
        dispatch(uniforms, x, y, width, height, right, top);
    }

    private void dispatch(CustomUniforms uniforms, int x, int y, int width, int height, int right, int top) {
        try {
            program.use();
            uniforms.push(program);
            FullScreenQuadRenderer.uploadCompositeMatrices();
            if (fragment) {
                if (size >= 0) GLSMPrograms.glUniform2i(size, width, height);
                GLSMPrograms.glUniform2i(origin, x, y);
                GLSMPrograms.glUniform2i(end, right, top);
                if (firstProvoking >= 0) {
                    int mode = GLSMQueries.glGetInteger(GL32.GL_PROVOKING_VERTEX);
                    GLSMPrograms.glUniform1i(firstProvoking, mode == GL32.GL_FIRST_VERTEX_CONVENTION ? 1 : 0);
                }
                if (capture >= 0) {
                    GLSMPrograms.glUniform1i(capture, 1);
                    GLSMPrograms.glDispatchCompute(1, 1, 1);
                    RenderSystem.memoryBarrier(REPLAY_BARRIER);
                    GLSMPrograms.glUniform1i(capture, 0);
                    if (right <= Math.max(0, x) || top <= Math.max(0, y)) return;
                }
            }
            GLSMPrograms.glDispatchCompute((right - Math.max(0, x) + 7) / 8, (top - Math.max(0, y) + 7) / 8, 1);
            RenderSystem.memoryBarrier(REPLAY_BARRIER);
        } finally {
            ComputeProgram.unbind();
        }
    }
}
