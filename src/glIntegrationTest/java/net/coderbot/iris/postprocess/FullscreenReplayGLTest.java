package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FullscreenReplayGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL46);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FullscreenReplayGLTest");
        GLStateManager.recreateDefaultVertexArray();
        RenderSystem.initializeGlslCapabilityForTesting(460);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
    }

    @Test
    void fragmentReadsSeeOldStorageAndOnlyCoveredPixelsChangeAfterTheQuad() {
        var stages = RwImageStoreExtractor.tryExtractCompositeFragment("""
            #version 460 core
            layout(std430, binding=0) buffer Values { int bits[]; };
            layout(location=0) out vec4 color;
            void main() {
                int i = int(gl_FragCoord.y) * 4 + int(gl_FragCoord.x);
                int old = bits[i];
                bits[i] = old + int(2.0 * gl_FragCoord.z);
                color = vec4(old);
            }
            """, null, "composite");
        var uniforms = new CustomUniforms.Builder().build();
        try (var builder = ProgramBuilder.beginCompute("composite", stages.computeSource(), IntSets.EMPTY_SET)) {
            var program = builder.buildCompute();
            int buffer = GLSMBuffers.glGenBuffers();
            try {
                int[] initial = {2, 2, 2, 2, 2, 2, 2, 2};
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
                GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, initial, GL15.GL_DYNAMIC_READ);
                var replay = new PassPrograms(uniforms).replay(program, stages.computeSource());
                replay.beforeDraw(uniforms, 2, 1, 4, 3, 4, 2);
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

    @Test
    void vertexAtomicsAndTheirVaryingsPrecedeAllFragmentWorkgroups() {
        assumeTrue(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING);
        var stages = RwImageStoreExtractor.tryExtractCompositeFragment("""
            #version 460 core
            layout(std430, binding=0) buffer State { int bits[]; } state;
            flat in int old;
            layout(location=0) out int result;
            void main() {
                int vs = 3;
                result = old + atomicAdd(state.bits[int(gl_FragCoord.x)], vs);
            }
            """, """
            #version 460 core
            layout(std430, binding=0) buffer State { int bits[]; } vs;
            flat out int old;
            void main() {
                int state = 1;
                old = atomicAdd(vs.bits[gl_VertexID], state);
                vec2 p = vec2(1 - (gl_VertexID & 1), 1 - (gl_VertexID >> 1));
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """, "composite");
        var uniforms = new CustomUniforms.Builder().build();
        var programs = new PassPrograms(uniforms);
        int target = GL43.GL_SHADER_STORAGE_BUFFER;
        int buffer = GLSMBuffers.glGenBuffers();
        try (var builder = ProgramBuilder.beginCompute("composite", stages.computeSource(), IntSets.EMPTY_SET)) {
            var program = programs.own(builder.buildCompute());
            GLSMBuffers.glBindBufferBase(target, 0, buffer);
            GLSMBuffers.glBufferData(target, new int[]{5, 5, 5, 5, 0, 0, 0, 0, 0}, GL15.GL_DYNAMIC_READ);
            try (var replay = programs.replay(program, stages.computeSource())) {
                replay.beforeDraw(uniforms, 0, 0, 9, 1, 9, 1);
                int[] pixels = new int[18];
                GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                GLSMBuffers.glGetBufferSubData(target, (3L + RwImageStoreExtractor.parseVertexWords(stages.computeSource())) * Integer.BYTES, pixels);
                assertArrayEquals(new int[]{1, 11, 1, 11, 1, 11, 1, 11, 1, 5, 1, 5, 1, 5, 1, 5, 1, 5}, pixels);
            }
            assertArrayEquals(new int[]{9, 9, 9, 9, 3, 3, 3, 3}, read());
            try (var clipped = programs.replay(program, stages.computeSource())) {
                clipped.beforeDraw(uniforms, 10, 0, 9, 1, 9, 1);
            }
            assertArrayEquals(new int[]{10, 10, 10, 10, 3, 3, 3, 3}, read());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            programs.release(null);
            GLSMBuffers.glBindBufferBase(target, 0, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void atomicResultIsComputedOnceAndTheQuadRestoresThePreviousRange() {
        int slot = RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING;
        assumeTrue(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > slot);
        var stages = RwImageStoreExtractor.tryExtractCompositeFragment("""
            #version 460 core
            layout(std430, binding=0) buffer Values { int bits[]; };
            layout(location=0) out int result;
            void main() { result = atomicAdd(bits[int(gl_FragCoord.x)], 1); }
            """, null, "composite");
        var uniforms = new CustomUniforms.Builder().build();
        var programs = new PassPrograms(uniforms);
        int target = GL43.GL_SHADER_STORAGE_BUFFER;
        int buffer = GLSMBuffers.glGenBuffers();
        int previous = GLSMBuffers.glGenBuffers();
        try (var builder = ProgramBuilder.beginCompute("composite", stages.computeSource(), IntSets.EMPTY_SET)) {
            var program = programs.own(builder.buildCompute());
            var replay = programs.replay(program, stages.computeSource());
            int alignment = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
            GLSMBuffers.glBindBuffer(target, previous);
            GLSMBuffers.glBufferData(target, alignment + 32L, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferRange(target, slot, previous, alignment, 32);
            GLSMBuffers.glBindBufferBase(target, 0, buffer);
            GLSMBuffers.glBufferData(target, new int[]{4, 8, 9, 2, 0, 0, 0, 0}, GL15.GL_DYNAMIC_READ);
            try (replay) {
                replay.beforeDraw(uniforms, 1, 0, 4, 1, 3, 1);
                assertNotEquals(previous, GLSMBuffers.getIndexedBufferBinding(target, slot));
                int[] results = new int[7];
                GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                GLSMBuffers.glGetBufferSubData(target, 0, results);
                assertArrayEquals(new int[]{1, 0, 2, 1, 8, 1, 9}, results);
            }
            replay.afterDraw(uniforms, 1, 0, 4, 1, 3, 1);
            assertEquals(previous, GLSMBuffers.getIndexedBufferBinding(target, slot));
            assertEquals(alignment, GLSMQueries.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, slot));
            assertEquals(32, GLSMQueries.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot));
            assertEquals(buffer, GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            assertArrayEquals(new int[]{4, 9, 10, 2, 0, 0, 0, 0}, read());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            programs.release(null);
            GLSMBuffers.glBindBufferBase(target, slot, 0);
            GLSMBuffers.glBindBufferBase(target, 0, 0);
            GLSMBuffers.glDeleteBuffers(previous);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    private static int[] read() {
        int[] values = new int[8];
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, values);
        return values;
    }
}
