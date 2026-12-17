package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ShaderStorageBufferGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void clearsFixedAndResizedStorageToZero() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var fixed = new ShaderStorageBuffer(0, new ShaderStorageInfo(16, false, 1f, 1f));
        var scaled = new ShaderStorageBuffer(1, new ShaderStorageInfo(Integer.BYTES, true, 0.5f, 0.5f));
        try {
            fixed.allocate(fixed.getSize());
            assertZeroed(fixed, 4);
            scaled.resizeIfRelative(8, 6);
            assertZeroed(scaled, 12);
        } finally {
            scaled.destroy();
            fixed.destroy();
        }
    }

    private static void assertZeroed(ShaderStorageBuffer buffer, int words) {
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer.getId());
        int[] data = new int[words];
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, data);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertArrayEquals(new int[words], data);
    }
}
