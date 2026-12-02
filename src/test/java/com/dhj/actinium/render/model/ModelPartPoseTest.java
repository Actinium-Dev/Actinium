package com.dhj.actinium.render.model;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModelPartPoseTest {
    @Test
    void matchesVanillaMatrixCallsForBothEntrypoints() {
        final Random random = new Random(0x413c);
        for (int i = 0; i < 250; i++) {
            final ModelRenderer part = part(random);
            final Matrix4f parent = new Matrix4f().translation(random.nextFloat(), -7, 3)
                .rotateY(random.nextFloat()).scale(1.25f, -0.7f, 0.5f);
            final float scale = (i % 5 == 0) ? 0 : random.nextFloat() * 0.4f - 0.2f;
            for (boolean single : new boolean[] {false, true}) {
                final Matrix4f actual = new Matrix4f(parent);
                ModelPartPose.apply(actual, part, scale, single);
                assertMatrixEquals(vanilla(parent, part, scale, single), actual);
                final Matrix4f composed = new Matrix4f().zero();
                ModelPartPose.compose(parent, composed, part, scale, single);
                assertMatrixEquals(actual, composed);
            }
        }
    }

    @Test
    void carriesParentPoseIntoChildrenAndKeepsSiblingSourceIntact() {
        final Random random = new Random(0x1272);
        final ModelRenderer parent = part(random);
        final ModelRenderer child = part(random);
        final ModelRenderer sibling = part(random);
        final float scale = 1.0f / 16;
        final Matrix4f base = new Matrix4f().translation(2, 9, -13).rotateZ(0.23f);
        final Matrix4f parentPose = new Matrix4f(base);
        ModelPartPose.apply(parentPose, parent, scale, false);
        final Matrix4f childPose = new Matrix4f(parentPose);
        ModelPartPose.apply(childPose, child, scale, false);
        assertMatrixEquals(vanilla(vanilla(base, parent, scale, false), child, scale, false), childPose);
        final Matrix4f siblingPose = new Matrix4f(parentPose);
        ModelPartPose.apply(siblingPose, sibling, scale, false);
        assertMatrixEquals(vanilla(vanilla(base, parent, scale, false), sibling, scale, false), siblingPose);
        assertMatrixEquals(vanilla(base, parent, scale, false), parentPose);
    }

    @Test
    void zeroRotationAndPivotPreserveOffsetAndSinglePartOmitsOffset() {
        final ModelRenderer part = new ModelRenderer(new ModelBase() {});
        part.offsetX = 0.7f;
        part.offsetY = -0.1f;
        part.offsetZ = 1.2f;
        final Matrix4f base = new Matrix4f().rotateXYZ(0.2f, -0.4f, 0.8f);
        final Matrix4f recursive = new Matrix4f(base);
        ModelPartPose.apply(recursive, part, 0.0625f, false);
        assertMatrixEquals(vanilla(base, part, 0.0625f, false), recursive);
        final Matrix4f single = new Matrix4f(base);
        ModelPartPose.apply(single, part, 0.0625f, true);
        assertMatrixEquals(base, single);
    }

    @Test
    void directCompositionHandlesTranslationAndIdentityWithAffineAndProjectiveParents() {
        final ModelRenderer part = new ModelRenderer(new ModelBase() {
        });
        for (Matrix4f parent : new Matrix4f[]{
            new Matrix4f().translation(2, -3, 4).rotateXYZ(0.2F, -0.4F, 0.8F).scale(-1, 2, 0.5F),
            new Matrix4f().perspective(1.1F, 1.5F, 0.1F, 100F)
        }) {
            for (int variant = 0; variant < 4; variant++) {
                part.offsetX = (variant & 1) == 0 ? 0 : 0.7F;
                part.rotationPointY = (variant & 2) == 0 ? 0 : -3F;
                for (boolean single : new boolean[]{false, true}) {
                    final Matrix4f saved = new Matrix4f(parent);
                    final Matrix4f result = new Matrix4f().zero();
                    ModelPartPose.compose(parent, result, part, -0.25F, single);
                    assertMatrixEquals(vanilla(saved, part, -0.25F, single), result);
                    assertMatrixEquals(saved, parent);
                }
            }
        }
    }

    private static ModelRenderer part(Random random) {
        final ModelRenderer part = new ModelRenderer(new ModelBase() {});
        part.offsetX = random.nextFloat() - 0.5f;
        part.offsetY = random.nextFloat() - 0.5f;
        part.offsetZ = random.nextFloat() - 0.5f;
        part.rotationPointX = random.nextFloat() * 30 - 15;
        part.rotationPointY = random.nextFloat() * 30 - 15;
        part.rotationPointZ = random.nextFloat() * 30 - 15;
        part.rotateAngleX = random.nextFloat() * 8 - 4;
        part.rotateAngleY = random.nextFloat() * 8 - 4;
        part.rotateAngleZ = random.nextFloat() * 8 - 4;
        return part;
    }

    private static Matrix4f vanilla(Matrix4fc parent, ModelRenderer part, float scale, boolean single) {
        final Matrix4fStack matrices = new Matrix4fStack(4);
        matrices.set(parent);
        if (!single) matrices.translate(part.offsetX, part.offsetY, part.offsetZ);
        matrices.pushMatrix();
        matrices.translate(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale);
        if (single) {
            rotate(matrices, part.rotateAngleY, 0, 1, 0);
            rotate(matrices, part.rotateAngleX, 1, 0, 0);
            rotate(matrices, part.rotateAngleZ, 0, 0, 1);
        } else {
            rotate(matrices, part.rotateAngleZ, 0, 0, 1);
            rotate(matrices, part.rotateAngleY, 0, 1, 0);
            rotate(matrices, part.rotateAngleX, 1, 0, 0);
        }
        return new Matrix4f(matrices);
    }

    private static void rotate(Matrix4f pose, float radians, float x, float y, float z) {
        final float degrees = radians * (180.0F / (float) Math.PI);
        if (degrees != 0) pose.rotate((float) Math.toRadians(degrees), x, y, z);
    }

    private static void assertMatrixEquals(Matrix4fc expected, Matrix4fc actual) {
        final float[] a = expected.get(new float[16]);
        final float[] b = actual.get(new float[16]);
        for (int i = 0; i < a.length; i++) assertEquals(a[i], b[i], 0.000002f, "matrix component " + i);
    }
}
