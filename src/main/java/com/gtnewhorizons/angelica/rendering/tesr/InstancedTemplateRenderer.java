package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.TemplateAtlasInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCalloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class InstancedTemplateRenderer {

    static final long TEMPLATE_TTL_MS = AngelicaTesrMeshCache.LRU_TIMEOUT_MS;

    private static final int TEMPLATE_STRIDE = VERTEX_SIZE * 4;
    private static final int TEMPLATE_FLAGS = VertexFlags.COLOR_BIT | VertexFlags.TEXTURE_BIT | VertexFlags.NORMAL_BIT;

    private static long bucketEpochSource;

    private static final int[] NO_EXTENDED_DATA = new int[0];

    private static final class TemplateMesh implements TemplateMeshRegistry.Resource {
        int vao;
        int vbo;
        int extVbo;
        int vertexCount;
        int drawMode;
        long byteCount;

        @Override
        public long allocatedBytes() {
            return byteCount;
        }

        @Override
        public void delete() {
            GLSMBuffers.glDeleteBuffers(vbo);
            if (extVbo != 0) GLSMBuffers.glDeleteBuffers(extVbo);
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    private static final class Bucket {
        TemplateMesh mesh;
        final IntArrayList indices = new IntArrayList();
    }

    private final TemplateMeshRegistry<TemplateMesh> meshes = new TemplateMeshRegistry<>(InstancedTemplateRenderer::build);
    private final ObjectArrayList<Bucket> bucketPool = new ObjectArrayList<>();
    private final ObjectArrayList<Bucket> liveBuckets = new ObjectArrayList<>();
    private final ObjectArrayList<TemplateBuffer> retired = new ObjectArrayList<>();

    private final InstanceRing ring;
    private ByteBuffer staging;
    private GpuCubeInstances gpuCubes;
    private GpuCubePreparation gpuPreparation;
    private boolean gpuInitialized;
    private boolean useGpuCubes;
    private boolean gpuDescriptorsInvalid;

    InstancedTemplateRenderer(InstanceRing ring) {
        this.ring = ring;
    }

    boolean gpuCubeDataEnabled() {
        if (!AngelicaConfig.gpuCubeDataEnabled()) return false;
        if (!gpuInitialized) {
            gpuInitialized = true;
            gpuCubes = RENDER_BACKEND.createGpuCubeInstances();
            if (gpuCubes != null) {
                gpuPreparation = new GpuCubePreparation();
                GLStateManager.LOGGER.info("GPU model data active: backend={} cube={} localPoses={} inputCapacity={}",
                    RENDER_BACKEND.getName(), gpuCubes.instancing(), gpuCubes.supportsLocalPoses(), gpuCubes.inputCapacityBytes());
            }
        }
        return gpuCubes != null;
    }

    Instancing gpuCubeInstancing() {
        return gpuCubes != null ? gpuCubes.instancing() : Instancing.CUBE;
    }

    void selectGpuCubePath(boolean available) {
        useGpuCubes = available && gpuCubes != null && AngelicaConfig.gpuCubeDataEnabled();
    }

    Instancing cubeInstancing() {
        return useGpuCubes ? gpuCubes.instancing() : Instancing.CUBE;
    }

    boolean usesGpuCubes() {
        return useGpuCubes;
    }

    GpuCubeInstances gpuCubeProvider() {
        return gpuCubes;
    }

    void endFrame() {
        if (gpuCubes == null) return;
        if (AngelicaConfig.gpuCubeDataEnabled()) {
            if (gpuDescriptorsInvalid) {
                gpuCubes.invalidateDescriptors();
                ModelPartBatcher.INSTANCE.forgetGpuGeometries();
                gpuDescriptorsInvalid = false;
            }
            gpuCubes.endFrame();
        } else {
            releaseGpuCubes();
        }
    }

    void invalidateGpuCubeDescriptors() {
        if (gpuCubes != null) gpuDescriptorsInvalid = true;
    }

    private void releaseGpuCubes() {
        if (gpuCubes != null) gpuCubes.destroy();
        if (gpuPreparation != null) gpuPreparation.destroy();
        gpuCubes = null;
        gpuPreparation = null;
        gpuInitialized = false;
        useGpuCubes = false;
        gpuDescriptorsInvalid = false;
    }

    int drawTemplates(InstanceColumns cols, TexRun run, long nowMs) {
        return drawTemplates(cols, run, nowMs, false);
    }

    int drawTemplates(InstanceColumns cols, TexRun run, long nowMs, boolean recordUpload) {
        final Instancing kind = cols.anyAtlasSlot && run.source == null ? Instancing.TEMPLATE_ATLAS : Instancing.TEMPLATE;
        final int stride = kind == Instancing.TEMPLATE_ATLAS ? TemplateAtlasInstancedAttribs.STRIDE : InstancedAttribs.STRIDE;
        final InstanceColumns data = run.source != null ? run.source : cols;
        if (run.ordered) collectOrderedTemplates(data, run, nowMs);
        else collectTemplateBuckets(data, run, nowMs);

        final long mapped = ring.reserve(run.parts * stride, stride);
        final long base = mapped != 0 ? mapped : stagingAddress(run.parts * stride);
        long ptr = base;
        for (int b = 0, n = liveBuckets.size(); b < n; b++) {
            final IntArrayList indices = liveBuckets.get(b).indices;
            for (int j = 0, m = indices.size(); j < m; j++) {
                final int i = indices.getInt(j);
                if (kind == Instancing.TEMPLATE_ATLAS) data.writeTemplateAtlas(ptr, i, false, run.color);
                else data.writeTemplate(ptr, i, run.source != null, run.color);
                ptr += stride;
            }
        }
        final long ringBase = mapped != 0 ? ring.commit() : uploadStaging(base, ptr, stride);
        if (recordUpload) {
            run.uploadOffset = ringBase;
            run.uploadKind = kind;
            run.uploadMeshes.clear();
            run.uploadCounts.clear();
        }

        int draws = 0;
        long recordOffset = ringBase;
        neutralizeExtendedAttribs();
        GLSMPrograms.setFfpInstancing(kind);
        for (int b = 0, n = liveBuckets.size(); b < n;) {
            final Bucket bucket = liveBuckets.get(b);
            final TemplateMesh mesh = bucket.mesh;
            int next = b + 1;
            int instances = bucket.indices.size();
            while (next < n && liveBuckets.get(next).mesh == mesh) {
                instances += liveBuckets.get(next++).indices.size();
            }
            if (recordUpload) {
                run.uploadMeshes.add(mesh);
                run.uploadCounts.add(instances);
            }
            bindRingTo(mesh.vao, TEMPLATE_FLAGS);
            pointTemplate(recordOffset, stride, kind == Instancing.TEMPLATE_ATLAS);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMDraws.glDrawArraysInstanced(mesh.drawMode, 0, mesh.vertexCount, instances);
            draws++;
            recordOffset += (long) instances * stride;
            while (b < next) {
                final Bucket consumed = liveBuckets.get(b++);
                consumed.indices.clear();
                consumed.mesh = null;
                bucketPool.add(consumed);
            }
        }
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        GLSMVertexInput.glBindVertexArray(0);
        liveBuckets.clear();
        return draws;
    }

    private void collectTemplateBuckets(InstanceColumns data, TexRun run, long nowMs) {
        final long epoch = ++bucketEpochSource;
        for (TexRun seg = run; seg != null; seg = seg.next) {
            for (int i = seg.start, end = seg.end; i < end; i++) {
                final TemplateBuffer template = data.templates.get(i);
                final Bucket bucket;
                if (template.bucketEpoch == epoch) {
                    bucket = liveBuckets.get(template.bucketIndex);
                } else {
                    bucket = bucketPool.isEmpty() ? new Bucket() : bucketPool.pop();
                    bucket.mesh = meshFor(template, nowMs);
                    template.bucketEpoch = epoch;
                    template.bucketIndex = liveBuckets.size();
                    liveBuckets.add(bucket);
                }
                bucket.indices.add(i);
            }
        }
    }

    private void collectOrderedTemplates(InstanceColumns data, TexRun run, long nowMs) {
        Bucket last = null;
        for (TexRun segment = run; segment != null; segment = segment.next) {
            for (int part = segment.start; part < segment.end; part++) {
                final TemplateMesh mesh = meshFor(data.templates.get(part), nowMs);
                if (last == null || last.mesh != mesh) {
                    last = bucketPool.isEmpty() ? new Bucket() : bucketPool.pop();
                    last.mesh = mesh;
                    liveBuckets.add(last);
                }
                last.indices.add(part);
            }
        }
    }

    /** Reuses a base run's uploaded geometry with a replacement instance color. */
    int redrawTemplates(TexRun base, int colorABGR) {
        return redrawTemplates(base, true, colorABGR);
    }

    int replayTemplates(TexRun run) {
        return redrawTemplates(run, false, 0);
    }

    private int redrawTemplates(TexRun base, boolean constantColor, int colorABGR) {
        long recordOffset = base.uploadOffset;
        final int stride = base.uploadKind == Instancing.TEMPLATE_ATLAS ? TemplateAtlasInstancedAttribs.STRIDE : InstancedAttribs.STRIDE;
        final Instancing kind = constantColor ? Instancing.TEMPLATE : base.uploadKind;
        neutralizeExtendedAttribs();
        GLSMPrograms.setFfpInstancing(kind);
        for (int b = 0, n = base.uploadMeshes.size(); b < n; b++) {
            final TemplateMesh mesh = (TemplateMesh) base.uploadMeshes.get(b);
            final int count = base.uploadCounts.getInt(b);
            bindRingTo(mesh.vao, TEMPLATE_FLAGS);
            pointTemplate(recordOffset, stride, kind == Instancing.TEMPLATE_ATLAS);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            if (constantColor) setConstantColor(colorABGR);
            GLSMDraws.glDrawArraysInstanced(mesh.drawMode, 0, mesh.vertexCount, count);
            if (constantColor) GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_COLOR);
            recordOffset += (long) count * stride;
        }
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        GLSMVertexInput.glBindVertexArray(0);
        return base.uploadMeshes.size();
    }

    private static void pointTemplate(long offset, int stride, boolean atlas) {
        if (atlas) {
            TemplateAtlasInstancedAttribs.pointInstanceAttribs(offset);
            GLSMVertexInput.glEnableVertexAttribArray(TemplateAtlasInstancedAttribs.LOC_RECT);
            GLSMVertexInput.glVertexAttribDivisor(TemplateAtlasInstancedAttribs.LOC_RECT, 1);
        } else {
            GLSMVertexInput.glDisableVertexAttribArray(TemplateAtlasInstancedAttribs.LOC_RECT);
            InstancedAttribs.pointTemplate(offset, stride);
        }
    }

    private static void setConstantColor(int colorABGR) {
        GLSMVertexInput.glDisableVertexAttribArray(InstancedAttribs.LOC_COLOR);
        GLSMCurrentAttribs.glVertexAttrib4f(InstancedAttribs.LOC_COLOR, (colorABGR & 0xFF) / 255.0f, (colorABGR >>> 8 & 0xFF) / 255.0f, (colorABGR >>> 16 & 0xFF) / 255.0f, (colorABGR >>> 24) / 255.0f);
    }

    /** Returns the ring offset of the uploaded instances, for {@link #redrawCubes}. */
    long drawCubes(InstanceColumns cols, TexRun run) {
        final InstanceColumns data = run.source != null ? run.source : cols;
        final long mapped = ring.reserve(run.instances * CubeInstancedAttribs.STRIDE, CubeInstancedAttribs.STRIDE);
        final long base = mapped != 0 ? mapped : stagingAddress(run.instances * CubeInstancedAttribs.STRIDE);
        long ptr = base;
        for (TexRun seg = run; seg != null; seg = seg.next) {
            ptr = data.writeCubeRange(ptr, seg.start, seg.end, run.source != null, run.color);
        }
        final long ringBase = mapped != 0 ? ring.commit() : uploadStaging(base, ptr, CubeInstancedAttribs.STRIDE);

        neutralizeExtendedAttribs();
        bindRingTo(UnitCubeMesh.vao(), UnitCubeMesh.VERTEX_FLAGS);
        CubeInstancedAttribs.pointInstanceAttribs(ringBase);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMPrograms.setFfpInstancing(Instancing.CUBE);
        GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, run.instances);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        GLSMVertexInput.glBindVertexArray(0);
        return ringBase;
    }

    void beginCubePreparation(InstanceColumns columns, int firstRun, int endRun, long pass, boolean replay) {
        gpuPreparation.begin(columns, firstRun, endRun, pass, replay);
    }

    boolean prepareCubeBatch() { return gpuPreparation.prepare(gpuCubes); }

    int preparedCubeDraws() { return gpuPreparation.size(); }

    GpuCubeSlices.Slice preparedCubeDraw(int index) { return gpuPreparation.get(index); }

    void drawPreparedCubes(GpuCubeSlices.Slice slice) {
        drawGpuCubes(slice.token, slice.cubes);
        gpuPreparation.draws++;
        if (slice.replayed) gpuPreparation.replayedDraws++;
    }

    void finishCubeBatch() { gpuPreparation.finish(gpuCubes); }

    long gpuCubePrepares() { return gpuPreparation == null ? 0 : gpuPreparation.prepares; }
    long gpuCubePreparedBytes() { return gpuPreparation == null ? 0 : gpuPreparation.preparedBytes; }
    long gpuCubeDraws() { return gpuPreparation == null ? 0 : gpuPreparation.draws; }
    long gpuCubeCopiedBytes() { return gpuCubes == null ? 0 : gpuCubes.copiedBytes(); }

    private void drawGpuCubes(long token, int instances) {
        neutralizeExtendedAttribs();
        GLSMVertexInput.glBindVertexArray(UnitCubeMesh.vao());
        GLStateManager.ctx().vaos.setVertexFlags(UnitCubeMesh.VERTEX_FLAGS);
        gpuCubes.bind(token);
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMPrograms.setFfpInstancing(gpuCubes.instancing());
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, instances);
        } finally {
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
            gpuCubes.unbind();
            GLSMVertexInput.glBindVertexArray(0);
        }
    }

    boolean canRedraw(int ringEpoch, int buffer) {
        return ringEpoch >= 0 && ringEpoch == ring.keptUploadsEpoch() && buffer == ring.bufferId();
    }

    boolean canRedraw(boolean gpu, int epoch, int buffer) {
        return gpu ? useGpuCubes && epoch == gpuCubes.epoch() && buffer == gpuCubes.bufferId()
            : canRedraw(epoch, buffer);
    }

    int ringEpoch() {
        return ring.keptUploadsEpoch();
    }

    int ringBuffer() {
        return ring.bufferId();
    }

    int cubeEpoch() {
        return useGpuCubes ? gpuCubes.epoch() : ringEpoch();
    }

    int cubeBuffer() {
        return useGpuCubes ? gpuCubes.bufferId() : ringBuffer();
    }

    void redrawCubes(long offset, int instances, int colorABGR) {
        redrawCubes(offset, instances, true, colorABGR);
    }

    void replayCubes(long offset, int instances) {
        redrawCubes(offset, instances, false, 0);
    }

    void replayCubes(long offset, int instances, boolean gpu) {
        if (gpu) drawGpuCubes(offset, instances);
        else replayCubes(offset, instances);
    }

    private void redrawCubes(long offset, int instances, boolean constantColor, int colorABGR) {
        neutralizeExtendedAttribs();
        bindRingTo(UnitCubeMesh.vao(), UnitCubeMesh.VERTEX_FLAGS);
        CubeInstancedAttribs.pointInstanceAttribs(offset);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        if (constantColor) setConstantColor(colorABGR);
        GLSMPrograms.setFfpInstancing(Instancing.CUBE);
        GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, instances);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        if (constantColor) GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_COLOR);
        GLSMVertexInput.glBindVertexArray(0);
    }

    private long stagingAddress(int bytes) {
        staging = MeshBuffer.ensureCapacity(staging, bytes, false);
        return memAddress0(staging);
    }

    private long uploadStaging(long base, long end, int stride) {
        staging.position(0);
        staging.limit((int) (end - base));
        final long ringBase = ring.upload(staging, stride);
        staging.clear();
        return ringBase;
    }

    private void bindRingTo(int vao, int vertexFlags) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLStateManager.ctx().vaos.setVertexFlags(vertexFlags);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring.bufferId());
    }

    private static void neutralizeExtendedAttribs() {
        final ImmediateExtendedAttribHandler extHandler = GLSMHooks.immediateExtendedHandler;
        if (extHandler != null && extHandler.wantsExtended()) {
            FfpExtendedAttribs.setNeutralCurrentValues();
        }
    }

    private TemplateMesh meshFor(TemplateBuffer template, long nowMs) {
        final TemplateMesh mesh = meshes.get(template, nowMs);
        return mesh != null ? mesh : meshes.acquire(template, buildExtended(template), nowMs);
    }

    private static TemplateMesh build(TemplateMeshRegistry.Geometry geometry) {
        final TemplateMesh mesh = new TemplateMesh();
        mesh.vertexCount = geometry.vertexCount;
        mesh.drawMode = geometry.drawMode;
        mesh.byteCount = ((long) geometry.data.length + geometry.extended.length) * Integer.BYTES;
        mesh.vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(mesh.vao);
        mesh.vbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, mesh.vbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, geometry.data, GL15.GL_STATIC_DRAW);

        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, TEMPLATE_STRIDE, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(1);
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, TEMPLATE_STRIDE, COLOR_INDEX * 4L);
        GLSMVertexInput.glEnableVertexAttribArray(2);
        GLSMVertexInput.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, TEMPLATE_STRIDE, TEX_X_INDEX * 4L);
        GLSMVertexInput.glEnableVertexAttribArray(4);
        GLSMVertexInput.glVertexAttribPointer(4, 3, GL11.GL_BYTE, true, TEMPLATE_STRIDE, NORMAL_INDEX * 4L);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

        if (geometry.extended.length > 0) {
            mesh.extVbo = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, mesh.extVbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, geometry.extended, GL15.GL_STATIC_DRAW);
            ImmediateExtendedAttribHandler.setupExtAttribPointers(0L, ImmediateExtendedAttribHandler.EXT_STRIDE);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }

        InstancedAttribs.enableHeadArrays();
        GLStateManager.ctx().vaos.setVertexFlags(TEMPLATE_FLAGS);
        GLSMVertexInput.glBindVertexArray(0);
        return mesh;
    }

    private static int[] buildExtended(TemplateBuffer template) {
        final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
        if (handler == null || !handler.wantsExtendedCapture()) return NO_EXTENDED_DATA;
        final int extPrim = ImmediateExtendedAttribHandler.extPrimVerts(template.drawMode, template.vertexCount);
        if (extPrim == 0) return NO_EXTENDED_DATA;

        final int extStride = ImmediateExtendedAttribHandler.EXT_STRIDE;
        final ByteBuffer ext = memCalloc(template.vertexCount, extStride);
        try {
            handler.build(template.data, template.vertexCount, extPrim,
                ImmediateExtendedAttribHandler.RAW_NORMAL_INDEX, memAddress0(ext), extStride, true);
            final int[] data = new int[template.vertexCount * extStride / Integer.BYTES];
            ext.asIntBuffer().get(data);
            return data;
        } finally {
            memFree(ext);
        }
    }

    void retire(TemplateBuffer template) {
        retired.add(template);
    }

    void releaseRetired() {
        for (int i = 0, n = retired.size(); i < n; i++) {
            meshes.release(retired.get(i));
        }
        retired.clear();
    }

    void sweep(long now) {
        meshes.sweep(now, TEMPLATE_TTL_MS);
    }

    void clear() {
        meshes.clear();
        retired.clear();
        liveBuckets.clear();
        bucketPool.clear();
        releaseGpuCubes();
        staging = null;
        UnitCubeMesh.delete();
    }

    int meshCount() {
        return meshes.size();
    }

    long meshBytes() {
        long bytes = meshes.allocatedBytes();
        if (gpuCubes != null) bytes += gpuCubes.allocatedBytes();
        return bytes;
    }
}
