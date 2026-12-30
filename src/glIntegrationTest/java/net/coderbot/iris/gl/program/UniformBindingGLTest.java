package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;

import java.util.concurrent.atomic.AtomicInteger;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UniformBindingGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void booleanUniformsAcceptIntegerAndFloatInputsWithMatchingWidths() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int id = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform bool wet;
            uniform bvec3 palette;
            uniform bvec3 mask;
            void main() { color = vec4(palette, wet) + vec4(mask, 0.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var builder = new CustomUniforms.Builder();
            builder.addVariable("float", "wet", "0.25", true);
            var uniforms = builder.build(inputs -> inputs
                .uniform3f(PER_FRAME, "palette", () -> new Vector3f(1, 0, -0.5f))
                .uniform3i(PER_FRAME, "mask", () -> new Vector3i(0, 4, 2)));
            var holder = ProgramUniforms.builder("bool", id);
            uniforms.assignTo(holder);
            holder.buildUniforms();
            uniforms.update();
            GLSMPrograms.glUseProgram(id);
            uniforms.push(holder);
            assertEquals(1, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "wet")));
            var values = new int[3];
            GL20.glGetUniformiv(id, GL20.glGetUniformLocation(id, "palette"), values);
            assertArrayEquals(new int[]{1, 0, 1}, values);
            GL20.glGetUniformiv(id, GL20.glGetUniformLocation(id, "mask"), values);
            assertArrayEquals(new int[]{0, 1, 1}, values);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }
    }

    @Test
    void rejectedArrayBindingsLeaveTheirLocationsAvailableToMatchingProviders() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int id = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform float weights[2];
            void main() { color = vec4(weights[0], weights[1], 0.0, 1.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var rejected = new AtomicInteger();
            var holder = ProgramUniforms.builder("arrays", id);
            holder.uniform1i(UniformUpdateFrequency.ONCE, "weights", rejected::incrementAndGet);
            holder.uniform1i(UniformUpdateFrequency.ONCE, "weights[1]", rejected::incrementAndGet);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights[0]", () -> 0.25f);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights[1]", () -> 0.75f);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights", rejected::incrementAndGet);
            GLSMPrograms.glUseProgram(id);
            holder.buildUniforms().update();
            assertEquals(0, rejected.get());
            assertEquals(0.25f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "weights[0]")));
            assertEquals(0.75f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "weights[1]")));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            ProgramUniforms.clearActiveUniforms();
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"terrain", "world", "compute"})
    void onlyCompatibleProgramsActivateCustomExpressions(String stage) {
        boolean compute = stage.equals("compute");
        assumeTrue(compute ? GL.getCapabilities().OpenGL43 : GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var samples = new AtomicInteger();
        var builder = new CustomUniforms.Builder();
        builder.addVariable("int", "derived", "sampleId + 1", true);
        var uniforms = builder.build(inputs -> inputs
            .uniform1i(PER_FRAME, "sampleId", samples::incrementAndGet)
            .uniform1b(PER_FRAME, "enabled", () -> true)
            .uniform1i(PER_FRAME, "values", () -> 3)
            .uniform1i(PER_FRAME, "values[1]", () -> 5));
        uniforms.optimise();
        uniforms.update();
        String output = compute ? """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(std430, binding = 0) buffer Result { vec4 color; };
            """ : """
            #version 410 core
            out vec4 color;
            """;
        int id = GL41.glCreateShaderProgramv(compute ? GL43.GL_COMPUTE_SHADER : GL20.GL_FRAGMENT_SHADER, output + """
            uniform float derived;
            uniform bool enabled;
            uniform int values[2];
            void main() { color = vec4(derived, enabled, values[0], values[1]); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var holder = ProgramUniforms.builder(stage, id);
            var pass = new Object();
            if (stage.equals("terrain")) {
                uniforms.buildForPass(holder, pass);
            } else {
                uniforms.assignTo(holder);
                holder.buildUniforms();
                uniforms.mapholderToPass(holder, pass);
            }
            GLSMPrograms.glUseProgram(id);
            uniforms.pushForProgram(pass);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "input updates: " + samples.get());
            assertEquals(0, samples.get());
            assertEquals(1, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "enabled")));
            assertEquals(3, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "values[0]")));
            assertEquals(5, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "values[1]")));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }

        int valid = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform int derived[1];
            void main() { color = vec4(derived[0]); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(valid, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(valid));
            var holder = ProgramUniforms.builder("late", valid);
            uniforms.assignTo(holder);
            GLSMPrograms.glUseProgram(valid);
            uniforms.push(holder);
            assertEquals(1, samples.get());
            assertEquals(2, GL20.glGetUniformi(valid, GL20.glGetUniformLocation(valid, "derived[0]")));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(valid);
        }
    }
}
