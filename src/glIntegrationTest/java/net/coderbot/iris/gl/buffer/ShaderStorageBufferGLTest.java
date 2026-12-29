package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.shaderpack.FilledIndirectPointer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    @Test
    void dispatchUsesReallocatedStorageAndChecksTheNewExtent() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        RenderSystem.initializeGlslCapabilityForTesting(430);
        var storage = new ShaderStorageBuffer(1, new ShaderStorageInfo(Integer.BYTES, true, 1, 1));
        int program = GL41.glCreateShaderProgramv(GL43.GL_COMPUTE_SHADER, """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=1) buffer Command { uint result; uint args[]; };
            void main() { result = uint(args.length()); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            storage.resizeIfRelative(4, 1);
            var pointer = new FilledIndirectPointer(storage, Integer.BYTES);
            for (int width : new int[] {8, 5}) {
                storage.resizeIfRelative(width, 1);
                RenderSystem.clearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R32UI, pointer.offset(),
                    3 * Integer.BYTES, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, new int[] {1});
                RenderSystem.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, pointer.buffer());
                RenderSystem.dispatchComputeIndirect(pointer.offset());
                GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                int[] result = new int[1];
                GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
                assertEquals(width - 1, result[0]);
            }
            storage.resizeIfRelative(3, 1);
            assertThrows(IllegalArgumentException.class, pointer::buffer);
        } finally {
            GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
            storage.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void failedResizePreservesTheBufferAndIndirectCommand(@TempDir Path shaders) throws IOException {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        byte[] seed = {4, 3, 2, 1, 7};
        Files.write(shaders.resolve("seed.bin"), seed);
        var buffer = new ShaderStorageBuffer(0, new ShaderStorageInfo(1, true, 1, 1, "seed.bin"), shaders);
        try {
            buffer.resizeIfRelative(16, 1);
            int previous = buffer.getId();
            var pointer = new FilledIndirectPointer(buffer, Integer.BYTES);
            assertThrows(UncheckedIOException.class, () -> buffer.resizeIfRelative(4, 1));
            assertEquals(previous, pointer.buffer());
            assertEquals(previous, GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(16, buffer.getSize());
            var actual = BufferUtils.createByteBuffer(16);
            GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
            byte[] bytes = new byte[16];
            actual.get(bytes);
            assertArrayEquals(Arrays.copyOf(seed, 16), bytes);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            buffer.destroy();
        }
    }

    @Test
    void uploadsTheExactFileBytesAndZeroFillsTheTail(@TempDir Path shaders) throws IOException {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        byte[] seed = {1, (byte) 0xfa, 0, (byte) 0x90, 4};
        Files.write(shaders.resolve("seed.bin"), seed);
        for (int size : new int[]{seed.length, seed.length + 14}) {
            assertFileContents(shaders, new ShaderStorageInfo(size, false, 1, 1, "seed.bin"), seed);
        }
    }

    private static void assertFileContents(Path shaders, ShaderStorageInfo info, byte[] seed) {
        final int size = Math.toIntExact(info.size());
        var buffer = new ShaderStorageBuffer(0, info, shaders);
        try {
            buffer.allocate(size);
            assertEquals(info.size(), GL32.glGetBufferParameteri64(GL43.GL_SHADER_STORAGE_BUFFER, GL15.GL_BUFFER_SIZE));
            var readback = BufferUtils.createByteBuffer(size);
            GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, readback);
            byte[] contents = new byte[size];
            readback.get(contents);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertArrayEquals(Arrays.copyOf(seed, size), contents);
        } finally {
            buffer.destroy();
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
