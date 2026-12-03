package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometry;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometryProvider;
import com.gtnewhorizons.angelica.api.tesr.ModelPoseScope;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;

/** Owns registered source arrays and validates submissions before entering the normal model queue. */
public final class ModelGeometryProviderImpl implements ModelGeometryProvider {
    private final ModelGeometrySubmission submission;
    private final Supplier<ModelPoseBatch> poseFactory;
    private final ArrayDeque<PoseStorage> freePoses = new ArrayDeque<>();
    private ModelPoseScopeImpl currentPoses;

    /** Connects the public provider to the model queue selected by the host renderer. */
    public ModelGeometryProviderImpl() {
        this(new ModelGeometrySubmissionImpl());
    }

    ModelGeometryProviderImpl(ModelGeometrySubmission submission) {
        this(submission, ModelPoseBatch::create);
    }

    ModelGeometryProviderImpl(ModelGeometrySubmission submission, Supplier<ModelPoseBatch> poseFactory) {
        this.submission = Objects.requireNonNull(submission, "submission");
        this.poseFactory = Objects.requireNonNull(poseFactory, "poseFactory");
    }

    @Override
    public ModelPoseScope openPoses() {
        final PoseStorage storage = freePoses.isEmpty() ? new PoseStorage(poseFactory.get()) : freePoses.pop();
        final ModelPoseScopeImpl scope = new ModelPoseScopeImpl(this, storage, currentPoses);
        currentPoses = scope;
        return scope;
    }

    @Override
    public boolean isAvailable() { return submission.isAvailable(); }

    @Override
    public ModelGeometry register(int[] packed, int vertexCount, int drawMode) {
        return new ModelGeometryImpl(this, copySource(packed, vertexCount, drawMode));
    }

    @Override
    public void replace(ModelGeometry geometry, int[] packed, int vertexCount, int drawMode) {
        final ModelGeometryImpl handle = liveHandle(geometry);
        final TemplateBuffer replacement = copySource(packed, vertexCount, drawMode);
        submission.retire(handle.template);
        handle.template = replacement;
    }

    @Override
    public void invalidate(ModelGeometry geometry) {
        final ModelGeometryImpl handle = liveHandle(geometry);
        final TemplateBuffer current = handle.template;
        final TemplateBuffer replacement = new TemplateBuffer(current.data, current.vertexCount, current.drawMode);
        submission.retire(current);
        handle.template = replacement;
    }

    @Override
    public void release(ModelGeometry geometry) {
        final ModelGeometryImpl handle = liveHandle(geometry);
        submission.retire(handle.template);
        handle.template = null;
    }

    @Override
    public boolean trySubmit(ModelGeometry geometry, float[] matrix, int matrixOffset, int color, int light,
                             int overlay, long packedEntityInfo, @Nullable ResourceLocation texture, TesrMaterial material) {
        final TemplateBuffer template = liveHandle(geometry).template;
        Objects.requireNonNull(matrix, "matrix");
        Objects.requireNonNull(material, "material");
        Objects.checkFromIndexSize(matrixOffset, 16, matrix.length);
        return submission.submit(template, matrix, matrixOffset, light, color, overlay, packedEntityInfo, texture, material);
    }

    @Override
    public boolean submitBatch(ModelGeometry geometry, float[] matrices, int matrixOffset, int matrixStride,
                               int[] colors, int[] lights, int[] overlays, long[] packedEntityInfos,
                               int instanceOffset, int instanceCount, @Nullable ResourceLocation texture, TesrMaterial material) {
        final TemplateBuffer template = liveHandle(geometry).template;
        Objects.requireNonNull(matrices, "matrices");
        Objects.requireNonNull(colors, "colors");
        Objects.requireNonNull(lights, "lights");
        Objects.requireNonNull(overlays, "overlays");
        Objects.requireNonNull(packedEntityInfos, "packedEntityInfos");
        Objects.requireNonNull(material, "material");
        Objects.checkFromIndexSize(instanceOffset, instanceCount, colors.length);
        Objects.checkFromIndexSize(instanceOffset, instanceCount, lights.length);
        Objects.checkFromIndexSize(instanceOffset, instanceCount, overlays.length);
        Objects.checkFromIndexSize(instanceOffset, instanceCount, packedEntityInfos.length);
        if (matrixStride < 16) throw new IllegalArgumentException("matrixStride must be at least 16");
        final long matrixEnd = instanceCount == 0 ? matrixOffset
            : matrixOffset + (instanceCount - 1L) * matrixStride + 16;
        if (matrixOffset < 0 || matrixEnd > matrices.length) {
            throw new IndexOutOfBoundsException("Matrix range exceeds the supplied array");
        }
        if (instanceCount == 0) return true;
        return submission.submitBatch(template, matrices, matrixOffset, matrixStride, colors, lights, overlays,
            packedEntityInfos, instanceOffset, instanceCount, texture, material);
    }

    private ModelGeometryImpl liveHandle(ModelGeometry geometry) {
        Objects.requireNonNull(geometry, "geometry");
        if (!(geometry instanceof ModelGeometryImpl handle) || handle.owner != this) {
            throw new IllegalArgumentException("Geometry belongs to a different provider");
        }
        if (handle.template == null) throw new IllegalStateException("Geometry has been released");
        return handle;
    }

