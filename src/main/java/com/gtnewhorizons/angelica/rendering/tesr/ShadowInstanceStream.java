package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShadowInstancedAttribs;
import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.pipeline.TesrInstancingPipeline;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;

/** Holds ordered shadow inputs until their existing layer is drawn. */
final class ShadowInstanceStream implements ProjectedShadowWriter {
    private final AngelicaBufferSource source;
    private final RenderLayer layer;
    private final ObjectArrayList<Matrix4f> matrices = new ObjectArrayList<>();
    private final IntArrayList runStarts = new IntArrayList();
    private final IntArrayList runOffsets = new IntArrayList();
    private final BooleanArrayList runProjection = new BooleanArrayList();
    private ByteBuffer data;
    private ByteBuffer receiverData;
    private ByteBuffer entityData;
    private int quadCapacity, receiverCapacity, entityCapacity;
    private int size;
    private int quadCount;
    private int receiverCount;
    private int entityCount;
    private int projectedEntity = -1;
    private Matrix4fc modelView;
    private boolean firstReceiver;
    private boolean projectionEnabled;
    private int light;
    private long entityInfo;
    private int overlay;
    private float projectionX, projectionY, projectionZ;
    private float fractionX, fractionY, fractionZ;
    private float shadowSize, shadowAlpha;

    ShadowInstanceStream(AngelicaBufferSource source, RenderLayer layer) {
        this.source = source;
        this.layer = layer;
    }

    void begin(Matrix4fc modelView, int light, long entityInfo, int overlay) {
        begin(modelView, light, entityInfo, overlay, false);
    }

    void begin(Matrix4fc modelView, int light, long entityInfo, int overlay, boolean projectionEnabled) {
        this.modelView = modelView;
        this.light = light;
        this.entityInfo = entityInfo;
        this.overlay = overlay;
        this.projectionEnabled = projectionEnabled;
        firstReceiver = true;
        projectedEntity = -1;
    }

    @Override
    public int size() { return size; }

    @Override
    public boolean projectsReceivers() { return projectionEnabled; }

    @Override
    public void projection(float x, float y, float z, float fractionX, float fractionY, float fractionZ,
                           float size, float alpha) {
        projectionX = x;
        projectionY = y;
        projectionZ = z;
        this.fractionX = fractionX;
        this.fractionY = fractionY;
        this.fractionZ = fractionZ;
        shadowSize = size;
        shadowAlpha = alpha;
        projectedEntity = -1;
    }

    @Override
    public void quad(float minX, float y, float minZ, float maxX, float maxZ,
                     float u0, float v0, float u1, float v1, int colorABGR) {
        openRun(false, quadCount);
        if (quadCount == quadCapacity) {
            if (data != null) data.position(quadCount * ShadowInstancedAttribs.STRIDE);
            data = MeshBuffer.ensureCapacity(data, ShadowInstancedAttribs.STRIDE, true);
            quadCapacity = data.capacity() / ShadowInstancedAttribs.STRIDE;
        }
        ShadowInstancedAttribs.put(data, quadCount, minX, y, minZ, maxX, maxZ, u0, v0, u1, v1,
            colorABGR, light, entityInfo, overlay);
        quadCount++;
        size++;
    }

    @Override
    public void receiver(float minX, float minY, float minZ, float maxX, float maxZ,
                         float blockY, float brightness) {
        openRun(true, receiverCount);
        if (projectedEntity < 0) {
            if (entityCount == entityCapacity) {
                if (entityData != null)
                    entityData.position(entityCount * ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
                entityData = MeshBuffer.ensureCapacity(entityData, ProjectedShadowInstancedAttribs.ENTITY_STRIDE, true);
                entityCapacity = entityData.capacity() / ProjectedShadowInstancedAttribs.ENTITY_STRIDE;
            }
            projectedEntity = entityCount++;
            ProjectedShadowInstancedAttribs.putEntity(entityData, projectedEntity,
                projectionX, projectionY, projectionZ, shadowSize, fractionX, fractionY, fractionZ,
                shadowAlpha, light, entityInfo, overlay);
        }
        if (receiverCount == receiverCapacity) {
            if (receiverData != null) receiverData.position(receiverCount * ProjectedShadowInstancedAttribs.STRIDE);
            receiverData = MeshBuffer.ensureCapacity(receiverData, ProjectedShadowInstancedAttribs.STRIDE, true);
            receiverCapacity = receiverData.capacity() / ProjectedShadowInstancedAttribs.STRIDE;
        }
        ProjectedShadowInstancedAttribs.putReceiver(receiverData, receiverCount, minX, minY, minZ,
            maxX, maxZ, blockY, brightness, projectedEntity);
        receiverCount++;
        size++;
    }

    private void openRun(boolean projected, int offset) {
        final int runs = runStarts.size();
        if (firstReceiver || runs == 0 || runProjection.getBoolean(runs - 1) != projected) {
            firstReceiver = false;
            if (runs == 0 || runProjection.getBoolean(runs - 1) != projected
                || !matrices.get(runs - 1).equals(modelView)) {
                if (runs == matrices.size()) matrices.add(new Matrix4f());
                matrices.get(runs).set(modelView);
                runStarts.add(size);
                runOffsets.add(offset);
                runProjection.add(projected);
            }
        }
        if (size == 0) {
            source.declareUse(layer);
            TranslucentPeel.queuedUnordered(layer);
        }
    }

    int draw(EntityShadowInstancesRenderer renderer, TesrInstancingPipeline pipeline) {
        renderer.beginSegment();
        final int count = runStarts.size();
        try {
            for (int i = 0; i < count; i++) {
                final int first = runStarts.getInt(i);
                final int end = i + 1 < count ? runStarts.getInt(i + 1) : size;
                if (runProjection.getBoolean(i)) {
                    if (!renderer.projectedReady()) {
                        renderer.uploadProjected(receiverData, receiverCount, entityData, entityCount);
                    }
                    renderer.drawProjected(runOffsets.getInt(i), end - first, matrices.get(i), pipeline);
                } else {
                    if (!renderer.quadsReady()) renderer.upload(data, quadCount);
                    renderer.draw(runOffsets.getInt(i), end - first, matrices.get(i), pipeline);
                }
            }
        } finally {
            if (receiverCount > 0) renderer.endProjectedSegment();
        }
        return count;
    }

    void clear() {
        size = 0;
        quadCount = 0;
        receiverCount = 0;
        entityCount = 0;
        projectedEntity = -1;
        runStarts.clear();
        runOffsets.clear();
        runProjection.clear();
        modelView = null;
        if (data != null) data.clear();
        if (receiverData != null) receiverData.clear();
        if (entityData != null) entityData.clear();
    }
}
