package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.dhj.actinium.render.model.ModelPartPose;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometry;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometryProvider;
import com.gtnewhorizons.angelica.api.tesr.ModelPoseScope;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseLayout;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelPoseScopeTest {
    private final List<ModelPoseBatch> allocated = new ArrayList<>();
    private final RecordingSubmission submission = new RecordingSubmission();
    private final ModelGeometryProvider provider = new ModelGeometryProviderImpl(submission, () -> {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        allocated.add(poses);
        return poses;
    });

    @AfterEach
    void releaseNativeStorage() {
        for (ModelPoseBatch poses : allocated) poses.delete();
    }

    @Test
    void numericTreesSnapshotRootsAndReuseTheRequiredCpuAncestorChain() {
        final ModelGeometry first = geometry();
        final ModelGeometry second = geometry();
        final Matrix4f rootMatrix = new Matrix4f().translate(5, -7, 11).rotateXYZ(.3F, -.7F, .2F).scale(.5F, -2, 1.25F);
        final float[] input = new float[20];
        System.arraycopy(rootMatrix.get(new float[16]), 0, input, 2, 16);
        try (ModelPoseScope scope = provider.openPoses()) {
            final int root = scope.root(input, 2);
            Arrays.fill(input, 0);
            final int parent = scope.node(-1, root, .25F, -.5F, .75F, 1, 2, 3, .2F, -.4F, .6F, false);
            final int child = scope.node(parent, root, 100, 200, 300, -.3F, .5F, -.7F, -.1F, .3F, -.5F, true);
            final Matrix4f expected = apply(new Matrix4f(rootMatrix), .25F, -.5F, .75F, 1, 2, 3, .2F, -.4F, .6F, false);
            apply(expected, 100, 200, 300, -.3F, .5F, -.7F, -.1F, .3F, -.5F, true);
            assertTrue(submit(scope, first, child));
            allocated.getFirst().nodes().putFloat(child * GpuModelPoseLayout.NODE_STRIDE, -1000);
            assertTrue(submit(scope, second, child));
            final int unrelatedRoot = scope.root(new Matrix4f().translate(-50, 60, -70).get(new float[16]), 0);
            final int unrelated = scope.node(-1, unrelatedRoot, 0, 0, 0, 1, 2, 3, 0, 0, 0, false);
            assertTrue(submit(scope, second, unrelated));
            assertTrue(submit(scope, first, child));
            final float[] expectedValues = expected.get(new float[16]);
            assertArrayEquals(expectedValues, submission.poses.get(0), .000002F);
            assertArrayEquals(expectedValues, submission.poses.get(1), .000002F);
            assertArrayEquals(expectedValues, submission.poses.get(3), .000002F);
        }
    }

    @Test
    void unavailableScopeRejectsBeforeComposingTheCpuTree() {
        final ModelGeometry geometry = geometry();
        try (ModelPoseScope scope = provider.openPoses()) {
            final int root = scope.root(new Matrix4f().get(new float[16]), 0);
            final int node = scope.node(-1, root, 1, 2, 3, 0, 0, 0, .2F, .3F, .4F, false);
            final long before = ModelPartPose.cpuCompositions();
            submission.available = false;
            assertFalse(provider.isAvailable());
            assertFalse(submit(scope, geometry, node));
            assertEquals(before, ModelPartPose.cpuCompositions());
            submission.available = true;
            assertTrue(provider.isAvailable());
            assertTrue(submit(scope, geometry, node));
            assertTrue(ModelPartPose.cpuCompositions() > before);
        }
    }

    @Test
    void closingReturnsBuffersWithoutRevivingTheOldScopeReference() {
        final ModelPoseScope first = provider.openPoses();
        final int root = first.root(new Matrix4f().get(new float[16]), 0);
        first.node(-1, root, 0, 0, 0, 1, 2, 3, 0, 0, 0, false);
        first.close();
        final ModelPoseScope next = provider.openPoses();
        assertNotSame(first, next);
        assertEquals(1, allocated.size());
        assertThrows(IllegalStateException.class, () -> first.root(new float[16], 0));
        assertThrows(IllegalStateException.class, first::close);
        final int nextRoot = next.root(new Matrix4f().translate(7, 8, 9).get(new float[16]), 0);
        final int node = next.node(-1, nextRoot, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
        assertTrue(submit(next, geometry(), node));
        assertArrayEquals(new Matrix4f().translate(7, 8, 9).get(new float[16]), submission.poses.getFirst());
        next.close();
    }

    @Test
    void nestedScopesEnforceStackOrderAndResumeTheOuterTree() {
        final ModelPoseScope outer = provider.openPoses();
        final int root = outer.root(new Matrix4f().get(new float[16]), 0);
        final ModelPoseScope inner = provider.openPoses();
        assertThrows(IllegalStateException.class, outer::close);
        assertThrows(IllegalStateException.class,
            () -> outer.node(-1, root, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        final int innerRoot = inner.root(new Matrix4f().translate(10, 20, 30).get(new float[16]), 0);
        final int innerNode = inner.node(-1, innerRoot, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
        assertTrue(submit(inner, geometry(), innerNode));
        inner.close();
        final int node = outer.node(-1, root, 1, 2, 3, 0, 0, 0, 0, 0, 0, false);
        assertTrue(submit(outer, geometry(), node));
        outer.close();
        assertEquals(2, allocated.size());
        assertArrayEquals(new Matrix4f().translate(10, 20, 30).get(new float[16]), submission.poses.get(0));
        assertArrayEquals(new Matrix4f().translate(1, 2, 3).get(new float[16]), submission.poses.get(1));
    }

    @Test
    void invalidHierarchyAndRangesFailBeforeAnySubmission() {
        try (ModelPoseScope scope = provider.openPoses()) {
            assertThrows(IndexOutOfBoundsException.class, () -> scope.root(new float[16], 1));
            final int root = scope.root(new Matrix4f().get(new float[16]), 0);
            final int otherRoot = scope.root(new Matrix4f().get(new float[16]), 0);
            final int node = scope.node(-1, root, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
            assertThrows(IllegalArgumentException.class,
                () -> scope.node(node, otherRoot, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
            assertThrows(IndexOutOfBoundsException.class,
                () -> scope.node(100, root, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
            assertThrows(IndexOutOfBoundsException.class,
                () -> scope.node(-1, 100, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
            assertThrows(IndexOutOfBoundsException.class, () -> submit(scope, geometry(), 100));
            assertTrue(submission.poses.isEmpty());
        }
    }

    @Test
    void rejectedAndReleasedGeometryNeverBecomesAQueuedInstance() {
        try (ModelPoseScope scope = provider.openPoses()) {
            final int root = scope.root(new Matrix4f().get(new float[16]), 0);
            final int node = scope.node(-1, root, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
            final ModelGeometry geometry = geometry();
            submission.accepted = false;
            assertFalse(submit(scope, geometry, node));
            provider.release(geometry);
            assertThrows(IllegalStateException.class, () -> submit(scope, geometry, node));
            assertTrue(submission.poses.isEmpty());
        }
    }

    private ModelGeometry geometry() {
        return provider.register(new int[4 * 8], 4, ModelGeometryProvider.QUADS);
    }

    private static boolean submit(ModelPoseScope scope, ModelGeometry geometry, int node) {
        return scope.trySubmit(geometry, node, -1, 0x00F000D0, 0, 19, null, TesrMaterial.CURRENT_STATE);
    }

    private static Matrix4f apply(Matrix4f matrix, float ox, float oy, float oz,
                                  float px, float py, float pz, float rx, float ry, float rz, boolean single) {
        if (!single) matrix.translate(ox, oy, oz);
        matrix.translate(px, py, pz);
        final float x = engineRadians(rx), y = engineRadians(ry), z = engineRadians(rz);
        if (single) matrix.rotateY(y).rotateX(x).rotateZ(z);
        else matrix.rotateZ(z).rotateY(y).rotateX(x);
        return matrix;
    }

    private static float engineRadians(float radians) {
        return (float) Math.toRadians(radians * (180.0F / (float) Math.PI));
    }

    private static final class RecordingSubmission implements ModelGeometrySubmission {
        @Override
        public boolean submitLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color,
                                   int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            if (!available || !accepted) return false;
            return submit(template, poses.pose(node, new Matrix4f()).get(new float[16]), 0,
                light, color, overlay, info, texture, material);
        }

        @Override
        public boolean isAvailable() { return available; }

        private boolean available = true;

        private final List<float[]> poses = new ArrayList<>();
        private boolean accepted = true;

        @Override
        public boolean submit(TemplateBuffer template, float[] matrix, int offset, int light, int color,
                              int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            if (!accepted) return false;
            poses.add(Arrays.copyOfRange(matrix, offset, offset + 16));
            return true;
        }

        @Override
        public boolean submitBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                                   int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                                   int instanceCount, ResourceLocation texture, TesrMaterial material) {
            throw new AssertionError("a local scope submits its selected node directly");
        }

        @Override
        public void retire(TemplateBuffer template) {}
    }
}
