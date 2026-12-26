package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShadowQuadMesh;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.OrphanInstanceUploadBufferImpl;
import net.coderbot.iris.pipeline.TesrInstancingPipeline;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;

/** Draws ordered receiver rectangles inside their owning entity RenderLayer. */
public final class EntityShadowInstancesRenderer {
    private static final int FLAGS = ShadowQuadMesh.VERTEX_FLAGS | VertexFlags.COLOR_BIT | VertexFlags.BRIGHTNESS_BIT;

    private final InstanceRing ring;
    private final ShadowQuadMesh mesh = new ShadowQuadMesh();
    private final ShadowQuadMesh projectedMesh = new ShadowQuadMesh(true);
    private final Matrix4f savedModelView = new Matrix4f();
    private long uploadOffset;
    private int uploadBuffer;
    private long projectedOffset;
    private int projectedBuffer;
    private InstanceUploadBuffer entityStorage;
    private int entityStorageCapacity;
    private boolean projectionPending;
    private boolean fallbackStorage;
    private int entityBase;
    private Instancing boundVariant;
    private int quadEpoch;
    private int projectedEpoch;
    private boolean quadsReady;
    private boolean projectedReady;

    /** Uses the entity batch's existing ring and frame fences. */
    public EntityShadowInstancesRenderer(InstanceRing ring) {
        this(ring, null, 0);
    }

    /** Takes ownership of the supplied projection storage, if already allocated. */
    EntityShadowInstancesRenderer(InstanceRing ring, InstanceUploadBuffer storage, int capacity) {
        this.ring = ring;
        entityStorage = storage;
        entityStorageCapacity = capacity;
    }

    /** Requires instanced drawing and GLSM's programmable fixed-function implementation. */
    public static boolean available() {
        return ShaderManager.isEnabled() && BackendManager.RENDER_BACKEND.supportsInstancedDrawing();
    }

    /** Requires vertex-stage storage for the optional projection inputs. */
    public static boolean projectionAvailable() {
        return available() && GpuModelDrawState.supportsProjectedShadows();
    }

