package com.gtnewhorizons.angelica.api.tesr;

import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/**
 * Builds immutable local-pose snapshots for several registered geometries without per-node objects.
 * Scope operations use the render thread. Nested scopes must close in reverse order; the outer
 * scope becomes usable again after its child closes. Root and node indices belong to this scope.
 */
public interface ModelPoseScope extends AutoCloseable {
    /** Copies one complete column-major finite affine model-view matrix and returns its root index. */
    int root(float[] matrix, int matrixOffset);

    /**
     * Adds a node after its parent; -1 selects the given root directly. Offset and pivot use the same
     * units as the registered geometry. The pivot is already scaled. Ordinary nodes apply offset,
     * pivot, then Z/Y/X rotations; single nodes ignore offset and apply pivot, then Y/X/Z rotations.
     * Angles use radians and the 1.12.2 renderer's float degree conversion. A parent uses the same root.
     */
    int node(int parent, int root, float offsetX, float offsetY, float offsetZ,
             float pivotX, float pivotY, float pivotZ, float radiansX, float radiansY, float radiansZ, boolean single);

    /**
     * Queues one geometry with the selected node's complete pose and the attributes of
     * {@link ModelGeometryProvider#trySubmit}. Several geometries may reuse the same node. The
     * required CPU ancestor chain is evaluated once and cached; normal renderer submission then
     * chooses its supported GPU or software path. False queues no instance. Closing the scope
     * preserves already queued geometry and permanently invalidates this scope reference.
     */
    boolean trySubmit(ModelGeometry geometry, int node, int color, int light, int overlay,
                      long packedEntityInfo, @Nullable ResourceLocation texture, TesrMaterial material);

    /** Returns reusable pose storage to the provider; later calls on this reference fail immediately. */
    @Override
    void close();
}
