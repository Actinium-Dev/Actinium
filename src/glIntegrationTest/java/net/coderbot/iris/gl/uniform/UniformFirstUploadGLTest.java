package net.coderbot.iris.gl.uniform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4i;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;

import java.util.concurrent.atomic.AtomicInteger;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UniformFirstUploadGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void retainedProgramReceivesEachProvidersFirstValue() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try {
            int first = useProgram(7);
            assertEquals(first, useProgram(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            RetainedPrograms.useConfiguration(null);
        }
    }

    private static int useProgram(int value) {
        try (var builder = ProgramBuilder.begin("first_upload", """
            #version 330 core
            void main() { gl_Position = vec4(1.0); }
            """, null, """
            #version 330 core
            uniform bool enabled;
            uniform int indexValue;
            uniform float factor;
            uniform ivec2 pair;
            uniform ivec3 triple;
            uniform ivec4 mask;
            uniform vec2 scale;
            uniform vec3 offset;
            uniform vec3 origin;
            uniform vec4 tint;
            uniform vec4 weights;
            uniform mat4 transform;
            out vec4 color;
            void main() {
                color = transform * (vec4(enabled, indexValue, factor, 1.0) + vec4(pair, scale)
                    + vec4(triple, 1.0) + vec4(mask) + vec4(offset + origin, 1.0) + tint + weights);
            }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            var changes = new MultiListenerNotifier();
            var index = new AtomicInteger(value);
            var calls = new AtomicInteger();
            var transform = new Matrix4f().translation(value, 0, 0);
            builder.uniform1i("indexValue", index::get, changes);
            builder.uniform1b(ONCE, "enabled", () -> {
                calls.incrementAndGet();
                checkInts(id, "indexValue", value);
                return value != 0;
            });
            builder.uniform1f(PER_FRAME, "factor", () -> (float) value);
            builder.uniform2i(ONCE, "pair", () -> new Vector2i(value));
            builder.uniform3i(PER_FRAME, "triple", () -> new Vector3i(value));
            builder.uniform4i("mask", () -> new Vector4i(value, value, value, value + 1), changes);
            builder.uniform2f(ONCE, "scale", () -> new Vector2f(value));
            builder.uniform3f(PER_FRAME, "offset", () -> new Vector3f(value));
            builder.uniformVanilla3f(PER_FRAME, "origin", () -> new Vec3d(value, value, value));
            builder.uniform4f(PER_FRAME, "tint", () -> new Vector4f(value, value, value, value + 1));
            builder.uniform4fArray("weights", () -> new float[]{value, value, value, value}, changes);
            builder.uniformMatrix(PER_FRAME, "transform", () -> transform);
            var program = builder.build();
            try {
                program.use();
                assertAll(
                    () -> checkInts(id, "enabled", value != 0 ? 1 : 0),
                    () -> checkInts(id, "pair", value, value),
                    () -> checkInts(id, "triple", value, value, value),
                    () -> checkInts(id, "mask", value, value, value, value + 1),
                    () -> checkFloats(id, "factor", value),
                    () -> checkFloats(id, "scale", value, value),
                    () -> checkFloats(id, "offset", value, value, value),
                    () -> checkFloats(id, "origin", value, value, value),
                    () -> checkFloats(id, "tint", value, value, value, value + 1),
                    () -> checkFloats(id, "weights", value, value, value, value),
                    () -> checkFloats(id, "transform", transform.get(new float[16])));
                program.use();
                assertEquals(1, calls.get());
                index.incrementAndGet();
                changes.run();
                checkInts(id, "indexValue", index.get());
                transform.translate(0, 1, 0);
                ProgramUniforms.refreshActiveUniforms();
                checkFloats(id, "transform", transform.get(new float[16]));
                return id;
            } finally {
                Program.unbind();
                program.destroy();
            }
        }
    }

    private static void checkInts(int program, String name, int... expected) {
        int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertTrue(location >= 0, name);
        var buffer = BufferUtils.createIntBuffer(expected.length);
        GLSMPrograms.glGetUniform(program, location, buffer);
        int[] actual = new int[expected.length];
        buffer.rewind().get(actual);
        assertArrayEquals(expected, actual, name);
    }

    private static void checkFloats(int program, String name, float... expected) {
        int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertTrue(location >= 0, name);
        var buffer = BufferUtils.createFloatBuffer(expected.length);
        GLSMPrograms.glGetUniform(program, location, buffer);
        float[] actual = new float[expected.length];
        buffer.rewind().get(actual);
        assertArrayEquals(expected, actual, name);
    }

    @Test
    void firstZeroVectorOverridesTheShaderInitializer() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int program = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            uniform vec3 tint = vec3(1.0, 2.0, 3.0);
            out vec4 color;
            void main() { color = vec4(tint, 1.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            int location = GL20.glGetUniformLocation(program, "tint");
            float[] actual = new float[3];
            GL20.glGetUniformfv(program, location, actual);
            assertArrayEquals(new float[] {1, 2, 3}, actual);
            new Vector3Uniform(location, Vector3f::new).update();
            GL20.glGetUniformfv(program, location, actual);
            assertArrayEquals(new float[] {0, 0, 0}, actual);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
        }
    }
}
