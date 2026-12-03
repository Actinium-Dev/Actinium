package com.dhj.actinium.render.model;

import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseSource;
import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Retains local model snapshots for GPU evaluation and demand-driven CPU geometry. */
public interface ModelPoseBatch extends ModelPoseSource {
    /** Allocates reusable native input storage and primitive hierarchy indices. */
    static ModelPoseBatch create() { return new ModelPoseBatchImpl(); }

    /** Copies an outer renderer matrix and returns its index for subsequent nodes. */
    int addRoot(Matrix4fc pose);

    /** Reuses the latest root while the supplied context and tracked matrix generation are unchanged. */
    int addRoot(Matrix4fc pose, Object context, int generation);

    /** Snapshots a local transform so later animation updates cannot change queued geometry. */
    int addNode(ModelRenderer part, float scale, boolean single, int parent, int root);

    /**
     * Snapshots numeric local parameters without creating a ModelRenderer. The pivot is already scaled;
     * radians follow the renderer's float degree conversion. A parent must belong to the selected root.
     */
    int addNode(int parent, int root, float offsetX, float offsetY, float offsetZ,
                float pivotX, float pivotY, float pivotZ, float radiansX, float radiansY, float radiansZ, boolean single);

    /** Computes and caches only the ancestor chain required by a CPU geometry consumer. */
    Matrix4f pose(int node, Matrix4f destination);

    /** Begins a new pass while retaining allocated storage. */
    void clear();

    /** Releases native inputs and CPU pose caches. */
    void delete();

    /** Counts retained native buffers and primitive hierarchy arrays. */
    long allocatedBytes();
}
