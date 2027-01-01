package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeViewportScissorTest extends MipSamplingFixture {
    @Test
    void consecutiveViewportsDrawBothHalvesOfOnePass() {
        colorTarget();
        int value = solidColorProgram();
        backend.viewport(0, 0, 1, 1);
        draw(value, .25f);
        backend.viewport(1, 0, 1, 1);
        draw(value, .75f);
        assertRow(0, .25f, .75f);
    }

    @Test
    void togglingScissorPreservesItsBoxAcrossViewportChanges() {
        colorTarget();
        int value = solidColorProgram();
        backend.scissor(1, 0, 1, 1);
        backend.enable(GL11.GL_SCISSOR_TEST);
        try {
            draw(value, .25f);
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.viewport(1, 0, 1, 1);
            draw(value, .5f);
            backend.viewport(0, 0, 1, 1);
            draw(value, .75f);
            backend.enable(GL11.GL_SCISSOR_TEST);
            backend.viewport(0, 0, 2, 1);
            draw(value, 1f);
            assertRow(0, .75f, 1f);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
        }
    }

    @Test
    void fractionalViewportRestoresDrawingAfterEmptyViewports() {
        colorTarget();
        int value = solidColorProgram();
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.viewport(0, 0, 0, 1);
        draw(value, .25f);
        backend.viewport(0, 0, 2, 0);
        draw(value, .5f);
        backend.viewportIndexed(0, .75f, 0, 1.25f, 1);
        draw(value, .75f);
        assertRow(0, 0, .75f);
    }

    @Test
    void emptyScissorRejectsEveryDrawUntilTheBoxChanges() {
        colorTarget();
        int value = solidColorProgram();
        draw(value, .25f);
        backend.enable(GL11.GL_SCISSOR_TEST);
        try {
            backend.scissor(2, 0, 1, 1);
            draw(value, .5f);
            backend.viewport(1, 0, 1, 1);
            draw(value, .75f);
            backend.viewport(0, 0, 2, 1);
            backend.scissor(-1, 0, 2, 1);
            draw(value, 1f);
            assertRow(0, 1f, .25f);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
        }
    }

    @Test
    void switchingMipLevelsUsesTheActiveNonzeroColorAttachment() {
        int target = texture(TARGET);
        backend.texStorage2D(TARGET, 2, GL30.GL_RGBA32F, 4, 2);
        int slot = GL30.GL_COLOR_ATTACHMENT1;
        backend.drawBuffers(slot);
        backend.readBuffer(slot);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, slot, TARGET, target, 1);
        int value = solidColorProgram();
        draw(value, .25f);
        assertRow(0, .25f, .25f);

        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, slot, TARGET, target, 0);
        backend.viewport(0, 0, 4, 2);
        draw(value, .5f);
        backend.enable(GL11.GL_SCISSOR_TEST);
        try {
            backend.scissor(2, 1, 2, 1);
            draw(value, .75f);
            assertRow(0, .5f, .5f, .5f, .5f);
            assertRow(1, .5f, .5f, .75f, .75f);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
        }
    }

    private int solidColorProgram() {
        int program = sampledProgram(Stage.FRAGMENT, "uniform float value;", "vec4(value)");
        return backend.getUniformLocation(program, "value");
    }

    private void draw(int location, float value) {
        backend.uniform1f(location, value);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private void assertRow(int y, float... expected) {
        var pixels = BufferUtils.createFloatBuffer(expected.length * 4);
        backend.readPixels(0, y, expected.length, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        for (int x = 0; x < expected.length; x++) {
            assertEquals(expected[x], pixels.get(x * 4), "pixel (" + x + ", " + y + ")");
        }
    }
}
