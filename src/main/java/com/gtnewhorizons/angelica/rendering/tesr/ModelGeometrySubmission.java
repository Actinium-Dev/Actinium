package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/** Connects validated geometry handles to the current renderer without exposing backend resources. */
interface ModelGeometrySubmission {
    /** Checks the active scope before a local tree performs any CPU composition. */
    boolean isAvailable();

    /** Resolves material eligibility before evaluating a borrowed local tree. */
    boolean submitLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color, int overlay,
                        long info, @Nullable ResourceLocation texture, TesrMaterial material);

    /** Queues a single instance and takes ownership of the pose before returning. */
    boolean submit(TemplateBuffer template, float[] matrix, int offset, int light, int color, int overlay,
                   long info, @Nullable ResourceLocation texture, TesrMaterial material);

    /** Checks eligibility once and queues every instance, or returns false without queueing any. */
    boolean submitBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                        int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                        int instanceCount, @Nullable ResourceLocation texture, TesrMaterial material);

    /** Retires the owner's resources after any already queued uses have completed. */
    void retire(TemplateBuffer template);
}
