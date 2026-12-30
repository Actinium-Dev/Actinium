package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.RwExtractMode;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

/** Replays independent vertex writes before the quad and fragment updates after its reads. */
public final class FullscreenReplay {
    private final ComputeProgram program;
    private final boolean fragment;
    private final int size;
    private final int origin;
    private final int end;
    private final int firstProvoking;

    public FullscreenReplay(ComputeProgram program, RwExtractMode mode) {
        this.program = program;
        fragment = mode == RwExtractMode.COMPOSITE_FSH;
        int id = program.getProgramId();
        size = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_target_size") : -1;
        origin = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_viewport_origin") : -1;
        end = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_viewport_end") : -1;
        firstProvoking = fragment ? GLSMPrograms.glGetUniformLocation(id, "_vg_first_provoking") : -1;
    }

    public int activeImages() {
        return program.getActiveImages();
    }

    public void beforeDraw(CustomUniforms uniforms) {
        if (!fragment) dispatch(uniforms, 0, 0, 1, 1, 1, 1);
    }

    public void afterDraw(CustomUniforms uniforms, int x, int y, int width, int height, int targetWidth, int targetHeight) {
        if (!fragment) return;
        int right = (int) Math.min(targetWidth, (long) x + width);
        int top = (int) Math.min(targetHeight, (long) y + height);
        if (right <= Math.max(0, x) || top <= Math.max(0, y)) return;
        GLStateManager.beforeUncapturedStateChange();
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
            }
            GLSMPrograms.glDispatchCompute((right - Math.max(0, x) + 7) / 8, (top - Math.max(0, y) + 7) / 8, 1);
            RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
                | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        } finally {
            ComputeProgram.unbind();
        }
    }
}
