package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FullscreenReplayGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void fragmentReadsSeeOldStorageAndOnlyCoveredPixelsChangeAfterTheQuad() {
        assumeTrue(GL.getCapabilities().OpenGL46);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FullscreenReplayGLTest");
        GLStateManager.recreateDefaultVertexArray();
        RenderSystem.initializeGlslCapabilityForTesting(460);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
        var stages = RwImageStoreExtractor.tryExtract("""
            #version 460 core
            layout(std430, binding=0) buffer Values { int bits[]; };
            layout(location=0) out vec4 color;
            void main() {
                int i = int(gl_FragCoord.y) * 4 + int(gl_FragCoord.x);
                int old = bits[i];
                bits[i] = old + int(2.0 * gl_FragCoord.z);
                color = vec4(old);
            }
            """, PatchShaderType.FRAGMENT, "composite");
        var uniforms = new CustomUniforms.Builder().build();
        try (var builder = ProgramBuilder.beginCompute("composite", stages.computeSource(), IntSets.EMPTY_SET)) {
            var program = builder.buildCompute();
            int buffer = GLSMBuffers.glGenBuffers();
            try {
                int[] initial = {2, 2, 2, 2, 2, 2, 2, 2};
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
                GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, initial, GL15.GL_DYNAMIC_READ);
                var replay = new FullscreenReplay(program, stages.mode());
                replay.beforeDraw(uniforms);
                assertArrayEquals(initial, read());
                replay.afterDraw(uniforms, 2, 1, 4, 3, 4, 2);
                replay.afterDraw(uniforms, -2, -1, 3, 2, 4, 2);
                replay.afterDraw(uniforms, 0, 0, 0, 1, 4, 2);
                replay.afterDraw(uniforms, 4, 1, 1, 1, 4, 2);
                assertArrayEquals(new int[]{3, 2, 2, 2, 2, 2, 3, 3}, read());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
                GLSMBuffers.glDeleteBuffers(buffer);
                program.discard();
            }
        }
    }

    private static int[] read() {
        int[] values = new int[8];
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, values);
        return values;
    }
}
