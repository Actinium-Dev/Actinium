package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GlGpuModelPoseTransformsGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GlGpuModelPoseTransformsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        assumeTrue(GL.getCapabilities().OpenGL43 && GlGpuModelPoseTransformsImpl.isSupported(RENDER_BACKEND));
    }

    @Test
    void layeredPosesMatchCpuRowsPreserveAttributesAndReuseTheVersion() {
        final Matrix4f[] roots = {
            new Matrix4f().translate(3, -4, 5).rotateYXZ(-.32F, .48F, .17F).scale(.5F, 2, -1),
            new Matrix4f().translate(-7, 8, -9).rotateXYZ(.11F, .22F, -.33F)
        };
        final float[][] local = {
            {.3F, -.2F, .1F, 1, 2, 3, 0, 0, 0},
            {.1F, .2F, .3F, -.5F, .25F, .75F, .31F, -.62F, .93F},
            {9, 8, 7, .2F, -.4F, .6F, -.45F, .28F, -.71F},
            {-.3F, .4F, .5F, 0, 0, 0, 0, 0, 0}
        };
        final PoseSource source = new PoseSource(roots, local);
        final Matrix4f cpu = new Matrix4f().translate(17, -18, 19).rotateZ(.27F);
        final Matrix4f[] expectedPoses = {
            apply(roots[0], local[0], false), null, apply(roots[1], local[2], true), null
        };
        expectedPoses[1] = apply(expectedPoses[0], local[1], false);
        expectedPoses[3] = apply(expectedPoses[1], local[3], false);
        final int[] selected = {3, 2, -1, 1, 0, 3};
        final ByteBuffer input = BufferUtils.createByteBuffer((selected.length + 2) * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer expected = BufferUtils.createByteBuffer(input.capacity());
        final long partOffset = GpuCubeLayout.PART_STRIDE;
        for (int part = 0; part < selected.length + 2; part++) {
            final int node = part == 0 || part > selected.length ? -1 : selected[part - 1];
            final long inputAddress = MemoryUtilities.memAddress(input) + (long) part * GpuCubeLayout.PART_STRIDE;
            final long expectedAddress = MemoryUtilities.memAddress(expected) + (long) part * GpuCubeLayout.PART_STRIDE;
            GpuCubeLayout.writePart(inputAddress, cpu, 0x00A000F0, 0xA1B2C3D4, 0x12345678, 0x0011223344556677L, .0625F);
            if (node >= 0) GpuCubeLayout.writeLocalPart(inputAddress, node, 0x00A000F0, 0xA1B2C3D4,
                0x12345678, 0x0011223344556677L, .0625F);
            GpuCubeLayout.writePart(expectedAddress, node < 0 ? cpu : expectedPoses[node],
                0x00A000F0, 0xA1B2C3D4, 0x12345678, 0x0011223344556677L, .0625F);
            expected.putInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_NODE,
                input.getInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_NODE));
            expected.putInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_LOCAL_POSE,
                input.getInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_LOCAL_POSE));
        }
        final int parts = GLSMBuffers.glGenBuffers();
        final int external = GLSMBuffers.glGenBuffers();
        final int callerProgram = callerProgram();
        final GlGpuModelPoseTransformsImpl transforms = new GlGpuModelPoseTransformsImpl(RENDER_BACKEND);
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, parts);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, input, GL15.GL_DYNAMIC_COPY);
            final int alignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, external);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, alignment * 3L, GL15.GL_STATIC_DRAW);
            for (int binding = 0; binding < 5; binding++) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, binding, external, alignment, alignment);
            }
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, external);
            final long baseSize = RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 4);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, parts);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, external);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, parts);
            GLSMPrograms.glUseProgram(callerProgram);
            transforms.apply(source, parts, partOffset, selected.length);
            assertCallerBindings(external, parts, alignment, baseSize, callerProgram);
            assertRowsAndAttributes(expected, read(parts, input.capacity()));

            source.nodes.putFloat(0, 100);
            final long evaluations = transforms.evaluatedNodes();
            final long uploads = transforms.uploadedBytes();
            transforms.apply(source, parts, partOffset, selected.length);
            assertCallerBindings(external, parts, alignment, baseSize, callerProgram);
            assertEquals(evaluations, transforms.evaluatedNodes());
            assertEquals(uploads, transforms.uploadedBytes());
            assertRowsAndAttributes(expected, read(parts, input.capacity()));
            source.version++;
            local[0][0] = 100;
            expectedPoses[0] = apply(roots[0], local[0], false);
            expectedPoses[1] = apply(expectedPoses[0], local[1], false);
            expectedPoses[3] = apply(expectedPoses[1], local[3], false);
            for (int part = 0; part < selected.length; part++) {
                final int node = selected[part];
                if (node < 0) continue;
                final long address = MemoryUtilities.memAddress(expected) + (part + 1L) * GpuCubeLayout.PART_STRIDE;
                GpuCubeLayout.writePart(address, expectedPoses[node], 0x00A000F0, 0xA1B2C3D4,
                    0x12345678, 0x0011223344556677L, .0625F);
                expected.putInt((part + 1) * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_NODE, node);
                expected.putInt((part + 1) * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_LOCAL_POSE, 1);
            }
            transforms.apply(source, parts, partOffset, selected.length);
            assertCallerBindings(external, parts, alignment, baseSize, callerProgram);
            assertRowsAndAttributes(expected, read(parts, input.capacity()));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            transforms.destroy();
            for (int binding = 0; binding < 5; binding++) GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(callerProgram);
            GLSMBuffers.glDeleteBuffers(parts);
            GLSMBuffers.glDeleteBuffers(external);
        }
    }

    @Test
    void appendOnlyForestsUploadAndEvaluateOnlyNewNodesAcrossGrowthAndSourceChanges() {
        final ModelPoseBatch source = ModelPoseBatch.create();
        final ModelPoseBatch other = ModelPoseBatch.create();
        final GlGpuModelPoseTransformsImpl transforms = new GlGpuModelPoseTransformsImpl(RENDER_BACKEND);
        final ByteBuffer input = MemoryUtilities.memAlloc(5 * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer expected = MemoryUtilities.memAlloc(input.capacity());
        final int parts = GLSMBuffers.glGenBuffers();
        final int external = GLSMBuffers.glGenBuffers();
        final Matrix4f rootPose = new Matrix4f().translate(3, -7, 11).rotateXYZ(.2f, -.3f, .4f).scale(.7f, -1.3f, 2);
        final Matrix4f cpu = new Matrix4f().translate(17, -19, 23);
        try {
            final int firstRoot = source.addRoot(rootPose);
            final int initial = append(source, -1, firstRoot, .1f);
            final int child = append(source, initial, firstRoot, .2f);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, parts);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, input.capacity(), GL15.GL_STREAM_DRAW);
            final int alignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, external);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, alignment * 3L, GL15.GL_STATIC_DRAW);
            for (int slot = 0; slot < 5; slot++) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, external, alignment, alignment);
            }
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, external);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, external);
            GLSMPrograms.glUseProgram(0);
            applyAndCheck(transforms, source, new int[] {initial, child, initial, child, -1},
                parts, external, alignment, input, expected, cpu);
            assertEquals(source.nodeCount(), transforms.evaluatedNodes());
            final long generation = source.generation();
            for (int batch = 0; batch < 70; batch++) {
                final int previousRoots = source.rootCount();
                final int previousNodes = source.nodeCount();
                final long previousEvaluations = transforms.evaluatedNodes();
                final long previousUploads = transforms.uploadedBytes();
                final int root = source.addRoot(new Matrix4f(rootPose).translate(batch * .01f, .25f, -.5f));
                final int newParent = append(source, -1, root, -.15f);
                final int newChild = append(source, newParent, root, .35f);
                final int oldParentChild = append(source, child, firstRoot, batch * .001f);
                assertEquals(generation, source.generation());
                applyAndCheck(transforms, source, new int[] {initial, child, newChild, oldParentChild, -1},
                    parts, external, alignment, input, expected, cpu);
                assertEquals(source.nodeCount() - previousNodes, transforms.evaluatedNodes() - previousEvaluations);
                assertEquals((long) (source.rootCount() - previousRoots) * GpuModelPoseLayout.ROOT_STRIDE
                    + (long) (source.nodeCount() - previousNodes) * GpuModelPoseLayout.NODE_STRIDE
                    + (long) (source.nodeCount() - previousNodes) * Integer.BYTES, transforms.uploadedBytes() - previousUploads);
            }
            assertTrue(transforms.copiedBytes() > 0, "Growth must preserve old inputs and GPU matrices through copies");
            final int sameNodeCount = source.nodeCount();
            source.clear();
            assertTrue(source.generation() > generation);
            final int replacementRoot = source.addRoot(new Matrix4f().translate(-101, 203, -307).rotateY(.2f));
            int last = -1;
            for (int node = 0; node < sameNodeCount; node++) last = append(source, -1, replacementRoot, node * .001f);
            long previousEvaluations = transforms.evaluatedNodes();
            applyAndCheck(transforms, source, new int[] {0, 1, last, last, -1}, parts, external,
                alignment, input, expected, cpu);
            assertEquals(sameNodeCount, transforms.evaluatedNodes() - previousEvaluations);
            final int otherRoot = other.addRoot(new Matrix4f().translate(401, -409, 419).scale(1.3f, .5f, -2));
            final int otherNode = append(other, -1, otherRoot, .75f);
            previousEvaluations = transforms.evaluatedNodes();
            applyAndCheck(transforms, other, new int[] {otherNode, otherNode, otherNode, otherNode, -1}, parts,
                external, alignment, input, expected, cpu);
            assertEquals(other.nodeCount(), transforms.evaluatedNodes() - previousEvaluations);
            previousEvaluations = transforms.evaluatedNodes();
            applyAndCheck(transforms, source, new int[] {0, 1, last, last, -1}, parts, external,
                alignment, input, expected, cpu);
            assertEquals(source.nodeCount(), transforms.evaluatedNodes() - previousEvaluations);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            transforms.destroy();
            source.delete();
            other.delete();
            MemoryUtilities.memFree(input);
            MemoryUtilities.memFree(expected);
            for (int slot = 0; slot < 5; slot++) GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(parts);
            GLSMBuffers.glDeleteBuffers(external);
        }
    }

    private static int append(ModelPoseBatch source, int parent, int root, float offset) {
        return source.addNode(parent, root, offset, -.2f, .3f, .4f, -.5f, .6f, .11f, -.22f, .33f, false);
    }

    private static void assertCallerBindings(int external, int parts, int alignment, long baseSize, int program) {
        for (int binding = 0; binding < 5; binding++) {
            final long offset = binding == 4 ? 0 : alignment;
            final long size = binding == 4 ? baseSize : alignment;
            assertEquals(external, RENDER_BACKEND.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, binding));
            assertEquals(offset, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, binding));
            assertEquals(size, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, binding));
            assertEquals(external, GLStateManager.ctx().storageBufferBindings[binding]);
            assertEquals(offset, GLStateManager.ctx().storageBufferOffsets[binding]);
            assertEquals(binding == 4 ? 0 : alignment, GLStateManager.ctx().storageBufferSizes[binding]);
        }
        assertEquals(parts, RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
        assertEquals(parts, GLStateManager.ctx().boundStorageBuffer);
        assertEquals(external, RENDER_BACKEND.getInteger(GL31.GL_COPY_READ_BUFFER));
        assertEquals(external, GLSMBuffers.getBoundCopyReadBuffer());
        assertEquals(parts, RENDER_BACKEND.getInteger(GL31.GL_COPY_WRITE_BUFFER));
        assertEquals(parts, GLSMBuffers.getBoundCopyWriteBuffer());
        assertEquals(program, RENDER_BACKEND.getInteger(GL20.GL_CURRENT_PROGRAM));
        assertEquals(program, GLStateManager.ctx().activeProgram);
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

    private static void applyAndCheck(GlGpuModelPoseTransformsImpl transforms, ModelPoseBatch source, int[] selected,
                                      int parts, int external, int alignment, ByteBuffer input, ByteBuffer expected,
                                      Matrix4f cpu) {
        final Matrix4f pose = new Matrix4f();
        for (int part = 0; part < selected.length; part++) {
            final long in = MemoryUtilities.memAddress(input) + (long) part * GpuCubeLayout.PART_STRIDE;
            final long out = MemoryUtilities.memAddress(expected) + (long) part * GpuCubeLayout.PART_STRIDE;
            final int node = selected[part];
            GpuCubeLayout.writePart(in, cpu, 0x00D000F0, 0xA1B2C3D4, 0x12345678, 0x1122334455667788L, .0625f);
            if (node >= 0) GpuCubeLayout.writeLocalPart(in, node, 0x00D000F0, 0xA1B2C3D4,
                0x12345678, 0x1122334455667788L, .0625f);
            GpuCubeLayout.writePart(out, node < 0 ? cpu : source.pose(node, pose),
                0x00D000F0, 0xA1B2C3D4, 0x12345678, 0x1122334455667788L, .0625f);
            expected.putInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_NODE,
                input.getInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_NODE));
            expected.putInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_LOCAL_POSE,
                input.getInt(part * GpuCubeLayout.PART_STRIDE + GpuCubeLayout.PART_LOCAL_POSE));
        }
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, parts);
        GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, input);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, external);
        transforms.apply(source, parts, 0, selected.length);
        for (int slot = 0; slot < 5; slot++) {
            assertEquals(external, RENDER_BACKEND.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot));
            assertEquals(alignment, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, slot));
            assertEquals(alignment, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot));
        }
        assertEquals(external, RENDER_BACKEND.getInteger(GL31.GL_COPY_READ_BUFFER));
        assertEquals(external, RENDER_BACKEND.getInteger(GL31.GL_COPY_WRITE_BUFFER));
        assertEquals(external, RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
        assertEquals(0, RENDER_BACKEND.getInteger(GL20.GL_CURRENT_PROGRAM));
        assertRowsAndAttributes(expected, read(parts, input.capacity()));
    }

    private static Matrix4f apply(Matrix4f parent, float[] local, boolean single) {
        final Matrix4f result = new Matrix4f(parent);
        if (!single) result.translate(local[0], local[1], local[2]);
        result.translate(local[3], local[4], local[5]);
        if (single) result.rotateY(local[7]).rotateX(local[6]).rotateZ(local[8]);
        else result.rotateZ(local[8]).rotateY(local[7]).rotateX(local[6]);
        return result;
    }

    private static ByteBuffer read(int buffer, int bytes) {
        final ByteBuffer result = BufferUtils.createByteBuffer(bytes);
        RENDER_BACKEND.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        final int previous = GLSMBuffers.getBoundCopyReadBuffer();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer);
            RENDER_BACKEND.getBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, result);
        } finally {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
        }
        return result;
    }

    private static void assertRowsAndAttributes(ByteBuffer expected, ByteBuffer actual) {
        for (int part = 0; part < expected.capacity() / GpuCubeLayout.PART_STRIDE; part++) {
            final int start = part * GpuCubeLayout.PART_STRIDE;
            for (int field = 0; field < 48; field += Float.BYTES) {
                assertEquals(expected.getFloat(start + field), actual.getFloat(start + field), .0001F,
                    "part=" + part + " rowByte=" + field);
            }
            for (int field = 48; field < GpuCubeLayout.PART_STRIDE; field++) {
                assertEquals(expected.get(start + field), actual.get(start + field), "part=" + part + " attributeByte=" + field);
            }
        }
    }

    private static final class PoseSource implements ModelPoseSource {
        private final ByteBuffer roots = BufferUtils.createByteBuffer(2 * GpuModelPoseLayout.ROOT_STRIDE);
        private final ByteBuffer nodes = BufferUtils.createByteBuffer(4 * GpuModelPoseLayout.NODE_STRIDE);
        private final ByteBuffer order = BufferUtils.createByteBuffer(4 * Integer.BYTES);
        private long version = 1;

        private PoseSource(Matrix4f[] rootMatrices, float[][] local) {
            for (int index = 0; index < rootMatrices.length; index++) {
                GpuModelPoseLayout.writeRoot(MemoryUtilities.memAddress(roots) + (long) index * GpuModelPoseLayout.ROOT_STRIDE,
                    rootMatrices[index]);
            }
            final int[] parents = {-1, 0, -1, 1};
            for (int index = 0; index < local.length; index++) {
                final float[] values = local[index];
                GpuModelPoseLayout.writeNode(MemoryUtilities.memAddress(nodes) + (long) index * GpuModelPoseLayout.NODE_STRIDE,
                    values[0], values[1], values[2], values[3], values[4], values[5],
                    values[6], values[7], values[8], parents[index], index == 2 ? 1 : 0, index == 2);
            }
            order.putInt(0, 2).putInt(4, 0).putInt(8, 1).putInt(12, 3);
        }

        @Override public long version() { return version; }
        @Override public ByteBuffer roots() { return roots; }
        @Override public ByteBuffer nodes() { return nodes; }
        @Override public ByteBuffer depthOrder() { return order; }
        @Override public int rootCount() { return 2; }
        @Override public int nodeCount() { return 4; }
        @Override public int depthCount() { return 3; }
        @Override public int depthFirst(int depth) { return depth == 0 ? 0 : depth + 1; }
        @Override public int depthSize(int depth) { return depth == 0 ? 2 : 1; }
    }
}
