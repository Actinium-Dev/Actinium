package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

public final class PreRasterComputeDispatcher {
    public static final int LOC_UNRESOLVED = -2;

    private PreRasterComputeDispatcher() {}

    public static int dispatch(ComputeProgram compute, RwImageStoreExtractor.RwExtractMode mode, int cachedTargetSizeLoc, int width, int height, CustomUniforms uniforms) {
        final int prevProgram = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            compute.use();
            uniforms.push(compute);
            if (mode == RwImageStoreExtractor.RwExtractMode.COMPOSITE_VSH) FullScreenQuadRenderer.uploadCompositeMatrices();
            int gx = 1;
            int gy = 1;
            if (mode == RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH) {
                if (cachedTargetSizeLoc == LOC_UNRESOLVED) {
                    cachedTargetSizeLoc = GLSMPrograms.glGetUniformLocation(compute.getProgramId(), "_vg_target_size");
                }
                if (cachedTargetSizeLoc >= 0) GLSMPrograms.glUniform2i(cachedTargetSizeLoc, width, height);
                gx = (width + 7) / 8;
                gy = (height + 7) / 8;
            }
            GLSMPrograms.glDispatchCompute(gx, gy, 1);
            RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
                | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            return cachedTargetSizeLoc;
        } finally {
            GLSMPrograms.glUseProgram(prevProgram);
        }
    }
}
