package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A two-pixel target with independent source color and destination clear color. */
final class BackendDraw implements AutoCloseable {
    private final RenderBackend gl = RENDER_BACKEND;
    private final int fbo = gl.genFramebuffers();
    private final int texture = gl.genTextures();
    private final int vao = gl.genVertexArrays();
    private final int vertices = gl.genBuffers();
    private final int program = gl.createProgram();
    private int tint;

    void prepare(int destination) {
        prepare(destination, GL11.GL_RGBA8);
    }

    void prepare(int destination, int format) {
        gl.bindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        gl.bindTexture(GL11.GL_TEXTURE_2D, texture);
        gl.texImage2D(GL11.GL_TEXTURE_2D, 0, format, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        gl.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        gl.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        gl.viewport(0, 0, 2, 1);
        gl.clearColor(channel(destination, 24), channel(destination, 16), channel(destination, 8), channel(destination, 0));
        gl.clear(GL11.GL_COLOR_BUFFER_BIT);

        gl.bindVertexArray(vao);
        gl.bindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
        gl.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1, -1, 3, -1, -1, 3}, GL15.GL_STATIC_DRAW);
        gl.enableVertexAttribArray(0);
        gl.vertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 2 * Float.BYTES, 0);
        attach(GL20.GL_VERTEX_SHADER, """
            #version 330 core
            layout(location=0) in vec2 pos;
            void main() { gl_Position = vec4(pos, 0.0, 1.0); }
            """);
        attach(GL20.GL_FRAGMENT_SHADER, """
            #version 330 core
            uniform vec4 tint;
            layout(location=0) out vec4 color;
            void main() { color = tint; }
            """);
        gl.linkProgram(program);
        assertEquals(GL11.GL_TRUE, gl.getProgrami(program, GL20.GL_LINK_STATUS), () -> gl.getProgramInfoLog(program, 4096));
        gl.useProgram(program);
        tint = gl.getUniformLocation(program, "tint");
        assertTrue(tint >= 0);
    }

    private void attach(int stage, String source) {
        int shader = gl.createShader(stage);
        try {
            gl.shaderSource(shader, source);
            gl.compileShader(shader);
            assertEquals(GL11.GL_TRUE, gl.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> gl.getShaderInfoLog(shader, 4096));
            gl.attachShader(program, shader);
        } finally {
            gl.deleteShader(shader);
        }
    }

    private static float channel(int rgba, int shift) {
        return ((rgba >>> shift) & 255) / 255f;
    }

    void setTint(int rgba) {
        gl.uniform4f(tint, channel(rgba, 24), channel(rgba, 16), channel(rgba, 8), channel(rgba, 0));
    }

    void draw(int rgba) {
        setTint(rgba);
        gl.drawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    void assertPixels(int left, int right) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(8);
        gl.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int i = 0; i < 8; i++) {
            int expected = i < 4 ? left : right;
            assertEquals((expected >>> (24 - (i % 4) * 8)) & 255, Byte.toUnsignedInt(pixels.get(i)), "RGBA byte " + i);
        }
        assertEquals(GL11.GL_NO_ERROR, gl.getError());
    }

    @Override
    public void close() {
        gl.disable(GL11.GL_COLOR_LOGIC_OP);
        gl.logicOp(GL11.GL_COPY);
        gl.disable(GL11.GL_BLEND);
        gl.blendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        gl.disable(GL11.GL_SCISSOR_TEST);
        gl.colorMask(true, true, true, true);
        gl.useProgram(0);
        gl.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        gl.bindVertexArray(0);
        gl.deleteProgram(program);
        gl.deleteFramebuffers(fbo);
        gl.deleteTextures(texture);
        gl.deleteVertexArrays(vao);
        gl.deleteBuffers(vertices);
    }
}
