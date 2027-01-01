package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.uniforms.custom.CustomUniforms;

import java.util.Map;
import java.util.function.BiFunction;

final class DhProgramResources {
    private DhProgramResources() {}

    static <T> T createProgram(String sourceName, String name, Map<PatchShaderType, String> stages,
                               CustomUniforms uniforms, BiFunction<Integer, ProgramUniforms.Builder, T> initialize,
                               String... attributes) {
        int id = ProgramBuilder.compileGraphics(sourceName, null,
            stages.get(PatchShaderType.VERTEX), stages.get(PatchShaderType.GEOMETRY),
            stages.get(PatchShaderType.TESS_CONTROL), stages.get(PatchShaderType.TESS_EVAL), stages.get(PatchShaderType.FRAGMENT),
            GLSMPrograms::glShaderSource, program -> {
                for (int i = 0; i < attributes.length; i++) {
                    GLSMPrograms.glBindAttribLocation(program, i, attributes[i]);
                }
            });
        ProgramUniforms.Builder builder = null;
        try {
            if (stages.get(PatchShaderType.TESS_EVAL) != null) GLSMPrograms.registerTrianglePatchProgram(id);
            builder = ProgramUniforms.builder(name, id);
            T pass = initialize.apply(id, builder);
            uniforms.mapholderToPass(builder, pass);
            return pass;
        } catch (RuntimeException | Error failure) {
            if (builder != null) uniforms.removePass(builder);
            GLSMPrograms.glDeleteProgram(id);
            throw failure;
        }
    }

    static int createVertexArray(int attributeCount) {
        int previous = GLSMVertexInput.getBoundVAO();
        int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            try {
                GLSMVertexInput.glBindVertexArray(vao);
                for (int i = 0; i < attributeCount; i++) {
                    GLSMVertexInput.glEnableVertexAttribArray(i);
                }
            } finally {
                GLSMVertexInput.glBindVertexArray(previous);
            }
            return vao;
        } catch (RuntimeException | Error failure) {
            GLSMVertexInput.glDeleteVertexArrays(vao);
            throw failure;
        }
    }
}
