package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeClipZRemapTest extends MipSamplingFixture {
    @ParameterizedTest
    @CsvSource({"0,0.25", "1,0.5", "2,0.75"})
    void convertsDepthOnceOnEveryMainExitAndLeavesHelperReturnsAlone(int path, float expected) {
        int color = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, color, 0);
        int depth = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH_COMPONENT32F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, depth, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.depthMask(true);
        backend.clearDepth(1.0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            uniform int path;
            void place() {
                gl_Position = vec4(position * 2.0, -1.0, 2.0);
                if (path >= 0) return;
                gl_Position.z = 2.0;
            }
            void main() {
                place();
                if (path == 0) return;
                else gl_Position.z += 1.0;
                for (int i = 0; i < path; ++i) {
                    if (path == 1) return;
                    gl_Position.z += 0.5;
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location = 0) out vec4 color;
            void main() { color = vec4(gl_FragCoord.z); }
            """);
        use(program);
        backend.uniform1i(backend.getUniformLocation(program, "path"), path);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        var value = BufferUtils.createFloatBuffer(1);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        backend.readPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(expected, value.get(0), 1e-6f);
        assertEquals(expected, Byte.toUnsignedInt(pixel.get(0)) / 255f, 1f / 255f);
    }
}