    /** Uploads the complete layer segment once; subsequent draws select contiguous matrix runs. */
    public void upload(ByteBuffer data, int count) {
        final int oldPosition = data.position();
        final int oldLimit = data.limit();
        final int oldVbo = GLStateManager.getBoundVBO();
        try {
            data.position(0).limit(count * ShadowInstancedAttribs.STRIDE);
            uploadOffset = ring.upload(data, ShadowInstancedAttribs.STRIDE);
            uploadBuffer = ring.bufferId();
            quadEpoch = ring.keptUploadsEpoch();
            quadsReady = true;
            projectedReady &= projectedEpoch >= 0 && projectedEpoch == quadEpoch
                && projectedBuffer == uploadBuffer;
            boundVariant = null;
        } finally {
            data.limit(oldLimit).position(oldPosition);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, oldVbo);
        }
    }

    /** Uploads sampled receiver records and their shared entity parameters once per layer segment. */
    public void uploadProjected(ByteBuffer receivers, int count, ByteBuffer entities, int entityCount) {
        final int oldPosition = receivers.position();
        final int oldLimit = receivers.limit();
        final int oldVbo = GLStateManager.getBoundVBO();
        final int entityBytes = Math.multiplyExact(entityCount, ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
        try {
            if (entityStorage == null || entityBytes > entityStorageCapacity) {
                replaceEntityStorage(Math.max(InstanceUploadBuffer.DEFAULT_CAPACITY, entityBytes), fallbackStorage);
            }
            long offset = entityStorage.reserve(entityBytes, ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
            if (offset < 0 && !fallbackStorage) {
                final RenderBackend backend = BackendManager.RENDER_BACKEND;
                GLStateManager.LOGGER.warn("Could not reserve {} of {} bytes for projected shadows on {}, switching to {}",
                    entityBytes, entityStorageCapacity, backend.getName(),
                    backend.isSDLGPU() ? "a new SDL graphics storage buffer" : "orphan uploads");
                replaceEntityStorage(entityStorageCapacity, true);
                offset = entityStorage.reserve(entityBytes, ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
            }
            if (offset < 0) throw new IllegalStateException("Projected shadow fallback storage rejected " + entityBytes + " bytes");
            projectionPending = true;
            try {
                memCopy(memAddress0(entities), entityStorage.address(offset), entityBytes);
                entityStorage.commit(offset, entityBytes);
            } catch (RuntimeException | Error failure) {
                endFrame();
                throw failure;
            }
            entityBase = (int) (offset / ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
            receivers.position(0).limit(count * ProjectedShadowInstancedAttribs.STRIDE);
            projectedOffset = ring.upload(receivers, ProjectedShadowInstancedAttribs.STRIDE);
            projectedBuffer = ring.bufferId();
            projectedEpoch = ring.keptUploadsEpoch();
            projectedReady = true;
            quadsReady &= quadEpoch >= 0 && quadEpoch == projectedEpoch && uploadBuffer == projectedBuffer;
            boundVariant = null;
        } finally {
            receivers.limit(oldLimit).position(oldPosition);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, oldVbo);
        }
    }

    private void replaceEntityStorage(int capacity, boolean fallback) {
        final RenderBackend backend = BackendManager.RENDER_BACKEND;
        // A failed wait leaves earlier draws using the old range. Allocate independent storage before retiring it.
        final InstanceUploadBuffer next = fallback && !backend.isSDLGPU()
            ? new OrphanInstanceUploadBufferImpl(capacity) : backend.createStorageUploadBuffer(capacity);
        final InstanceUploadBuffer previous = entityStorage;
        entityStorage = next;
        entityStorageCapacity = capacity;
        fallbackStorage = fallback;
        projectionPending = false;
        projectedReady = false;
        if (previous != null) previous.destroy();
    }

    /** Starts a new logical segment whose CPU input ranges have not been uploaded yet. */
    public void beginSegment() {
        quadsReady = false;
        projectedReady = false;
    }

    /** Reports whether the legacy receiver range survived subsequent ring uploads. */
    public boolean quadsReady() { return quadsReady; }

    /** Reports whether the projection receiver range survived subsequent ring uploads. */
    public boolean projectedReady() { return projectedReady; }

    /** Draws one ordered run; framebuffer and raster state belong to the layer. */
    public void draw(int first, int count, Matrix4fc modelView) {
        draw(first, count, modelView, null);
    }

    /** Updates the shader pack after installing the run's model-view matrix. */
    public void draw(int first, int count, Matrix4fc modelView, TesrInstancingPipeline pipeline) {
        draw(first, count, modelView, pipeline, false);
    }

    /** Draws sampled receivers while the vertex shader computes projection attributes. */
    public void drawProjected(int first, int count, Matrix4fc modelView, TesrInstancingPipeline pipeline) {
        draw(first, count, modelView, pipeline, true);
    }

    private void draw(int first, int count, Matrix4fc modelView, TesrInstancingPipeline pipeline,
                      boolean projected) {
        final int oldVao = GLStateManager.getBoundVAO();
        final int oldVbo = GLStateManager.getBoundVBO();
        final Instancing oldInstancing = GLStateManager.ctx().ffpInstancing;
        final Instancing kind = projected ? Instancing.PROJECTED_SHADOW : Instancing.SHADOW;
        final GLContextState state = GLStateManager.ctx();
        final int slot = ProjectedShadowInstancedAttribs.STORAGE_BINDING;
        final RenderBackend backend = BackendManager.RENDER_BACKEND;
        final boolean queryStorage = projected && GLStateManager.shouldBypassCache();
        final int oldStorage = projected ? (queryStorage
            ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : state.boundStorageBuffer) : 0;
        final int oldIndexed = projected ? (queryStorage
            ? backend.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot) : state.storageBufferBindings[slot]) : 0;
        final long oldOffset = projected ? (queryStorage && oldIndexed != 0
            ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, slot) : state.storageBufferOffsets[slot]) : 0;
        final long oldSize = projected ? (queryStorage && oldIndexed != 0
            ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot) : state.storageBufferSizes[slot]) : 0;
        final int oldBase = projected ? GpuModelDrawState.partBase() : 0;
        savedModelView.set(GLSMMatrices.getModelViewMatrix());
        final boolean changedModelView = !savedModelView.equals(modelView);
        try {
            if (changedModelView) GLSMMatrices.setModelViewMatrix(modelView);
            if (pipeline != null && boundVariant != kind) {
                pipeline.bindInstancedVariant(kind);
                boundVariant = kind;
            }
            final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
            if (handler != null && handler.wantsExtended()) FfpExtendedAttribs.setNeutralCurrentValues();
            GLSMVertexInput.glBindVertexArray(projected ? projectedMesh.vao() : mesh.vao());
            GLStateManager.ctx().vaos.setVertexFlags(FLAGS);
            if (projected) {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, entityStorage.getBufferId());
                GpuModelDrawState.setPartBase(entityBase);
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, projectedBuffer);
                ProjectedShadowInstancedAttribs.pointInstanceAttribs(
                    projectedOffset + (long) first * ProjectedShadowInstancedAttribs.STRIDE);
            } else {
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, uploadBuffer);
                ShadowInstancedAttribs.pointInstanceAttribs(uploadOffset + (long) first * ShadowInstancedAttribs.STRIDE);
            }
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMPrograms.setFfpInstancing(kind);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, ShadowQuadMesh.VERTEX_COUNT, count);
        } finally {
            GLSMPrograms.setFfpInstancing(oldInstancing);
            if (projected) {
                GpuModelDrawState.setPartBase(oldBase);
                if (oldSize != 0) GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, oldIndexed, oldOffset, oldSize);
                else GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, oldIndexed);
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, oldStorage);
            }
            if (changedModelView) GLSMMatrices.setModelViewMatrix(savedModelView);
            GLSMVertexInput.glBindVertexArray(oldVao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, oldVbo);
        }
    }

    /** Retires this frame's projection inputs after the last layer and replay. */
    public void endFrame() {
        if (!projectionPending) return;
        entityStorage.endFrame();
        projectionPending = false;
        projectedReady = false;
    }

    /** Reports storage allocated only when receiver projection is used. */
    public long allocatedBytes() {
        return entityStorageCapacity;
    }

    /** Releases static corners and optional entity storage. */
    public void delete() {
        mesh.delete();
        projectedMesh.delete();
        if (entityStorage != null) entityStorage.destroy();
        entityStorage = null;
        entityStorageCapacity = 0;
        fallbackStorage = false;
        projectionPending = false;
        projectedReady = false;
        uploadBuffer = 0;
        uploadOffset = 0;
        projectedBuffer = 0;
        projectedOffset = 0;
    }
}
