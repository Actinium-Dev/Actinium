package com.dhj.actinium.render.model;

import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseLayout;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelPoseBatchTest {
    @Test
    void trackedRootReuseFollowsContextAndMatrixGenerationAndEndsAtClear() {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        try {
            final Object context = new Object();
            final Object secondContext = new Object();
            final Matrix4f matrix = new Matrix4f().translate(1, 2, 3);
            final long generation = poses.generation();
            final int root = poses.addRoot(matrix, context, 10);
            final long version = poses.version();
            assertEquals(root, poses.addRoot(matrix, context, 10));
            assertEquals(version, poses.version());
            matrix.translate(4, 5, 6);
            final int changed = poses.addRoot(matrix, context, 11);
            final ModelRenderer part = new ModelRenderer(new ModelBase() {});
            final int node = poses.addNode(part, .0625F, false, -1, changed);
            assertMatrixEquals(matrix, poses.pose(node, new Matrix4f()));
            final int second = poses.addRoot(matrix, secondContext, 11);
            assertTrue(second != changed);
            assertEquals(second, poses.addRoot(matrix, secondContext, 11));
            assertEquals(generation, poses.generation());
            poses.clear();
            assertTrue(poses.generation() > generation);
            matrix.identity().translate(-10, -20, -30);
            final int afterClear = poses.addRoot(matrix, secondContext, 11);
            final int afterClearNode = poses.addNode(part, .0625F, false, -1, afterClear);
            assertMatrixEquals(matrix, poses.pose(afterClearNode, new Matrix4f()));
        } finally {
            poses.delete();
        }
    }

    @Test
    void snapshotsAnimationAndRootMatricesAcrossMultipleTreesAndCachedCpuConsumers() {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        try {
            final Random random = new Random(0x6E6F6465);
            final Matrix4f rootPose = new Matrix4f().translate(5, -7, 11).rotateXYZ(.3F, -.7F, .2F).scale(.5F, -2, 1.25F);
            final Matrix4f secondRootPose = new Matrix4f().translate(-3, 4, -5).rotateYXZ(.6F, -.2F, .4F);
            final int root = poses.addRoot(rootPose);
            final int secondRoot = poses.addRoot(secondRootPose);
            final Matrix4f[] expected = new Matrix4f[300];
            final int[] roots = new int[expected.length];
            final Matrix4f destination = new Matrix4f();
            for (int index = 0; index < expected.length; index++) {
                final ModelRenderer part = part(random);
                final int parent = index % 7 == 0 ? -1 : random.nextInt(index);
                final int selectedRoot = parent < 0 ? (index % 2 == 0 ? root : secondRoot) : roots[parent];
                roots[index] = selectedRoot;
                final float scale = index % 9 == 0 ? 0 : (random.nextFloat() - .5F) * .125F;
                final boolean single = index % 3 == 0;
                expected[index] = new Matrix4f(parent < 0 ? (selectedRoot == root ? rootPose : secondRootPose) : expected[parent]);
                ModelPartPose.apply(expected[index], part, scale, single);
                final int node = poses.addNode(part, scale, single, parent, selectedRoot);
                assertEquals(index, node);
                part.rotateAngleX = 100;
                part.rotateAngleY = -200;
                part.rotateAngleZ = 300;
                part.rotationPointX = -400;
                part.offsetZ = 500;
            }
            rootPose.zero();
            secondRootPose.zero();
            for (int index = expected.length - 1; index >= 0; index--) {
                assertSame(destination, poses.pose(index, destination));
                assertMatrixEquals(expected[index], destination);
                destination.zero();
                assertMatrixEquals(expected[index], poses.pose(index, destination));
            }
        } finally {
            poses.delete();
        }
    }

    @Test
    void depthOrderRemainsParentFirstAfterAppendingAndGrowingEveryBuffer() {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        try {
            final Matrix4f rootPose = new Matrix4f().translate(1, 2, 3);
            final ModelRenderer part = new ModelRenderer(new ModelBase() {});
            part.offsetX = .25F;
            int last = -1;
            int root = -1;
            for (int tree = 0; tree < 330; tree++) {
                root = poses.addRoot(rootPose);
                int parent = -1;
                for (int depth = 0; depth < 19; depth++) {
                    last = poses.addNode(part, .0625F, false, parent, root);
                    parent = last;
                }
            }
            final long version = poses.version();
            final ByteBuffer order = poses.depthOrder();
            final ByteBuffer nodes = poses.nodes();
            final int[] depths = poses.nodeDepths();
            assertSame(order, poses.depthOrder());
            assertEquals(version, poses.version());
            assertEquals(poses.nodeCount() * GpuModelPoseLayout.NODE_STRIDE, nodes.remaining());
            assertEquals(poses.rootCount() * GpuModelPoseLayout.ROOT_STRIDE, poses.roots().remaining());
            int visited = 0;
            final boolean[] seen = new boolean[poses.nodeCount()];
            for (int depth = 0; depth < poses.depthCount(); depth++) {
                for (int index = 0; index < poses.depthSize(depth); index++) {
                    final int node = order.getInt((poses.depthFirst(depth) + index) * Integer.BYTES);
                    final int parent = nodes.getInt(node * GpuModelPoseLayout.NODE_STRIDE + 48);
                    assertEquals(depth, depths[node]);
                    assertTrue(parent < 0 || seen[parent]);
                    seen[node] = true;
                    visited++;
                }
            }
            assertEquals(poses.nodeCount(), visited);
            final Matrix4f expected = new Matrix4f(rootPose).translate(.25F * 19, 0, 0);
            assertMatrixEquals(expected, poses.pose(last, new Matrix4f()));
            final int appended = poses.addNode(part, .0625F, false, last, root);
            assertSame(depths, poses.nodeDepths());
            assertEquals(depths[last] + 1, poses.nodeDepths()[appended]);
            assertTrue(poses.version() > version);
            final ByteBuffer appendedOrder = poses.depthOrder();
            final int deepest = poses.depthCount() - 1;
            assertEquals(appended, appendedOrder.getInt(poses.depthFirst(deepest) * Integer.BYTES));
            expected.translate(.25F, 0, 0);
            assertMatrixEquals(expected, poses.pose(appended, new Matrix4f()));

            final long allocated = poses.allocatedBytes();
            final long beforeClear = poses.version();
            poses.clear();
            assertTrue(poses.version() > beforeClear);
            assertEquals(allocated, poses.allocatedBytes());
            final Matrix4f replacement = new Matrix4f().translate(-100, 200, -300);
            final int replacementRoot = poses.addRoot(replacement);
            part.offsetX = -.5F;
            final int replacementNode = poses.addNode(part, .0625F, true, -1, replacementRoot);
            assertEquals(0, poses.nodeDepths()[replacementNode]);
            assertMatrixEquals(replacement, poses.pose(replacementNode, new Matrix4f()));
            assertEquals(replacementNode, poses.depthOrder().getInt(poses.depthFirst(0) * Integer.BYTES));
        } finally {
            poses.delete();
        }
    }

    private static ModelRenderer part(Random random) {
        final ModelRenderer part = new ModelRenderer(new ModelBase() {});
        part.offsetX = random.nextFloat() - .5F;
        part.offsetY = random.nextFloat() - .5F;
        part.offsetZ = random.nextFloat() - .5F;
        part.rotationPointX = random.nextFloat() * 16 - 8;
        part.rotationPointY = random.nextFloat() * 16 - 8;
        part.rotationPointZ = random.nextFloat() * 16 - 8;
        part.rotateAngleX = random.nextFloat() * 4 - 2;
        part.rotateAngleY = random.nextFloat() * 4 - 2;
        part.rotateAngleZ = random.nextFloat() * 4 - 2;
        return part;
    }

    private static void assertMatrixEquals(Matrix4fc expected, Matrix4fc actual) {
        final float[] a = expected.get(new float[16]);
        final float[] b = actual.get(new float[16]);
        for (int index = 0; index < a.length; index++) assertEquals(a[index], b[index], .000002F, "matrix component " + index);
    }
}
