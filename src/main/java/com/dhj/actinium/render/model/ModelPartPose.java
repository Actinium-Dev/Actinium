package com.dhj.actinium.render.model;

import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Computes the same local transforms as the 1.12.2 model renderer. */
public final class ModelPartPose {
    private static long cpuCompositions;
    private ModelPartPose() {}

    /** Applies the local pose; the single-part entry omits offsets and changes rotation order. */
    public static void apply(Matrix4f pose, ModelRenderer part, float scale, boolean single) {
        compose(pose, pose, part, scale, single);
    }

    /**
     * Writes a part pose directly from its parent without a separate matrix copy before translation.
     */
    public static void compose(Matrix4fc parent, Matrix4f pose, ModelRenderer part, float scale, boolean single) {
        recordCpuComposition();
        final boolean pivot = part.rotationPointX != 0 || part.rotationPointY != 0 || part.rotationPointZ != 0;
        if (!single && (part.offsetX != 0 || part.offsetY != 0 || part.offsetZ != 0)) {
            parent.translate(part.offsetX, part.offsetY, part.offsetZ, pose);
            if (pivot)
                pose.translate(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale);
        } else if (pivot) {
            parent.translate(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale, pose);
        } else {
            pose.set(parent);
        }
        if (single) {
            rotateY(pose, part.rotateAngleY);
            rotateX(pose, part.rotateAngleX);
            rotateZ(pose, part.rotateAngleZ);
        } else {
            rotateZ(pose, part.rotateAngleZ);
            rotateY(pose, part.rotateAngleY);
            rotateX(pose, part.rotateAngleX);
        }
    }

    /** Counts local model-node matrices actually composed on the CPU. */
    public static long cpuCompositions() { return cpuCompositions; }

    static void recordCpuComposition() { cpuCompositions++; }

    static float glRadians(float radians) {
        return (float) Math.toRadians(radians * (180.0F / (float) Math.PI));
    }

    private static void rotateX(Matrix4f pose, float angle) {
        if (angle != 0.0F) pose.rotateX(glRadians(angle));
    }

    private static void rotateY(Matrix4f pose, float angle) {
        if (angle != 0.0F) pose.rotateY(glRadians(angle));
    }

    private static void rotateZ(Matrix4f pose, float angle) {
        if (angle != 0.0F) pose.rotateZ(glRadians(angle));
    }
}
