package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL41;

import java.util.Arrays;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class VertexWriteReplaysGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(strings = {
        "imageStore(marks[a++], ivec2(b++, 0), uvec4(increment(c), d = 3, 0, 0))",
        "imageAtomicAdd(marks[a++], ivec2(b++, 0), uint(increment(c)) + uint(d = 3))"
    })
    void rasterEvaluatesImageArgumentsOnceInTheOriginalBranch(String operation) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        var replay = RwImageStoreExtractor.tryExtractVertexReplay("""
            #version 460 core
            layout(r32ui) uniform uimage2D marks[1];
            layout(xfb_buffer = 0, xfb_offset = 0) flat out ivec4 captured;
            int increment(inout int value) { return ++value; }
            void main() {
                int a = 0, b = 0, c = 0, d = 0;
                if (gl_VertexID == 0) %s;
                else d = 4;
                captured = ivec4(a, b, c, d);
            }
            """.formatted(operation));
        int program = GL41.glCreateShaderProgramv(GL20.GL_VERTEX_SHADER, replay.strippedSource());
        int vao = GL30.glGenVertexArrays();
        int feedback = GL15.glGenBuffers();
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            GL20.glUseProgram(program);
            GL30.glBindVertexArray(vao);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, feedback);
            int[] values = new int[8];
            GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, (long) values.length * Integer.BYTES, GL15.GL_STREAM_READ);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBeginTransformFeedback(GL11.GL_POINTS);
            GL11.glDrawArrays(GL11.GL_POINTS, 0, 2);
            GL30.glEndTransformFeedback();
            var result = BufferUtils.createIntBuffer(values.length);
            GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, result);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            result.get(values);
            assertArrayEquals(new int[]{1, 1, 1, 3, 0, 0, 0, 4}, values);
        } finally {
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
            GL15.glDeleteBuffers(feedback);
            GL30.glDeleteVertexArrays(vao);
            GL20.glUseProgram(0);
            GL20.glDeleteProgram(program);
        }
    }

    @Test
    void explicitFieldOverridesTheDefaultTextureForReplayOnlySamplerArrays() {
        assumeTrue(GL.getCapabilities().OpenGL46);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var source = RwImageStoreExtractor.tryExtractVertexReplay("""
            #version 460 core
            uniform sampler2D detail[1];
            struct Material { sampler2D mask[2]; };
            uniform Material paint[2];
            layout(rgba32f) writeonly uniform image2D result;
            void main() {
                gl_Position = vec4(1);
                imageStore(result, ivec2(0), texelFetch(detail[0], ivec2(0), 0)
                    + texelFetch(paint[0].mask[0], ivec2(0), 0)
                    + texelFetch(paint[0].mask[1], ivec2(0), 0)
                    + texelFetch(paint[1].mask[1], ivec2(0), 0));
            }
            """);
        var replays = new VertexWriteReplays();
        IntSupplier world = () -> 1;
        IntSupplier override = () -> 2;
        try (var pending = replays.prepare("vertex_replay", source.computeSource(), (samplers, images) -> {
            images.addTextureImage(() -> 3, InternalTextureFormat.RGBA32F, "result");
            samplers.addDefaultSampler(world, "gtexture");
            assertTrue(samplers.hasSampler("paint[0].mask[1]"));
            assertTrue(samplers.addDynamicSampler(override, "paint[0].mask", "paint[1].mask[1]"));
        })) {
            var setup = pending.link.setup();
            var names = Arrays.asList(setup.samplerNames());
            assertSame(world, setup.samplerTextures()[names.indexOf("detail[0]")]);
            assertSame(override, setup.samplerTextures()[names.indexOf("paint[0].mask[0]")]);
            assertSame(world, setup.samplerTextures()[names.indexOf("paint[0].mask[1]")]);
            assertSame(override, setup.samplerTextures()[names.indexOf("paint[1].mask[1]")]);
        }
    }
}
