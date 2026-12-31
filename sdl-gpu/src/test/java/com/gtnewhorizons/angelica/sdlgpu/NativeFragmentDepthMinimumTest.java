package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeFragmentDepthMinimumTest extends MipSamplingFixture {
    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int UNIT = 3;
    private int image;
    private int buffer;

    @BeforeAll
    static void capabilities() {
        RenderSystem.initializeGlslCapabilityForTesting(460);
    }

    @AfterEach
    void release() {
        backend.disable(GL11.GL_DEPTH_TEST);
        backend.disable(GL11.GL_STENCIL_TEST);
        backend.stencilFunc(GL11.GL_ALWAYS, 0, -1);
        backend.disable(GL11.GL_SCISSOR_TEST);
        backend.depthFunc(GL11.GL_LESS);
        backend.bindBufferBase(SSBO, 0, 0);
        backend.deleteBuffers(buffer);
        backend.bindImageTexture(UNIT, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
    }

    private void setup(String coverage, float... values) {
        int color = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_RGBA32F, 4, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, color, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        backend.viewport(0, 0, 4, 1);
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        image = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_R32F, values.length, 1);
        var initial = BufferUtils.createByteBuffer(values.length * Float.BYTES);
        for (float value : values) initial.putFloat(value);
        backend.textureSubImage2D(image, 0, 0, 0, values.length, 1, GL11.GL_RED, GL11.GL_FLOAT, initial.flip());
        backend.bindImageTexture(UNIT, image, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        buffer = backend.genBuffers();
        backend.bindBuffer(SSBO, buffer);
        backend.bufferData(SSBO, new int[3], GL15.GL_DYNAMIC_DRAW);
        backend.bindBufferBase(SSBO, 0, buffer);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            layout(std430,binding=0) buffer Counts { int count[]; };
            void main() {
                atomicAdd(count[gl_VertexID], 1);
                gl_Position = vec4(position,0,1);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location=0) out vec4 color;
            layout(r32ui) uniform uimage2D depths;
            uniform vec4 projection;
            float linear(float depth) {
                depth = depth * 2.0 - 1.0;
                return 1.0 / (depth * projection.z + projection.w);
            }
            void main() {
                %s
                    imageAtomicMin(depths, ivec2(gl_FragCoord.xy), floatBitsToUint(linear(gl_FragCoord.z)));
                color = vec4(7.0);
            }
            """.formatted(coverage));
        use(program);
        int unit = backend.getUniformLocation(program, "depths");
        assertTrue(unit >= 0);
        backend.uniform1i(unit, UNIT);
        backend.uniform4f(backend.getUniformLocation(program, "projection"), 0, 0, 1, .5f);
    }

    private void check(float[] expectedColor, float... expectedDepth) {
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT
            | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        var pixels = BufferUtils.createFloatBuffer(16);
        backend.readPixels(0, 0, 4, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        var depths = BufferUtils.createByteBuffer(expectedDepth.length * Float.BYTES);
        backend.bindTexture(TARGET, image);
        backend.getTexImage(TARGET, 0, GL11.GL_RED, GL11.GL_FLOAT, depths);
        var counts = BufferUtils.createByteBuffer(3 * Integer.BYTES);
        backend.bindBuffer(SSBO, buffer);
        backend.getBufferSubData(SSBO, 0, counts);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        int[] actual = new int[3];
        counts.rewind().asIntBuffer().get(actual);
        assertArrayEquals(new int[]{1, 1, 1}, actual);
        for (int i = 0; i < 4; i++) assertEquals(expectedColor[i], pixels.get(i * 4), .0001f, "color " + i);
        for (int i = 0; i < expectedDepth.length; i++)
            assertEquals(expectedDepth[i], depths.getFloat(i * Float.BYTES), .0001f, "depth " + i);
    }

    @Test
    void storeSurvivesLateDepthRejectionButRespectsDiscardAndExistingMinima() {
        setup("if (gl_FragCoord.x < 1.0) discard; if (gl_FragCoord.x < 3.0)", 9, 9, 1, 9);
        int depth = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH24_STENCIL8, 4, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, TARGET, depth, 0);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.depthFunc(GL11.GL_NEVER);
        check(new float[4], 9, 2, 1, 9);
    }

    @Test
    void onlyCoveredFragmentsStoreBeforeLateStencilRejection() {
        setup("", 9, 9, 9, 9);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 1,-1, -1,1}, GL15.GL_STATIC_DRAW);
        int stencil = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH24_STENCIL8, 4, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, TARGET, stencil, 0);
        backend.enable(GL11.GL_STENCIL_TEST);
        backend.stencilFunc(GL11.GL_NEVER, 0, -1);
        check(new float[4], 2, 2, 9, 9);
    }

    @Test
    void smallerImageKeepsTheOriginalViewportAndScissor() {
        setup("", 9, 9, 9);
        backend.viewport(1, 0, 4, 1);
        backend.enable(GL11.GL_SCISSOR_TEST);
        backend.scissor(2, 0, 2, 1);
        check(new float[]{0, 0, 7, 7}, 9, 9, 2);
    }

    @Test
    void largerImageCannotExtendTheOriginalFramebuffer() {
        setup("", 9, 9, 9, 9, 9, 9);
        backend.viewport(0, 0, 6, 1);
        check(new float[]{7, 7, 7, 7}, 2, 2, 2, 2, 9, 9);
    }
}
