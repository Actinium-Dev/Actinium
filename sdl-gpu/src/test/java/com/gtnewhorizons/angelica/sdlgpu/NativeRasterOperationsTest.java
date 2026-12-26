package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeRasterOperationsTest extends MipSamplingFixture {
    @ParameterizedTest
    @ValueSource(ints = {GL14.GL_DEPTH_COMPONENT24, GL30.GL_DEPTH_COMPONENT32F})
    void polygonOffsetScalesWithUnits(int format) {
        colorTarget();
        int depth = texture(TARGET);
        backend.texImage2D(TARGET, 0, format, 2, 1, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, depth, 0);
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, backend.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0.5, 1.0); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location = 0) out vec4 color;
            void main() { color = vec4(1.0); }
            """);
        use(program);
        backend.depthMask(true);
        backend.depthFunc(GL11.GL_LESS);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.enable(GL11.GL_POLYGON_OFFSET_FILL);
        try {
            float baseline = drawDepth(0);
            assertEquals(0.75f, baseline, Math.ulp(0.75f));
            float offset = drawDepth(8) - baseline;
            if (format == GL30.GL_DEPTH_COMPONENT32F) {
                assertEquals(16, offset / Math.ulp(baseline), 2);
            } else {
                // The Vulkan driver determines the fixed-point depth bias resolution.
                assertTrue(offset > 0);
                assertEquals(offset * 2, drawDepth(16) - baseline, 2 * Math.ulp(baseline));
            }
        } finally {
            backend.polygonOffset(0, 0);
            backend.disable(GL11.GL_POLYGON_OFFSET_FILL);
            backend.disable(GL11.GL_DEPTH_TEST);
        }
    }

    private float drawDepth(float units) {
        backend.clearDepth(1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        backend.polygonOffset(0, units);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var texel = BufferUtils.createFloatBuffer(1);
        backend.readPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, texel);
        return texel.get(0);
    }

    @Test
    void discardSuppressesClearsUntilDisabled() {
        colorTarget();
        backend.clearColor(0.25f, 0, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.enable(GL30.GL_RASTERIZER_DISCARD);
        try {
            backend.clearColor(0.75f, 0, 0, 1);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            assertEquals(0.25f, readRed());
        } finally {
            backend.disable(GL30.GL_RASTERIZER_DISCARD);
        }
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        assertEquals(0.75f, readRed());
    }

    private float readRed() {
        var texel = BufferUtils.createFloatBuffer(4);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, texel);
        return texel.get(0);
    }
}
