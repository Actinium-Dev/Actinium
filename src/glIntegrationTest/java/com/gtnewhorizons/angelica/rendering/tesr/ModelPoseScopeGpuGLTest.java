package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometry;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometryProvider;
import com.gtnewhorizons.angelica.api.tesr.ModelPoseScope;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.streaming.GlGpuModelPoseTransformsImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseTransforms;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ModelPoseScopeGpuGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelPoseScopeGpuGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        assumeTrue(GL.getCapabilities().OpenGL43 && GlGpuModelPoseTransformsImpl.isSupported(RENDER_BACKEND));
    }

    @Test
    void externalNumericScopeUsesTheSameMatricesAsNativeGpuEvaluation() {
        final ModelPoseBatch[] nativeSource = new ModelPoseBatch[1];
        final RecordingSubmission submission = new RecordingSubmission();
        final ModelGeometryProvider provider = new ModelGeometryProviderImpl(submission, () -> {
            nativeSource[0] = ModelPoseBatch.create();
            return nativeSource[0];
        });
        final ModelGeometry geometry = provider.register(new int[4 * 8], 4, ModelGeometryProvider.QUADS);
        final int partBuffer = GLSMBuffers.glGenBuffers();
        final ByteBuffer parts = MemoryUtilities.memCalloc(4 * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer expected = MemoryUtilities.memCalloc(parts.capacity());
        final GpuModelPoseTransforms transforms = new GlGpuModelPoseTransformsImpl(RENDER_BACKEND);
        try (ModelPoseScope scope = provider.openPoses()) {
            final int root = scope.root(new Matrix4f().translate(3, -4, 5)
                .rotateYXZ(-.32F, .48F, .17F).scale(.5F, 2, -1).get(new float[16]), 0);
            final int parent = scope.node(-1, root, .3F, -.2F, .1F, 1, 2, 3, .1F, -.2F, .3F, false);
            final int child = scope.node(parent, root, .1F, .2F, .3F, -.5F, .25F, .75F, .31F, -.62F, .93F, false);
            final int singleRoot = scope.root(new Matrix4f().translate(-7, 8, -9).get(new float[16]), 0);
            final int single = scope.node(-1, singleRoot, 90, 80, 70, .2F, -.4F, .6F, -.45F, .28F, -.71F, true);
            final int[] selected = {child, single, parent, child};
            for (int index = 0; index < selected.length; index++) {
                assertTrue(scope.trySubmit(geometry, selected[index], 0xA1B2C3D4, 0x00A000F0,
                    0x12345678, 0x0011223344556677L, null, TesrMaterial.CURRENT_STATE));
                final long offset = (long) index * GpuCubeLayout.PART_STRIDE;
                GpuCubeLayout.writeLocalPart(MemoryUtilities.memAddress(parts) + offset, selected[index],
                    0x00A000F0, 0xA1B2C3D4, 0x12345678, 0x0011223344556677L, .0625F);
                GpuCubeLayout.writePart(MemoryUtilities.memAddress(expected) + offset, submission.poses.get(index), 0,
                    0x00A000F0, 0xA1B2C3D4, 0x12345678, 0x0011223344556677L, .0625F);
            }
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, partBuffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, parts, GL15.GL_DYNAMIC_COPY);
            transforms.apply(nativeSource[0], partBuffer, 0, selected.length);
            RENDER_BACKEND.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            final ByteBuffer actual = BufferUtils.createByteBuffer(parts.capacity());
            RENDER_BACKEND.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
            for (int part = 0; part < selected.length; part++) {
                final int start = part * GpuCubeLayout.PART_STRIDE;
                for (int field = 0; field < 48; field += Float.BYTES) {
                    assertEquals(expected.getFloat(start + field), actual.getFloat(start + field), .0001F,
                        "part=" + part + " rowByte=" + field);
                }
                for (int field = 48; field < GpuCubeLayout.PART_NODE; field++) {
                    assertEquals(expected.get(start + field), actual.get(start + field));
                }
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            transforms.destroy();
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(partBuffer);
            if (nativeSource[0] != null) nativeSource[0].delete();
            MemoryUtilities.memFree(parts);
            MemoryUtilities.memFree(expected);
        }
    }

    private static final class RecordingSubmission implements ModelGeometrySubmission {
        @Override
        public boolean submitLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color,
                                   int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            if (!isAvailable()) return false;
            return submit(template, poses.pose(node, new Matrix4f()).get(new float[16]), 0,
                light, color, overlay, info, texture, material);
        }

        @Override
        public boolean isAvailable() { return true; }

        private final List<float[]> poses = new ArrayList<>();

        @Override
        public boolean submit(TemplateBuffer template, float[] matrix, int offset, int light, int color,
                              int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            poses.add(Arrays.copyOfRange(matrix, offset, offset + 16));
            return true;
        }

        @Override
        public boolean submitBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                                   int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                                   int instanceCount, ResourceLocation texture, TesrMaterial material) {
            throw new AssertionError("local pose submissions select one node");
        }

        @Override
        public void retire(TemplateBuffer template) {}
    }
}
