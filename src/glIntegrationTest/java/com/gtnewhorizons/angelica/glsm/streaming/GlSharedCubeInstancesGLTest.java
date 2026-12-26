package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GlSharedCubeInstancesGLTest extends GLStateManagerIntegrationFixture {
    private boolean previousStorageSupport;
    private int previousGlslVersion;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GlSharedCubeInstancesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        previousStorageSupport = RenderSystem.supportsBufferStorage();
        previousGlslVersion = RenderSystem.getMaxGlslVersion();
        assumeTrue(GlSharedCubeInstancesImpl.isSupported(RENDER_BACKEND));
        RenderSystem.initializeGlslCapabilityForTesting(430);
    }

    @AfterEach
    void restoreCapabilities() {
        RenderSystem.setBufferStorageSupportForTesting(previousStorageSupport);
        RenderSystem.initializeGlslCapabilityForTesting(previousGlslVersion);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void multipleReservationsDrawWithRelativeReferencesAndRestoreStorage(boolean persistent) {
        assumeTrue(!persistent || GL.getCapabilities().OpenGL44 || GL.getCapabilities().GL_ARB_buffer_storage);
        RenderSystem.setBufferStorageSupportForTesting(persistent);
        final String vertex = """
            #version 330
            uniform int entityId;
            uniform int blockEntityId;
            uniform int currentRenderedItemId;
            uniform vec4 entityColor;
            varying vec4 result;
            void main() {
                result = vec4(float(entityId) / 255.0, float(blockEntityId) / 255.0,
                    float(currentRenderedItemId) / 255.0, entityColor.a) * gl_Color;
                gl_Position = ftransform();
            }
            """;
        final var patched = TransformPatcher.patchAttributesInstanced(vertex, null, null, null,
            "#version 330\nvarying vec4 result; void main() { gl_FragData[0] = result; }",
            InputAvailability.of(true, true), Instancing.SHARED_CUBE);
        final ProgramBuilder builder = ProgramBuilder.begin("sharedCubeBackend", patched.get(PatchShaderType.VERTEX),
            null, patched.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
        builder.uniformMatrix(ONCE, "iris_ProjectionMatrix", Matrix4f::new);
        builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
        builder.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase, GpuModelDrawState::setPartBaseListener);
        final Program program = builder.build();
        final int partCount = 64;
        final int alignedBatch = (partCount + 1) * GpuCubeLayout.PART_STRIDE;
        final GpuCubeInstances instances = new GlSharedCubeInstancesImpl(RENDER_BACKEND, 3 * alignedBatch);
        final ByteBuffer part = BufferUtils.createByteBuffer(partCount * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer reference = BufferUtils.createByteBuffer(GpuCubeLayout.REFERENCE_STRIDE);
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        final int externalStorage = GLSMBuffers.glGenBuffers();
        final int previousBase = GpuModelDrawState.partBase();
        try {
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glClearColor(0, 0, 0, 0);
            final CubeParams[] cubes = {
                new CubeParams(0, 0, 0, 1, 1, 0.125F, 0, 0, 0.125F, 0.125F, 0.125F, 0.125F)
            };
            final int descriptor = instances.register(cubes, null, 0, 0, 1, 1);
            reference.putInt(0, 0).putInt(4, descriptor);
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(part), new Matrix4f().translate(-0.5F, -0.5F, 0),
                0x00F000F0, -1, 0x80000000, InstancedAttribs.packEntityInfo(51, 102, 153), 1);
            final long beforeFences = GlStreamingRing.totalFencesIssued();
            final long first = instances.prepare(part, partCount, reference, 1);
            final int firstEpoch = instances.epoch();
            final int firstBuffer = instances.bufferId();
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(part), new Matrix4f().translate(-0.5F, -0.5F, 0),
                0x00F000F0, -1, 0x40000000, InstancedAttribs.packEntityInfo(153, 51, 102), 1);
            final long second = instances.prepare(part, partCount, reference, 1);
            if (persistent) assertEquals(beforeFences, GlStreamingRing.totalFencesIssued());
            final int alignment = RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, externalStorage);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, alignment * 3L, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 6, externalStorage, alignment, alignment);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, externalStorage);
            GpuModelDrawState.setPartBase(37);
            GLSMVertexInput.glBindVertexArray(UnitCubeMesh.vao());
            program.use();
            draw(instances, second, pixel);
            assertPixel(pixel, 153, 51, 102, 64);
            draw(instances, first, pixel);
            assertPixel(pixel, 51, 102, 153, 128);
            instances.finishDraws();
            final long third = instances.prepare(part, partCount, reference, 1);
            assertTrue(instances.canReplay(first, firstEpoch, firstBuffer));
            draw(instances, third, pixel);
            assertPixel(pixel, 153, 51, 102, 64);
            draw(instances, first, pixel);
            assertPixel(pixel, 51, 102, 153, 128);
            instances.finishDraws();
            assertEquals(beforeFences, GlStreamingRing.totalFencesIssued());

            final long fourth = instances.prepare(part, partCount, reference, 1);
            if (persistent) {
                assertFalse(instances.canReplay(first, firstEpoch, firstBuffer));
                assertEquals(beforeFences + 1, GlStreamingRing.totalFencesIssued());
            }
            draw(instances, fourth, pixel);
            assertPixel(pixel, 153, 51, 102, 64);
            instances.finishDraws();
            instances.endFrame();
            assertFalse(instances.canReplay(first, firstEpoch, firstBuffer));
            assertEquals(beforeFences + (persistent ? 2 : 0), GlStreamingRing.totalFencesIssued());
            assertEquals(37, GpuModelDrawState.partBase());
            assertEquals(externalStorage, RENDER_BACKEND.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 6));
            assertEquals(alignment, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, 6));
            assertEquals(alignment, RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 6));
            assertEquals(externalStorage, GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GpuModelDrawState.setPartBase(previousBase);
            Program.unbind();
            program.destroy();
            GLSMVertexInput.glBindVertexArray(0);
            UnitCubeMesh.delete();
            instances.destroy();
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
            GLSMBuffers.glDeleteBuffers(externalStorage);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void largeReservationsWrapOnlyAfterConsumptionAndInvalidateEarlierInputs(boolean deferred) {
        assumeTrue(GL.getCapabilities().OpenGL44 || GL.getCapabilities().GL_ARB_buffer_storage);
        RenderSystem.setBufferStorageSupportForTesting(true);
        final int part = GpuCubeLayout.PART_STRIDE;
        final int reference = GpuCubeLayout.REFERENCE_STRIDE;
        final GlCubeInputBuffer input = new GlCubeInputBuffer(RENDER_BACKEND, 5 * part, part, reference, deferred);
        final long beforeFences = GlStreamingRing.totalFencesIssued();
        try {
            input.prepare(part, reference, (parts, refs) -> MemoryUtilities.memPutInt(parts, 17));
            final int original = input.bufferId();
            final int epoch = input.epoch();
            if (deferred) {
                input.prepare(4 * part, reference, (parts, refs) -> MemoryUtilities.memPutInt(parts, 23));
                assertNotEquals(original, input.bufferId());
                assertEquals(epoch, input.epoch());
                assertEquals(4 * part + reference, input.copiedBytes());
            }
            assertEquals(beforeFences, GlStreamingRing.totalFencesIssued());
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, original);
            final ByteBuffer result = BufferUtils.createByteBuffer(Integer.BYTES);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, result);
            assertEquals(17, result.getInt(0));
            input.finishDraws();
            input.prepare(4 * part, reference, (parts, refs) -> MemoryUtilities.memPutInt(parts, 31));
            assertEquals(original, input.bufferId());
            assertNotEquals(epoch, input.epoch());
            assertEquals(0, input.partOffset());
            assertEquals(beforeFences + 1, GlStreamingRing.totalFencesIssued());
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, result);
            assertEquals(31, result.getInt(0));
            input.finishDraws();
            input.endFrame();
            input.endFrame();
            assertEquals(beforeFences + 2, GlStreamingRing.totalFencesIssued());
        } finally {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            input.destroy();
        }
    }

    private static void draw(GpuCubeInstances instances, long token, ByteBuffer pixel) {
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        instances.bind(token);
        try {
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, 1);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        } finally {
            instances.unbind();
        }
    }

    private static void assertPixel(ByteBuffer pixel, int red, int green, int blue, int alpha) {
        assertEquals(red, pixel.get(0) & 255, 1);
        assertEquals(green, pixel.get(1) & 255, 1);
        assertEquals(blue, pixel.get(2) & 255, 1);
        assertEquals(alpha, pixel.get(3) & 255, 1);
    }
}
