package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GlGpuCubeInstancesGLTest extends GLStateManagerIntegrationFixture {
    private boolean previousStorageSupport;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GlGpuCubeInstancesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        previousStorageSupport = RenderSystem.supportsBufferStorage();
        assumeTrue(GlGpuCubeInstancesImpl.isSupported(RENDER_BACKEND));
    }

    @Test
    void extensionShaderLanguageCompilesOnTheAdvertisedDevice() {
        final var capabilities = GL.getCapabilities();
        assumeTrue(capabilities.OpenGL42 && capabilities.GL_ARB_compute_shader
            && capabilities.GL_ARB_shader_storage_buffer_object && capabilities.GL_ARB_program_interface_query);
        final int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        final int program = GL20.glCreateProgram();
        try {
            GL20.glShaderSource(shader, GlGpuCubeInstancesImpl.shaderSource(false));
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
        } finally {
            GL20.glDeleteProgram(program);
            GL20.glDeleteShader(shader);
        }
    }

    @AfterEach
    void restoreCapabilities() {
        RenderSystem.setBufferStorageSupportForTesting(previousStorageSupport);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sharedInputsExpandToTheExistingCubeRecords(boolean persistent) {
        final var capabilities = GL.getCapabilities();
        assumeTrue(!persistent || capabilities.OpenGL44 || capabilities.GL_ARB_buffer_storage);
        RenderSystem.setBufferStorageSupportForTesting(persistent);
        final CubeParams[] cubes = {
            new CubeParams(-3, 2, -1, 6, 4, 8, .125f, .25f, -.25f, .125f, .0625f, .125f),
            new CubeParams(1, -5, 3, 2, 9, 4, .375f, .125f, .0625f, .375f, .125f, .0625f)
        };
        final float[][] poses = {
            new Matrix4f().translate(-7, 2, 11).rotateXYZ(.21f, -.44f, .13f).scale(.8f, 1.3f, 2).get(new float[16]),
            new Matrix4f().translate(15, -4, -9).rotateYXZ(-.8f, .3f, .56f).get(new float[16])
        };
        final int[] colors = {0x7F396DA1, 0xEC5B28F3};
        final int[] overlays = {0xA37E5498, 0x5F84C210};
        final int[] lights = {0x00F000A0, 0x001200D0};
        final long[] ids = {InstancedAttribs.packEntityInfo(19, 0, 15), InstancedAttribs.packEntityInfo(-1, 31, 8)};
        final float[] scales = {.0625f, -.03125f};
        final float[] region = {.25f, .125f, .5f, .25f};
        final ByteBuffer parts = BufferUtils.createByteBuffer(poses.length * GpuCubeLayout.PART_STRIDE);
        for (int part = 0; part < poses.length; part++) {
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(parts) + (long) part * GpuCubeLayout.PART_STRIDE,
                poses[part], 0, lights[part], colors[part], overlays[part], ids[part], scales[part]);
        }
        final int[][] order = {{1, 0}, {0, 1}, {1, 1}, {0, 0}};
        final ByteBuffer references = BufferUtils.createByteBuffer(order.length * GpuCubeLayout.REFERENCE_STRIDE);
        final ByteBuffer expected = BufferUtils.createByteBuffer(order.length * CubeInstancedAttribs.STRIDE);
        final GpuCubeInstances instances = new GlGpuCubeInstancesImpl(RENDER_BACKEND);
        try {
            final int first = instances.register(cubes, region, region[0], region[1], region[2], region[3]);
            assertEquals(first, instances.register(cubes, region, region[0], region[1], region[2], region[3]));
            for (int instance = 0; instance < order.length; instance++) {
                final int part = order[instance][0];
                final int cube = order[instance][1];
                references.putInt(instance * GpuCubeLayout.REFERENCE_STRIDE, part);
                references.putInt(instance * GpuCubeLayout.REFERENCE_STRIDE + Integer.BYTES, first + cube);
                final long output = MemoryUtilities.memAddress(expected) + (long) instance * CubeInstancedAttribs.STRIDE;
                cubes[cube].writeRows(output, poses[part], 0, scales[part]);
                InstancedAttribs.writeTail(output, colors[part], overlays[part], ids[part]);
                InstancedAttribs.writeLightmap(output + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, lights[part]);
                cubes[cube].writeTexture(output, region[0], region[1], region[2], region[3]);
            }
            final long token = instances.prepare(parts, poses.length, references, order.length);
            final ByteBuffer actual = read(instances, token, order.length);
            assertEquals(expected, actual);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            instances.destroy();
        }
    }

    @Test
    void laterUploadsKeepEarlierRecordsUntilFrameEnd() {
        final GpuCubeInstances instances = new GlGpuCubeInstancesImpl(RENDER_BACKEND);
        try {
            final CubeParams[] cubes = {new CubeParams(-1, -1, -1, 2, 2, 2, 0, 0, .25f, .25f, .25f, .25f)};
            final int descriptor = instances.register(cubes, null, 0, 0, 1, 1);
            final ByteBuffer parts = BufferUtils.createByteBuffer(GpuCubeLayout.PART_STRIDE);
            final ByteBuffer refs = BufferUtils.createByteBuffer(GpuCubeLayout.REFERENCE_STRIDE);
            refs.putInt(0, 0).putInt(4, descriptor);
            writePart(parts, new Matrix4f().translate(1, 2, 3));
            final long first = instances.prepare(parts, 1, refs, 1);
            final ByteBuffer firstBytes = read(instances, first, 1);
            writePart(parts, new Matrix4f().translate(-9, -8, -7));
            final long second = instances.prepare(parts, 1, refs, 1);
            assertNotEquals(first, second);
            assertEquals(firstBytes, read(instances, first, 1));
            assertNotEquals(firstBytes, read(instances, second, 1));
            final int epoch = instances.epoch();
            instances.endFrame();
            assertNotEquals(epoch, instances.epoch());
            instances.prepare(parts, 1, refs, 1);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            instances.destroy();
        }
    }

    @Test
    void invalidatedGeometryReplacesDescriptorsAtTheFrameBoundary() {
        final GpuCubeInstances instances = new GlGpuCubeInstancesImpl(RENDER_BACKEND);
        try {
            final CubeParams[] previous = {new CubeParams(0, 0, 0, 2, 2, 2, 0, 0, .25f, .25f, .25f, .25f)};
            final ByteBuffer parts = BufferUtils.createByteBuffer(GpuCubeLayout.PART_STRIDE);
            final ByteBuffer refs = BufferUtils.createByteBuffer(GpuCubeLayout.REFERENCE_STRIDE);
            writePart(parts, new Matrix4f());
            refs.putInt(0, 0).putInt(4, instances.register(previous, null, 0, 0, 1, 1));
            final ByteBuffer oldBytes = read(instances, instances.prepare(parts, 1, refs, 1), 1);
            instances.endFrame();
            final int epoch = instances.epoch();
            instances.invalidateDescriptors();
            assertNotEquals(epoch, instances.epoch());
            final CubeParams[] replacement = {new CubeParams(3, -4, 5, 7, 8, 9, .25f, .125f, .5f, .25f, .125f, .375f)};
            refs.putInt(4, instances.register(replacement, null, 0, 0, 1, 1));
            final ByteBuffer actual = read(instances, instances.prepare(parts, 1, refs, 1), 1);
            final ByteBuffer expected = BufferUtils.createByteBuffer(CubeInstancedAttribs.STRIDE);
            final long pointer = MemoryUtilities.memAddress(expected);
            replacement[0].writeRows(pointer, new Matrix4f().get(new float[16]), 0, .0625f);
            InstancedAttribs.writeTail(pointer, 0xFFFFFFFF, 0, InstancedAttribs.DEFAULT_ENTITY_IDS);
            InstancedAttribs.writeLightmap(pointer + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, 0x00F000F0);
            replacement[0].writeTexture(pointer, 0, 0, 1, 1);
            assertNotEquals(oldBytes, actual);
            assertEquals(expected, actual);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            instances.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void computePreservesProgramsAndIndexedRanges(boolean bypass) {
        final GpuCubeInstances instances = new GlGpuCubeInstancesImpl(RENDER_BACKEND);
        final int[] buffers = new int[4];
        final int alignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        final int callerProgram = callerProgram();
        final int previousProgram = GLStateManager.getActiveProgram();
        final boolean previousBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.BYPASS_CACHE = bypass;
        try {
            for (int binding = 0; binding < buffers.length; binding++) {
                buffers[binding] = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffers[binding]);
                GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, alignment * 3L, GL15.GL_DYNAMIC_DRAW);
                if ((binding & 1) == 0) {
                    GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, binding,
                        buffers[binding], alignment, alignment);
                } else {
                    GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, buffers[binding]);
                }
            }
            GLSMPrograms.glUseProgram(callerProgram);
            final CubeParams[] cubes = {new CubeParams(0, 0, 0, 1, 1, 1, 0, 0, .25f, .25f, .25f, .25f)};
            final int descriptor = instances.register(cubes, null, 0, 0, 1, 1);
            final ByteBuffer parts = BufferUtils.createByteBuffer(GpuCubeLayout.PART_STRIDE);
            final ByteBuffer refs = BufferUtils.createByteBuffer(GpuCubeLayout.REFERENCE_STRIDE);
            writePart(parts, new Matrix4f());
            refs.putInt(0, 0).putInt(4, descriptor);
            instances.prepare(parts, 1, refs, 1);
            assertEquals(callerProgram, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(callerProgram, GLStateManager.getActiveProgram());
            assertEquals(buffers[3], GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            for (int binding = 0; binding < buffers.length; binding++) {
                assertEquals(buffers[binding], RENDER_BACKEND.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, binding));
                assertEquals((binding & 1) == 0 ? alignment : 0,
                    RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, binding));
                assertEquals((binding & 1) == 0 ? alignment : 0L,
                    RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, binding));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(previousProgram);
            GL20.glDeleteProgram(callerProgram);
            for (int binding = 0; binding < buffers.length; binding++) {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, 0);
                GLSMBuffers.glDeleteBuffers(buffers[binding]);
            }
            instances.destroy();
            GLStateManager.BYPASS_CACHE = previousBypass;
        }
    }

    @Test
    void storageBindingCacheFollowsBaseRangeAndDeletion() {
        final int buffer = GLSMBuffers.glGenBuffers();
        final int alignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, alignment * 4L, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 1, buffer, alignment, alignment * 2L);
            assertEquals(buffer, GLStateManager.ctx().boundStorageBuffer);
            assertEquals(alignment, GLStateManager.ctx().storageBufferOffsets[1]);
            assertEquals(alignment * 2L, GLStateManager.ctx().storageBufferSizes[1]);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, buffer);
            assertEquals(0, GLStateManager.ctx().storageBufferOffsets[1]);
            assertEquals(0, GLStateManager.ctx().storageBufferSizes[1]);
            GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 1, buffer, alignment, alignment);
        } finally {
            GLSMBuffers.glDeleteBuffers(buffer);
        }
        assertEquals(0, GLStateManager.ctx().boundStorageBuffer);
        assertEquals(0, GLStateManager.ctx().storageBufferBindings[1]);
        assertEquals(0, GLStateManager.ctx().storageBufferOffsets[1]);
        assertEquals(0, GLStateManager.ctx().storageBufferSizes[1]);
        assertEquals(0, RENDER_BACKEND.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 1));
    }

    private static ByteBuffer read(GpuCubeInstances instances, long token, int cubes) {
        GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, instances.bufferId());
        final ByteBuffer result = BufferUtils.createByteBuffer(cubes * CubeInstancedAttribs.STRIDE);
        GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, token, result);
        return result;
    }

    private static void writePart(ByteBuffer parts, Matrix4f matrix) {
        GpuCubeLayout.writePart(MemoryUtilities.memAddress(parts), matrix.get(new float[16]), 0,
            0x00F000F0, 0xFFFFFFFF, 0, InstancedAttribs.DEFAULT_ENTITY_IDS, .0625f);
    }

    private static int callerProgram() {
        final int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        GL20.glShaderSource(shader, "#version 430\nlayout(local_size_x=1) in; void main() {}\n");
        GL20.glCompileShader(shader);
        assertTrue(GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != 0, GL20.glGetShaderInfoLog(shader));
        final int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, shader);
        GL20.glLinkProgram(program);
        GL20.glDeleteShader(shader);
        assertTrue(GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != 0, GL20.glGetProgramInfoLog(program));
        return program;
    }
}
