package com.gtnewhorizons.angelica.api.tesr;

import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/**
 * Registers immutable model geometry and queues instances through the active rendering backend.
 * All operations run on the render thread. Submissions use the host's normal entity or TESR rendering scope.
 */
public interface ModelGeometryProvider {
    /** Reports whether the current render scope and program permit submissions before collecting poses. */
    boolean isAvailable();

    /** Independent point primitives, one vertex each. */
    int POINTS = 0;
    /** Independent line primitives, two vertices each. */
    int LINES = 1;
    /** Independent triangle primitives, three vertices each. */
    int TRIANGLES = 4;
    /** Independent quad primitives, four vertices each. */
    int QUADS = 7;

    /** Opens a nested local-pose scope whose node and matrix storage is reused after close. */
    ModelPoseScope openPoses();

    /**
     * Copies the first {@code vertexCount * 8} words into provider-owned immutable storage.
     * Each vertex stores float bits x/y/z/u/v, ABGR color, signed-byte XYZ normal and packed light.
     * The count must contain complete primitives of one of the four declared list modes.
     * Resource creation remains lazy; callers may change the source array after this method returns.
     */
    ModelGeometry register(int[] packed, int vertexCount, int drawMode);

    /**
     * Replaces a live handle's source after validating and copying the complete replacement.
     * Previously queued instances retain their original geometry; later submissions use the replacement.
     */
    void replace(ModelGeometry geometry, int[] packed, int vertexCount, int drawMode);

    /**
     * Retires cached rendering resources while keeping the immutable source and handle available.
     * The next submission rebuilds its resources through the active backend.
     */
    void invalidate(ModelGeometry geometry);

    /**
     * Retires a handle's resources and closes its lifetime permanently.
     * Subsequent operations on that handle throw {@link IllegalStateException}.
     */
    void release(ModelGeometry geometry);

    /**
     * Queues one instance, copying its pose before returning. Returns false when the current rendering
     * scope cannot accept it, with no queued draw; the caller can render its ordinary path in that case.
     * The matrix contains 16 column-major floats for the complete finite affine model-view transform.
     * Color and overlay are ABGR; light stores block/sky light in its low/high 16 bits. Entity info stores
     * entity, block-entity and item IDs in successive 16-bit fields, with 65535 representing -1.
     * A null texture selects untextured geometry; the material is required. Input arrays are borrowed.
     */
    boolean trySubmit(ModelGeometry geometry, float[] matrix, int matrixOffset, int color, int light,
                      int overlay, long packedEntityInfo, @Nullable ResourceLocation texture, TesrMaterial material);

    /**
     * Queues a batch sharing geometry, texture and material after validating every array range.
     * Matrices start at {@code matrixOffset}, advance by {@code matrixStride} floats (at least 16),
     * and use the same layout as {@link #trySubmit}. Attribute arrays start at {@code instanceOffset}.
     * All instances are accepted together, or false is returned with none queued. An empty batch
     * returns true. Arrays may be reused or changed as soon as this method returns.
     */
    boolean submitBatch(ModelGeometry geometry, float[] matrices, int matrixOffset, int matrixStride,
                        int[] colors, int[] lights, int[] overlays, long[] packedEntityInfos,
                        int instanceOffset, int instanceCount, @Nullable ResourceLocation texture, TesrMaterial material);
}