    private static TemplateBuffer copySource(int[] packed, int vertexCount, int drawMode) {
        Objects.requireNonNull(packed, "packed");
        final int primitiveSize = switch (drawMode) {
            case POINTS -> 1;
            case LINES -> 2;
            case TRIANGLES -> 3;
            case QUADS -> 4;
            default -> throw new IllegalArgumentException("Geometry requires an independent primitive list");
        };
        if (vertexCount <= 0 || vertexCount % primitiveSize != 0) {
            throw new IllegalArgumentException("vertexCount must contain complete, nonempty primitives");
        }
        if (vertexCount > packed.length / VERTEX_SIZE) {
            throw new IndexOutOfBoundsException("Packed source contains fewer vertices than requested");
        }
        return new TemplateBuffer(Arrays.copyOf(packed, vertexCount * VERTEX_SIZE), vertexCount, drawMode);
    }

    private static final class PoseStorage {
        private final ModelPoseBatch poses;
        private final Matrix4f scratch = new Matrix4f();

        private PoseStorage(ModelPoseBatch poses) {
            this.poses = Objects.requireNonNull(poses, "poses");
        }

        private void clear() {
            poses.clear();
        }
    }

    private static final class ModelPoseScopeImpl implements ModelPoseScope {
        private final ModelGeometryProviderImpl owner;
        private final ModelPoseScopeImpl parent;
        private PoseStorage storage;

        private ModelPoseScopeImpl(ModelGeometryProviderImpl owner, PoseStorage storage, ModelPoseScopeImpl parent) {
            this.owner = owner;
            this.storage = storage;
            this.parent = parent;
        }

        @Override
        public int root(float[] matrix, int matrixOffset) {
            final PoseStorage current = current();
            Objects.requireNonNull(matrix, "matrix");
            Objects.checkFromIndexSize(matrixOffset, 16, matrix.length);
            return current.poses.addRoot(current.scratch.set(matrix, matrixOffset));
        }

        @Override
        public int node(int parent, int root, float offsetX, float offsetY, float offsetZ,
                        float pivotX, float pivotY, float pivotZ, float radiansX, float radiansY, float radiansZ,
                        boolean single) {
            return current().poses.addNode(parent, root, offsetX, offsetY, offsetZ, pivotX, pivotY, pivotZ,
                radiansX, radiansY, radiansZ, single);
        }

        @Override
        public boolean trySubmit(ModelGeometry geometry, int node, int color, int light, int overlay,
                                 long packedEntityInfo, @Nullable ResourceLocation texture, TesrMaterial material) {
            final PoseStorage current = current();
            final TemplateBuffer template = owner.liveHandle(geometry).template;
            Objects.requireNonNull(material, "material");
            if (node < 0 || node >= current.poses.nodeCount()) throw new IndexOutOfBoundsException("Unknown model node " + node);
            return owner.submission.submitLocal(template, current.poses, node, light, color, overlay,
                packedEntityInfo, texture, material);
        }

        @Override
        public void close() {
            final PoseStorage current = current();
            current.clear();
            storage = null;
            owner.currentPoses = parent;
            owner.freePoses.push(current);
        }

        private PoseStorage current() {
            if (storage == null) throw new IllegalStateException("Model pose scope has been closed");
            if (owner.currentPoses != this) throw new IllegalStateException("Model pose scopes must be used and closed in nesting order");
            return storage;
        }
    }

    private static final class ModelGeometryImpl implements ModelGeometry {
        private final ModelGeometryProviderImpl owner;
        private TemplateBuffer template;

        private ModelGeometryImpl(ModelGeometryProviderImpl owner, TemplateBuffer template) {
            this.owner = owner;
            this.template = template;
        }
    }

    private static final class ModelGeometrySubmissionImpl implements ModelGeometrySubmission {
        @Override
        public boolean isAvailable() { return ModelPartBatcher.INSTANCE.acceptsGeometry(); }

        @Override
        public boolean submitLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color,
                                   int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            return ModelPartBatcher.INSTANCE.submitGeometryLocal(template, poses, node, light, color, overlay,
                info, texture, material);
        }

        @Override
        public boolean submit(TemplateBuffer template, float[] matrix, int offset, int light, int color, int overlay,
                              long info, @Nullable ResourceLocation texture, TesrMaterial material) {
            return ModelPartBatcher.INSTANCE.submitGeometry(template, matrix, offset, light, color, overlay,
                info, texture, material);
        }

        @Override
        public boolean submitBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                                   int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                                   int instanceCount, @Nullable ResourceLocation texture, TesrMaterial material) {
            return ModelPartBatcher.INSTANCE.submitGeometryBatch(template, matrices, matrixOffset, matrixStride,
                colors, lights, overlays, infos, instanceOffset, instanceCount, texture, material);
        }

        @Override
        public void retire(TemplateBuffer template) {
            ModelPartBatcher.INSTANCE.retireGeometry(template);
        }
    }
}
