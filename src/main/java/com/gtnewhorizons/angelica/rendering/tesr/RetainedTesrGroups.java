package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Map;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.CombinedGlint;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.TemplateAtlasInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.pipeline.TesrInstancingPipeline;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.LongSupplier;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class RetainedTesrGroups implements AngelicaBufferSource.LayerDrawHook {

    static final int PROMOTE_AFTER_REBAKES = 3;
    static final long PROMOTE_WINDOW_MS = 500;
    static final int PROMOTE_MAX_TEMPLATES = 8;
    static final long STABILITY_PROBE_MS = 250;
    static final int DEMOTE_AFTER_STABLE_PROBES = 2;
    static final long IDLE_RESET_FRAMES = 100;
    static final long GROUP_TTL_MS = AngelicaTesrMeshCache.LRU_TIMEOUT_MS;
    static final int MERGE_SCAN = 4;

    private static final ProfilePoint Z_TESR_REBAKE = new ProfilePoint("tesrRebake");

    private final AngelicaBufferSource source;
    private final LongSupplier clock;
    private long nowMs;
    private final Matrix4f baseMV = new Matrix4f();
    private final Matrix4f baseMVInv = new Matrix4f();
    private final Matrix4f scratchMat = new Matrix4f();
    private final Matrix4f replayModelView = new Matrix4f();
    private final Vector3f scratchVec = new Vector3f();
    private final Matrix4f drawMV = new Matrix4f();
    private final Matrix4f savedMV = new Matrix4f();
    private boolean mvSaved;
    private final Matrix4f savedTexMatrix = new Matrix4f();
    private boolean texApplied;
    private final float[] matScratch = new float[16];
    private final TemplateBuffer[] budgetSeen = new TemplateBuffer[PROMOTE_MAX_TEMPLATES];
    private double camX, camY, camZ;
    private long frameMark;
    // Counts render passes for promotion limits across segment flushes.
    private long passMark;
    private int segment;
    private boolean peelRecording;
    private boolean peelReplaying;
    private final ObjectArrayList<Group> deferredPromotions = new ObjectArrayList<>();
    private final ObjectArrayList<DepthEqualSet> deferredSwitches = new ObjectArrayList<>();
    GlintCapture glintCapture;

    long rebakes;
    long retainedDraws;
    long streamPromotions;
    long streamedInstances;
    long instancedDraws;
    long instancedInstances;
    long cubeInstances;
    long redrawnInstances;
    long texMatrixRuns;


    private InstancedTemplateRenderer instanced;
    private final Reference2ObjectOpenHashMap<RenderLayer, ShadowInstanceStream> shadowInstances = new Reference2ObjectOpenHashMap<>();
    private EntityShadowInstancesRenderer shadowRenderer;
    private boolean shadowInstancedActive;
    private boolean instancedActive;
    private boolean gpuCubeDataActive;
    private ModelPoseBatch localPoses;
    private TesrInstancingPipeline deferred;
    private final MeshBuffer fallbackMesh = new MeshBuffer();
    private ByteBuffer fallbackScratch;
    private final NumericBuffer fallbackView = NumericKernels.buffer();
    private final IntArrayList softwareSources = new IntArrayList();

    static final class TexRun {
        final Matrix4f matrix = new Matrix4f();
        boolean identity;
        int start, end;
        int parts, instances;
        TexRun next, last;
        TexRun reusedFrom;
        InstanceColumns source;
        int color;
        Matrix4fc matrixSource;
        boolean glintBase;
        boolean ordered;
        TexRun sourceRun;
        long uploadOffset;
        long uploadPass = -1;
        int uploadRingEpoch, uploadBuffer;
        boolean uploadGpu;
        Instancing uploadKind = Instancing.NONE;
        GpuCubeSlices gpuSlices;
        final ObjectArrayList<Object> uploadMeshes = new ObjectArrayList<>();
        final IntArrayList uploadCounts = new IntArrayList();
    }

    static final class InstanceRange {
        InstanceColumns columns;
        TexRun run;
        int start, end;
        boolean reuseUpload;

        void set(InstanceColumns columns, TexRun run, int start, int end) {
            this.columns = columns;
            this.run = run;
            this.start = start;
            this.end = end;
        }

        void reset() {
            columns = null;
            run = null;
            start = end = 0;
        }

        void clear() {
            reset();
            reuseUpload = false;
        }
    }

    private static int instanceCount(InstanceColumns src, int start, int end, boolean cubes) {
        if (!cubes) return end - start;
        int instances = 0;
        final Object[] srcCubesArray = src.cubes.elements();
        for (int i = start; i < end; i++) instances += ((CubeParams[]) srcCubesArray[i]).length;
        return instances;
    }

    static final class Snapshot {
        final ObjectArrayList<TemplateBuffer> templates = new ObjectArrayList<>();
        final IntArrayList lights = new IntArrayList();
        final IntArrayList colors = new IntArrayList();
        float[] matrices = new float[16];
        float[] texMatrices = new float[TesrAnchorMath.TEX_MATRIX_TERMS];
        int size;
        long hashSum;

        boolean matches(int i, TemplateBuffer template, float[] matrix, int offset, int light, int color, Matrix4f texMatrix) {
            return i < size && templates.get(i) == template && lights.getInt(i) == light && colors.getInt(i) == color
                && TesrAnchorMath.sameTransform(matrices, i * 16, matrix, offset)
                && TesrAnchorMath.sameTexMatrix(texMatrices, i * TesrAnchorMath.TEX_MATRIX_TERMS, texMatrix);
        }

        private void ensure(int instances) {
            if (instances * 16 <= matrices.length) return;
            matrices = Arrays.copyOf(matrices, Math.max(instances * 16, matrices.length << 1));
            texMatrices = Arrays.copyOf(texMatrices, matrices.length / 16 * TesrAnchorMath.TEX_MATRIX_TERMS);
        }

        boolean exchange(int i, TemplateBuffer template, float[] matrix, int light, int color, Matrix4f texMatrix) {
            final boolean same = matches(i, template, matrix, 0, light, color, texMatrix);
            ensure(i + 1);
            System.arraycopy(matrix, 0, matrices, i * 16, 16);
            if (i < templates.size()) {
                templates.set(i, template);
                lights.set(i, light);
                colors.set(i, color);
            } else {
                templates.add(template);
                lights.add(light);
                colors.add(color);
            }
            TesrAnchorMath.storeTexMatrix(texMatrices, i * TesrAnchorMath.TEX_MATRIX_TERMS, texMatrix);
            return same;
        }

        void reset() {
            templates.clear();
            lights.clear();
            colors.clear();
            size = 0;
        }

        boolean sameTemplates(InstanceColumns cols) {
            if (cols.size != size) return false;
            for (int i = 0; i < size; i++) {
                if (templates.get(i) != cols.templates.get(i)) return false;
            }
            return true;
        }

        void copyFrom(InstanceColumns cols, ObjectArrayList<Matrix4f> instTexMatrices, long hashSum) {
            final int n = cols.size;
            ensure(n);
            System.arraycopy(cols.matrices, 0, matrices, 0, n * 16);
            templates.clear();
            templates.addAll(cols.templates);
            lights.clear();
            lights.addElements(0, cols.lights.elements(), 0, n);
            colors.clear();
            colors.addElements(0, cols.colors.elements(), 0, n);
            for (int i = 0; i < n; i++) {
                TesrAnchorMath.storeTexMatrix(texMatrices, i * TesrAnchorMath.TEX_MATRIX_TERMS, instTexMatrices.get(i));
            }
            size = n;
            this.hashSum = hashSum;
        }
    }

    static final class Probe {
        final Snapshot snapshot = new Snapshot();
        boolean probing;
        int count;
        long hashSum;
        boolean ordered;
        int lastCount = -1;
        long lastHashSum;
        int stableProbes;
        long lastMs;

        void start(long nowMs) {
            probing = true;
            lastMs = nowMs;
            count = 0;
            hashSum = 0;
            ordered = true;
        }

        void record(TemplateBuffer template, float[] matrix, int light, int color, Matrix4f texMatrix, long hash) {
            ordered &= snapshot.exchange(count++, template, matrix, light, color, texMatrix);
            hashSum += hash;
        }

        boolean finish() {
            final boolean stable = count == lastCount && (ordered || hashSum == lastHashSum);
            lastCount = count;
            lastHashSum = hashSum;
            snapshot.size = count;
            stableProbes = stable ? stableProbes + 1 : 0;
            return stableProbes >= DEMOTE_AFTER_STABLE_PROBES;
        }

        void reset() {
            stableProbes = 0;
            lastCount = -1;
            snapshot.reset();
            probing = false;
        }
    }

    static final class Anchor {
        long x, y, z;

        void set(Anchor other) {
            x = other.x;
            y = other.y;
            z = other.z;
        }

        boolean sameAs(Anchor other) {
            return x == other.x && y == other.y && z == other.z;
        }

        boolean stale(double camX, double camY, double camZ) {
            return TesrAnchorMath.shouldReanchor(camX, camY, camZ, x, y, z);
        }

        void moveTo(double camX, double camY, double camZ) {
            x = TesrAnchorMath.anchorCoord(camX);
            y = TesrAnchorMath.anchorCoord(camY);
            z = TesrAnchorMath.anchorCoord(camZ);
        }
    }

    static final class DepthEqualSet {
        final ObjectArrayList<Group> members = new ObjectArrayList<>();
        int depthEqualMembers;
        int streamMembers;
        boolean instanced;
        long effectiveFrame = -1;
        long checkedFrame = -1;
        final Anchor anchor = new Anchor();
        long anchorFrame = -1;

        void add(Group group) {
            members.add(group);
            if (group.material.isDepthEqual()) depthEqualMembers++;
            if (group.stream) streamMembers++;
            group.depthEqualSet = this;
        }

        void remove(Group group) {
            members.remove(group);
            if (group.material.isDepthEqual()) depthEqualMembers--;
            if (group.stream) streamMembers--;
        }

        void clearPath() {
            instanced = false;
            effectiveFrame = -1;
        }
    }

    private static final class SegmentGroups {
        final ObjectArrayList<Group> groups = new ObjectArrayList<>();
        long frameMark = -1;
    }

    void replayInstances(InstanceColumns src, int start, int end, RenderLayer layer, TesrMaterial material, int id,
        Matrix4fc transform, Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot, InstanceRange replayed) {
        ModelDrawInputs.invalidateCurrent();
        if (replayed != null) replayed.reset();
        final boolean cubes = !src.cubes.isEmpty() && (atlasSlot == null || instancesAtlasCubes(material));
        final Group group = streamsInstanced(material) && (!cubes || material.shader() == null) ? groupFor(layer, material, id) : null;
        if (group != null) touch(group, layer);
        if (group != null && drawsInstanced(group) && (group.probe == null || !group.probe.probing)) {
            group.queuedThisFrame = true;
            final InstanceColumns dst = cubes ? group.cubeColumns : group.templateColumns;
            final TexRun run = group.openOrExtendRun(dst, texMatrix, false, keepsBaseUpload(replayed) && group.opaque);
            final int first = dst.size;
            dst.appendReplayRange(src, start, end, transform, atlasSlot, cubes);
            run.last.end = dst.size;
            run.parts += end - start;
            final int instances = instanceCount(src, start, end, cubes);
            run.instances += instances;
            if (cubes) recordColumnCubeInput(end - start, instances, group.gpuCubeData);
            else recordTemplateInput(end - start, atlasSlot != null);
            if (glintCapture != null) glintCapture.record(group, dst, run, first, dst.size, instances);
            if (replayed != null) replayed.set(dst, run, first, dst.size);
        } else {
            final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
            state.pushEntityState();
            try {
                final Object[] srcTemplatesArray = src.templates.elements();
                final Object[] srcCubesArray = src.cubes.elements();
                final float[] srcScalesArray = src.scales.elements();
                final int[] srcLightsArray = src.lights.elements();
                final int[] srcColorsArray = src.colors.elements();
                final int[] srcOverlaysArray = src.overlays.elements();
                final long[] srcInfosArray = src.infos.elements();
                for (int i = start; i < end; i++) {
                    transform.mul(src.pose(i, replayModelView), replayModelView);
                    storeReplay((TemplateBuffer) srcTemplatesArray[i], cubes ? (CubeParams[]) srcCubesArray[i] : null, cubes ? srcScalesArray[i] : 1,
                        layer, material, replayModelView, srcLightsArray[i], srcColorsArray[i], srcOverlaysArray[i],
                        srcInfosArray[i], id, texMatrix, atlasSlot, null);
                }
            } finally {
                state.popEntityState();
            }
        }
    }

    private final Reference2ObjectOpenHashMap<RenderLayer, Reference2ObjectOpenHashMap<TesrMaterial, Object2ObjectOpenHashMap<DrawStateKey, Group>>> groups = new Reference2ObjectOpenHashMap<>();
    private final Reference2ObjectOpenHashMap<RenderLayer, ObjectArrayList<Group>> byLayer = new Reference2ObjectOpenHashMap<>();
    private final Reference2ObjectOpenHashMap<RenderLayer, SegmentGroups> segmentGroups = new Reference2ObjectOpenHashMap<>();

    /** @return the groups queued for each layer in this pass, for the batch tests */
    Reference2ObjectOpenHashMap<RenderLayer, ObjectArrayList<Group>> groupsByLayer() {
        return byLayer;
    }

    private long openScope;
    private DepthEqualSet openDepthEqualSet;
    private final ObjectArrayList<Group> openWriters = new ObjectArrayList<>();
    private static final int RECENT_GROUPS = 4;
    private final Group[] recentGroups = new Group[RECENT_GROUPS];
    private int recentGroupNext;

    RetainedTesrGroups(AngelicaBufferSource source) {
        this(source, System::currentTimeMillis);
    }

    RetainedTesrGroups(AngelicaBufferSource source, LongSupplier clock) {
        this.source = source;
        this.clock = clock;
    }

    void beginPass(Matrix4f base, double camX, double camY, double camZ) {
        beginPass(base, camX, camY, camZ, null, null);
    }

    void beginPass(Matrix4f base, double camX, double camY, double camZ, InstancedTemplateRenderer instancedRenderer) {
        beginPass(base, camX, camY, camZ, instancedRenderer, null);
    }

    void beginPass(Matrix4f base, double camX, double camY, double camZ, InstancedTemplateRenderer instancedRenderer, TesrInstancingPipeline deferred) {
        if (localPoses != null) localPoses.clear();
        startSegment(base, camX, camY, camZ, instancedRenderer, deferred);
        passMark++;
        segment = 0;
    }

    void continuePass(Matrix4f base, double camX, double camY, double camZ, InstancedTemplateRenderer instancedRenderer, TesrInstancingPipeline deferred) {
        startSegment(base, camX, camY, camZ, instancedRenderer, deferred);
        // Baked groups are keyed by segment, so a group split by a flush keeps one mesh per side instead of rebaking
        segment++;
    }

    private void startSegment(Matrix4f base, double camX, double camY, double camZ, InstancedTemplateRenderer instancedRenderer, TesrInstancingPipeline deferred) {
        ModelDrawInputs.invalidateCurrent();
        if (glintCapture != null) glintCapture.invalidate();
        glintCapture = null;
        for (ShadowInstanceStream stream : shadowInstances.values()) stream.clear();
        baseMV.set(base);
        baseMVInv.set(base).invert();
        this.camX = camX;
        this.camY = camY;
        this.camZ = camZ;
        this.instanced = instancedRenderer;
        this.instancedActive = instancedRenderer != null;
        this.gpuCubeDataActive = instancedActive && instancedRenderer.gpuCubeDataEnabled();
        this.shadowInstancedActive = instancedActive && EntityShadowInstancesRenderer.available();
        this.deferred = instancedRenderer != null ? deferred : null;
        frameMark++;
        nowMs = clock.getAsLong();
    }

    boolean captureStillValid(Group group) {
        return group.frameMark == frameMark;
    }

    ModelPoseBatch localPoseBatch(TesrMaterial material) {
        if (!supportsLocalPoses(material)) return null;
        if (localPoses == null) localPoses = ModelPoseBatch.create();
        return localPoses;
    }

    private boolean supportsLocalPoses(TesrMaterial material) {
        if (!gpuCubeDataActive || !material.isStream() || material.shader() != null || !streamsInstanced(material)
            || glintCapture != null || peelRecording || peelReplaying || EntityShadowReplay.isRecording()
            || deferred != null && !deferred.hasInstancedVariant(instanced.gpuCubeInstancing())
            || !instanced.gpuCubeProvider().supportsLocalPoses()) return false;
        return true;
    }

    long captureVersion() { return frameMark; }

    /** Mutable lookup avoids allocating a key for each queued model part. Stored keys are never mutated. */
    private static final class DrawStateKey {
        int entity, block, item, color, overlayUv, segment;
        GlintMode glint;

        DrawStateKey set(int entity, int block, int item, GlintMode glint, int color, int overlayUv, int segment) {
            this.entity = entity;
            this.block = block;
            this.item = item;
            this.glint = glint;
            this.color = color;
            this.overlayUv = overlayUv;
            this.segment = segment;
            return this;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof DrawStateKey key && entity == key.entity && block == key.block
                && item == key.item && glint == key.glint && color == key.color && overlayUv == key.overlayUv && segment == key.segment;
        }

        @Override
        public int hashCode() {
            int ids = (entity * 31 + block) * 31 + item;
            return (((ids * 31 + glint.ordinal()) * 31 + color) * 31 + overlayUv) * 31 + segment;
        }
    }

    private final DrawStateKey lookupState = new DrawStateKey();

    private Group groupFor(RenderLayer layer, TesrMaterial material, int id) {
        Group group = null;
        boolean keyed = false;
        boolean perInstance = false;
        for (int i = 0; i < RECENT_GROUPS; i++) {
            final Group recent = recentGroups[i];
            if (recent == null || recent.layer != layer || recent.material != material) continue;
            if (!keyed) {
                keyed = true;
                perInstance = recent.stream && canInstance(recent);
                keyLookup(perInstance, id);
            }
            if (recent.state.equals(lookupState)) {
                group = recent;
                break;
            }
        }
        if (group == null) {
            if (!keyed) {
                perInstance = streamsInstanced(material);
                keyLookup(perInstance, id);
            }
            Reference2ObjectOpenHashMap<TesrMaterial, Object2ObjectOpenHashMap<DrawStateKey, Group>> byMaterial = groups.get(layer);
            if (byMaterial == null) {
                byMaterial = new Reference2ObjectOpenHashMap<>();
                groups.put(layer, byMaterial);
            }
            Object2ObjectOpenHashMap<DrawStateKey, Group> byState = byMaterial.get(material);
            if (byState == null) {
                byState = new Object2ObjectOpenHashMap<>();
                byMaterial.put(material, byState);
            }
            group = byState.get(lookupState);
            if (group == null) {
                final DrawStateKey key = new DrawStateKey().set(lookupState.entity, lookupState.block, lookupState.item,
                    lookupState.glint, lookupState.color, lookupState.overlayUv, lookupState.segment);
                group = new Group(layer, material, perInstance ? 0 : id, key);
                group.lastUsedMs = nowMs;
                byState.put(key, group);
                byLayer.computeIfAbsent(layer, l -> new ObjectArrayList<>()).add(group);
            }
            recentGroups[recentGroupNext] = group;
            recentGroupNext = (recentGroupNext + 1) % RECENT_GROUPS;
        }
        if (group.renderableClass == null) {
            group.renderableClass = TesrAttribution.currentRenderable;
        }
        return group;
    }

    private void keyLookup(boolean perInstance, int id) {
        if (perInstance) {
            lookupState.set(0, 0, 0, GlintMode.NONE, 0, 0, 0);
            return;
        }
        final CapturedRenderingState captured = CapturedRenderingState.INSTANCE;
        final boolean entityKind = source.effectiveIdKind() == AngelicaBufferSource.GroupIdKind.ENTITY;
        lookupState.set(entityKind ? id : captured.getCurrentRenderedEntity(), entityKind ? captured.getCurrentRenderedBlockEntity() : id,
            captured.getCurrentRenderedItem(), captured.getInlineGlint(), AngelicaBufferSource.packEntityColor(captured.getCurrentEntityColor()),
            captured.getOverlayUv(), segment);
    }

    void forceStreaming(RenderLayer layer, TesrMaterial material, int blockEntityId) {
        promote(groupFor(layer, material, blockEntityId));
    }

    /** Copies the vertices into the layer buffer before the caller may reuse the input array. */
    void streamVertices(RenderLayer layer, int id, int[] packed, int vertexCount, Matrix4fc mv) {
        EntityShadowReplay.rejectForeignDraw();
        storeVertices(layer, id, packed, vertexCount, mv);
    }

    /** Copies both the layer vertices and any replay recording before the input array is reused. */
    void streamAndRecord(RenderLayer layer, int id, int[] packed, int vertexCount, Matrix4fc mv, EntityRenderCommands.DrawInputs inputs) {
        final boolean record = recordsEntitySubmission(inputs);
        storeVertices(layer, id, packed, vertexCount, mv);
        if (record) EntityShadowReplay.recordStream(mv, packed, vertexCount, id, inputs);
    }

    boolean canInstanceShadows() {
        return shadowInstancedActive
            && (deferred == null || deferred.hasInstancedVariant(Instancing.SHADOW));
    }

    ShadowInstanceWriter beginShadowInstances(RenderLayer layer, Matrix4fc modelView, int light, long entityInfo, int overlay) {
        return beginShadowInstances(layer, modelView, light, entityInfo, overlay, false);
    }

    ShadowInstanceWriter beginShadowInstances(RenderLayer layer, Matrix4fc modelView, int light, long entityInfo, int overlay,
                                              boolean projectReceivers) {
        ModelDrawInputs.invalidateCurrent();
        if (glintCapture != null) glintCapture.invalidate();
        EntityShadowReplay.rejectForeignDraw();
        ShadowInstanceStream stream = shadowInstances.get(layer);
        if (stream == null) {
            stream = new ShadowInstanceStream(source, layer);
            shadowInstances.put(layer, stream);
        }
        stream.begin(modelView, light, entityInfo, overlay, projectReceivers);
        return stream;
    }

    private void storeVertices(RenderLayer layer, int id, int[] packed, int vertexCount, Matrix4fc mv) {
        ModelDrawInputs.invalidateCurrent();
        if (glintCapture != null) glintCapture.invalidate();
        source.getBuffer(layer, id).addPackedVertices(packed, vertexCount, mv, scratchVec);
        streamedInstances++;
    }

    void queue(long scope, TemplateBuffer template, RenderLayer layer, TesrMaterial material, Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id, Matrix4f texMatrix) {
        queue(scope, template, null, 1.0f, layer, material, currentMV, packedLight, colorABGR, overlayABGR, entityInfo, id, texMatrix, null);
    }

    boolean instancesCubes(TesrMaterial material) {
        return instancedActive && glintCapture == null && material.isStream() && material.shader() == null;
    }

    boolean instancesAtlasCubes(TesrMaterial material) {
        return instancesCubes(material) && hasCubeAtlasProgram();
    }

    boolean instancesAtlasTemplates(TesrMaterial material) {
        return instancesCubes(material) && hasTemplateAtlasProgram();
    }

    boolean hasCubeAtlasProgram() {
        return deferred == null || deferred.hasInstancedVariant(Instancing.CUBE)
            || gpuCubeDataActive && deferred.hasInstancedVariant(instanced.gpuCubeInstancing());
    }

    boolean hasTemplateAtlasProgram() {
        return deferred == null || deferred.hasInstancedVariant(Instancing.TEMPLATE_ATLAS);
    }

    /** Registered meshes require a shared-matrix draw that preserves the active program's matrix semantics. */
    boolean acceptsRegisteredGeometry() {
        return instancedActive && (deferred == null || deferred.hasInstancedVariant(Instancing.TEMPLATE));
    }

    void queue(long scope, TemplateBuffer template, CubeParams[] cubes, float scale, RenderLayer layer, TesrMaterial material, Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id, Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        storeModel(scope, template, cubes, scale, layer, material, currentMV, packedLight, colorABGR, overlayABGR, entityInfo, id, texMatrix, atlasSlot, null);
    }

    private void refreshModelTarget(ModelTarget target, boolean record) {
        final Group group = target.group;
        target.instanced = drawsInstanced(group);
        target.packed = packsModelInstances(group, null);
        target.capturingBase = keepsBaseUpload(null);
        target.record = record;
        target.directPacked = target.instanced && target.packed && !record && !group.gpuCubeData
            && (group.probe == null || !group.probe.probing);
        target.localPose = target.instanced && group.gpuCubeData && supportsLocalPoses(group.material);
        target.templateInputs = 0;
        if (target.instanced && group.costSelectable) {
            if (deferred == null) {
                target.templateInputs = NEED_MATRIX | NEED_ATLAS;
            } else {
                if (templateInputAvailable(group, false)) target.templateInputs |= NEED_MATRIX;
                if (templateInputAvailable(group, true)) target.templateInputs |= NEED_ATLAS;
            }
        }
    }

    void bindModelTarget(ModelTarget target, RenderLayer layer, int id, EntityRenderCommands.DrawInputs inputs) {
        final boolean record = recordsEntitySubmission(inputs);
        final Group group = groupFor(layer, inputs.material, id);
        touch(group, layer);
        target.group = group;
        refreshModelTarget(target, record);
    }

    void refreshModelTarget(ModelTarget target, EntityRenderCommands.DrawInputs inputs) {
        refreshModelTarget(target, recordsEntitySubmission(inputs));
    }

    void queueAndRecord(ModelTarget target, TemplateBuffer template, CubeParams[] cubes, float scale, Matrix4fc currentMV,
        int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id, Matrix4f texMatrix,
        EntityTextureAtlas.Slot atlasSlot, boolean cubesInsideTexture, EntityRenderCommands.DrawInputs inputs) {
        final Group group = target.group;
        final boolean record = target.record;
        trackQueuedModel(group, target.instanced);
        final boolean templateInput = (target.templateInputs & (atlasSlot == null ? NEED_MATRIX : NEED_ATLAS)) != 0;
        if (target.directPacked) {
            if (templateInput && cubes != null && cubes.length > 1 && (atlasSlot == null || template.atlasUvCompatible)
                && group.selectTemplateInput(template, cubes.length, atlasSlot != null)) cubes = null;
            putPackedPart(group, template, cubes, scale, currentMV, packedLight, colorABGR, overlayABGR, entityInfo,
                texMatrix, atlasSlot);
            return;
        }
        final InstanceColumns captured = storeModel(group, template, cubes, scale, currentMV, packedLight, colorABGR,
            overlayABGR, entityInfo, id, texMatrix, atlasSlot, null, target.instanced, target.packed, target.capturingBase, target.geometry,
            templateInput);
        if (record) recordModel(captured, template, cubes, scale, group.layer, currentMV, packedLight, colorABGR,
            overlayABGR, entityInfo, id, texMatrix, cubesInsideTexture, inputs);
    }

    /** Streaming fixed-function parts have no replay, probe, programmable shader or base-upload consumers. */
    private void putPackedPart(Group group, TemplateBuffer template, CubeParams[] cubes, float scale, Matrix4fc pose,
                               int light, int color, int overlay, long info, Matrix4f textureMatrix, EntityTextureAtlas.Slot slot) {
        group.queuedThisFrame = true;
        final InstanceColumns columns = cubes == null ? group.templateColumns : group.cubeColumns;
        final TexRun run = group.openOrExtendRun(columns, textureMatrix);
        if (cubes == null) {
            columns.addPackedTemplate(template, pose, light, color, overlay, info, slot);
            recordTemplateInput(1, slot != null);
            run.instances++;
        } else {
            columns.addPackedCubes(cubes, scale, pose, light, color, overlay, info, slot);
            recordInput("packed_cube", 1, (long) cubes.length * CubeInstancedAttribs.STRIDE);
            run.instances += cubes.length;
        }
        run.last.end = columns.size;
        run.parts++;
    }

    private InstanceColumns storeModel(long scope, TemplateBuffer template, CubeParams[] cubes, float scale, RenderLayer layer, TesrMaterial material, Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id, Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot, InstanceRange replayed) {
        final Group group = groupFor(layer, material, id);
        touch(group, layer);
        if (group.couplable) linkDepthScope(group, scope);
        final boolean instancedPath = drawsInstanced(group);
        final boolean templateInput = instancedPath && cubes != null && cubes.length > 1 && group.costSelectable
            && (atlasSlot == null || template.atlasUvCompatible) && templateInputAvailable(group, atlasSlot != null);
        return storeModel(group, template, cubes, scale, currentMV, packedLight, colorABGR, overlayABGR, entityInfo,
            id, texMatrix, atlasSlot, replayed, instancedPath, packsModelInstances(group, replayed), keepsBaseUpload(replayed), null, templateInput);
    }

    void queueGeometry(ModelTarget target, TemplateBuffer template, Matrix4fc pose, int light, int color,
                       int overlay, long info, int id, Matrix4f textureMatrix, EntityTextureAtlas.Slot atlasSlot,
                       EntityRenderCommands.DrawInputs inputs) {
        final Group group = target.group;
        trackQueuedModel(group, target.instanced);
        group.queuedThisFrame = true;
        final InstanceColumns columns = group.templateColumns;
        final TexRun run = group.openOrExtendRun(columns, textureMatrix);
        columns.addTemplate(template, pose, light, color, overlay, info, atlasSlot);
        recordTemplateInput(1, atlasSlot != null);
        run.last.end = columns.size;
        run.parts++;
        run.instances++;
        if (target.record) recordModel(columns, template, null, 1, group.layer, pose, light, color,
            overlay, info, id, textureMatrix, template.atlasUvCompatible, inputs);
    }

    boolean queueLocalPart(ModelTarget target, CubeParams[] cubes, float scale, ModelPoseBatch poses, int node,
                           int light, int color, int overlay, long info, Matrix4f textureMatrix,
                           EntityTextureAtlas.Slot atlasSlot) {
        final Group group = target.group;
        if (poses != localPoses || !target.localPose) return false;
        trackQueuedModel(group, true);
        group.queuedThisFrame = true;
        final InstanceColumns columns = group.cubeColumns;
        final TexRun run = group.openOrExtendRun(columns, textureMatrix);
        columns.addLocalCubes(cubes, scale, poses, node, light, color, overlay, info,
            atlasSlot, target.geometry, instanced.gpuCubeProvider());
        recordCompactCubeInput(cubes.length);
        run.last.end = columns.size;
        run.parts++;
        run.instances += cubes.length;
        return true;
    }

    void queueAndRecord(TemplateBuffer template, CubeParams[] cubes, float scale, RenderLayer layer, Matrix4fc currentMV,
        int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id, Matrix4f texMatrix,
        EntityTextureAtlas.Slot atlasSlot, boolean cubesInsideTexture, EntityRenderCommands.DrawInputs inputs) {
        ModelDrawInputs.invalidateCurrent();
        final boolean record = recordsEntitySubmission(inputs);
        final InstanceColumns captured = storeModel(0, template, cubes, scale, layer, inputs.material, currentMV, packedLight,
            colorABGR, overlayABGR, entityInfo, id, texMatrix, atlasSlot, null);
        if (record) recordModel(captured, template, cubes, scale, layer, currentMV, packedLight, colorABGR,
            overlayABGR, entityInfo, id, texMatrix, cubesInsideTexture, inputs);
    }

    private void recordModel(InstanceColumns captured, TemplateBuffer template, CubeParams[] cubes, float scale,
        RenderLayer layer, Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo,
        int id, Matrix4f texMatrix, boolean cubesInsideTexture, EntityRenderCommands.DrawInputs inputs) {
        // Replay ranges require a template for every instance.
        final InstanceColumns source = captured != null && captured.templates.size() == captured.size ? captured : null;
        final boolean allowAtlas = cubesInsideTexture && GlintMode.fromEntityInfo(entityInfo) == GlintMode.NONE;
        final EntityRenderCommands.Model entry = EntityShadowReplay.recordModel(source, layer, inputs, id, allowAtlas, currentMV, texMatrix);
        if (entry != null && source == null) {
            entry.instance.set(template, packedLight, colorABGR, overlayABGR, entityInfo);
            entry.cubes = cubes;
            entry.scale = scale;
        }
    }

    private boolean recordsEntitySubmission(EntityRenderCommands.DrawInputs inputs) {
        if (!EntityShadowReplay.isRecording()) return false;
        if (!ModelPartBatcher.INSTANCE.recordsEntitySubmissions(this)) {
            EntityShadowReplay.rejectForeignDraw();
            return false;
        }
        GLStateManager.requireExitTextureFilter(inputs.textureId, inputs.material.isUnfilteredAtlas());
        return true;
    }

    private boolean keepsBaseUpload(InstanceRange replayed) {
        return replayed != null && replayed.reuseUpload || glintCapture != null && glintCapture.keepsBaseUpload();
    }

    private InstanceColumns storeModel(Group group, TemplateBuffer template, CubeParams[] cubes, float scale,
        Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo, int id,
        Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot, InstanceRange replayed,
                                       boolean instancedPath, boolean packed, boolean capturingBase, GpuCubeGeometry geometry, boolean templateInput) {
        final RenderLayer layer = group.layer;
        if (instancedPath && cubes != null && cubes.length > 1 && group.costSelectable
            && (atlasSlot == null || template.atlasUvCompatible) && templateInput) {
            if (group.selectTemplateInput(template, cubes.length, atlasSlot != null)) cubes = null;
        }
        group.queuedThisFrame = true;
        if (group.streamPath) {
            final boolean segments = !instancedPath && template.drawMode == layer.getDrawMode();
            if (group.probe != null && group.probe.probing && (instancedPath || segments)) {
                probe(group, template, currentMV, packedLight, colorABGR, texMatrix);
            }
            if (instancedPath && cubes != null && group.shaderEntry == null) {
                final TexRun run = group.openOrExtendRun(group.cubeColumns, texMatrix, false, capturingBase && group.opaque);
                if (packed && group.gpuCubeData) {
                    group.cubeColumns.addCompactCubes(cubes, scale, currentMV, packedLight, colorABGR, overlayABGR,
                        entityInfo, atlasSlot, geometry, instanced.gpuCubeProvider());
                    recordCompactCubeInput(cubes.length);
                } else if (packed) {
                    group.cubeColumns.addPackedCubes(cubes, scale, currentMV, packedLight, colorABGR, overlayABGR, entityInfo, atlasSlot);
                    recordInput("packed_cube", 1, (long) cubes.length * CubeInstancedAttribs.STRIDE);
                } else {
                    group.cubeColumns.addCubes(deferred != null ? template : null, cubes, scale, currentMV, packedLight,
                        colorABGR, overlayABGR, entityInfo, atlasSlot, geometry);
                    recordColumnCubeInput(1, cubes.length, group.gpuCubeData);
                }
                run.last.end = group.cubeColumns.size;
                run.parts++;
                run.instances += cubes.length;
                if (glintCapture != null) glintCapture.record(group, group.cubeColumns, run, group.cubeColumns.size - 1, group.cubeColumns.size, cubes.length);
                if (replayed != null) replayed.set(group.cubeColumns, run, group.cubeColumns.size - 1, group.cubeColumns.size);
                return deferred != null ? group.cubeColumns : null;
            }
            if (instancedPath) {
                final TexRun run = group.openOrExtendRun(group.templateColumns, texMatrix, false, capturingBase && group.opaque);
                if (packed) {
                    group.templateColumns.addPackedTemplate(template, currentMV, packedLight, colorABGR, overlayABGR, entityInfo, atlasSlot);
                } else {
                    group.templateColumns.addTemplate(template, currentMV, packedLight, colorABGR, overlayABGR, entityInfo, atlasSlot);
                }
                recordTemplateInput(1, atlasSlot != null);
                run.last.end = group.templateColumns.size;
                run.parts++;
                run.instances++;
                if (glintCapture != null) glintCapture.record(group, group.templateColumns, run, group.templateColumns.size - 1, group.templateColumns.size, 1);
                if (replayed != null) replayed.set(group.templateColumns, run, group.templateColumns.size - 1, group.templateColumns.size);
                return group.templateColumns;
            }
            if (group.stream && glintCapture != null) glintCapture.invalidate();
            if (segments) {
                source.getBuffer(layer, id).addTemplateInstance(template, currentMV, scratchVec, colorABGR, packedLight, texMatrix);
                streamedInstances++;
                return null;
            }
            if (!group.stream) {
                final DepthEqualSet set = activeDepthEqualSet(group);
                if (set != null) {
                    switchSetNextFrame(set, false);
                } else {
                    resetPromotion(group);
                }
            }
            // touch recorded this geometry as stream segments, but it draws with the baked columns
            TranslucentPeel.queued(layer, this, group);
        }
        toAnchorRelative(group, currentMV);
        final Matrix4f bakedTexMatrix = atlasSlot != null ? atlasSlot.uvMatrix : texMatrix;
        final InstanceColumns cols = group.templateColumns;
        final int index = cols.size;
        cols.add(template, scratchMat, packedLight, colorABGR, overlayABGR, entityInfo);
        group.addTexMatrix(bakedTexMatrix);
        if (!group.dirty && !group.snapshot.matches(index, template, cols.matrices, index * 16, packedLight, colorABGR, bakedTexMatrix)) {
            group.dirty = true;
        }
        return null;
    }

    private boolean packsModelInstances(Group group, InstanceRange replayed) {
        return group.packedStream && deferred == null && glintCapture == null && replayed == null
            && !peelRecording && !peelReplaying && !EntityShadowReplay.isRecording();
    }

    /** Reuses one selected group without repeating its lookup or frame initialization. */
    static final class ModelTarget {
        Group group;
        GpuCubeGeometry geometry;
        boolean instanced, packed, directPacked, capturingBase, record, localPose;
        int templateInputs;

        void clear() {
            group = null;
            geometry = null;
        }
    }

    private void recordTemplateInput(int parts, boolean atlas) {
        recordInput(atlas ? "atlas_template" : "template", parts,
            (long) parts * (atlas ? TemplateAtlasInstancedAttribs.STRIDE : InstancedAttribs.STRIDE));
    }

    private void recordCompactCubeInput(int cubes) {
        recordInput("compact_cube", 1, GpuCubeLayout.PART_STRIDE + (long) cubes * GpuCubeLayout.REFERENCE_STRIDE);
    }

    private void recordColumnCubeInput(int parts, int cubes, boolean gpu) {
        recordInput(gpu ? "gpu_cube_columns" : "cube_columns", parts, gpu ? (long) parts * GpuCubeLayout.PART_STRIDE
            + (long) cubes * GpuCubeLayout.REFERENCE_STRIDE : (long) cubes * CubeInstancedAttribs.STRIDE);
    }

    private static void recordInput(String route, int parts, long serializedBytes) {
        RenderCaptures.event(CaptureEvidence.STATE, "model_input", () -> Map.of(
            "route", route, "parts", parts, "serializedBytes", serializedBytes), CaptureStackSite.DETECTION);
    }

    private boolean templateInputAvailable(Group group, boolean atlas) {
        final int kind = atlas ? NEED_ATLAS : NEED_MATRIX;
        if ((group.checkedTemplateInputs & kind) == 0) {
            if (deferred == null || deferred.hasInstancedVariant(atlas ? Instancing.TEMPLATE_ATLAS : Instancing.TEMPLATE)) {
                group.availableTemplateInputs |= kind;
            }
            group.checkedTemplateInputs |= kind;
        }
        return (group.availableTemplateInputs & kind) != 0;
    }

    void copyInstances(InstanceColumns src, int start, int end, RenderLayer layer, TesrMaterial material, int packedLight, int colorABGR, int overlayABGR, Matrix4f texMatrix) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        final Group group = groupFor(layer, material, 0);
        touch(group, layer);
        final boolean cubes = !src.cubes.isEmpty();
        final InstanceColumns dst = cubes ? group.cubeColumns : group.templateColumns;
        final TexRun run = group.openOrExtendRun(dst, texMatrix);
        final int first = dst.size;
        dst.appendRange(src, start, end, packedLight, colorABGR, overlayABGR);
        int instances = end - start;
        if (cubes) {
            instances = 0;
            final Object[] srcCubesArray = src.cubes.elements();
            for (int i = start; i < end; i++) instances += ((CubeParams[]) srcCubesArray[i]).length;
        }
        run.last.end = dst.size;
        run.parts += end - start;
        run.instances += instances;
        if (cubes) recordColumnCubeInput(end - start, instances, group.gpuCubeData);
        else recordTemplateInput(end - start, false);
        if (glintCapture != null) glintCapture.record(group, dst, run, first, dst.size, instances);
    }

    void queueReplay(TemplateBuffer template, CubeParams[] cubes, float scale, RenderLayer layer, TesrMaterial material,
        Matrix4fc modelView, int light, int color, int overlay, long entityInfo, int id, Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot, InstanceRange replayed) {
        ModelDrawInputs.invalidateCurrent();
        if (replayed != null) replayed.reset();
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.pushEntityState();
        try {
            storeReplay(template, cubes, scale, layer, material, modelView, light, color, overlay, entityInfo, id, texMatrix, atlasSlot, replayed);
        } finally {
            state.popEntityState();
        }
    }

    private void storeReplay(TemplateBuffer template, CubeParams[] cubes, float scale, RenderLayer layer, TesrMaterial material,
        Matrix4fc modelView, int light, int color, int overlay, long entityInfo, int id, Matrix4f texMatrix, EntityTextureAtlas.Slot atlasSlot, InstanceRange replayed) {
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.setCurrentEntityAndItem(InstancedAttribs.unpackId(entityInfo, 0), InstancedAttribs.unpackId(entityInfo, 32));
        state.setInlineGlint(GlintMode.fromEntityInfo(entityInfo));
        state.setCurrentBlockEntity(InstancedAttribs.unpackId(entityInfo, 16));
        AngelicaBufferSource.setEntityOverlay(overlay, CapturedRenderingState.overlayUv(entityInfo));
        storeModel(0, template, cubes, scale, layer, material, modelView, light, color, overlay, entityInfo, id, texMatrix, atlasSlot, replayed);
    }

    private void linkDepthScope(Group group, long scope) {
        if (scope == 0) return;
        if (scope != openScope) {
            openScope = scope;
            openDepthEqualSet = null;
            openWriters.clear();
        }
        if (group.coupledScope == scope) return;
        group.coupledScope = scope;
        if (openDepthEqualSet == null && !group.material.isDepthEqual()) {
            openWriters.add(group);
            return;
        }
        openDepthEqualSet = join(openDepthEqualSet, group);
        for (int i = 0, n = openWriters.size(); i < n; i++) {
            openDepthEqualSet = join(openDepthEqualSet, openWriters.get(i));
        }
        openWriters.clear();
        if (!group.queuedThisFrame) adopt(group, openDepthEqualSet.instanced);
    }

    private DepthEqualSet join(DepthEqualSet set, Group group) {
        final DepthEqualSet own = group.depthEqualSet;
        if (own == null) {
            if (set == null) {
                set = new DepthEqualSet();
                set.anchor.set(group.anchor);
            }
            set.add(group);
            joinAnchor(set, group);
            settle(set, set.instanced || promoted(group));
            return set;
        }
        if (set == null || set == own) return own;
        final DepthEqualSet survivor = set.members.size() >= own.members.size() ? set : own;
        final DepthEqualSet absorbed = survivor == set ? own : set;
        final boolean instanced = wantsInstanced(survivor) || wantsInstanced(absorbed);
        for (int i = 0, n = absorbed.members.size(); i < n; i++) {
            final Group member = absorbed.members.get(i);
            survivor.add(member);
            joinAnchor(survivor, member);
        }
        settle(survivor, instanced);
        absorbed.members.clear();
        absorbed.depthEqualMembers = 0;
        absorbed.streamMembers = 0;
        absorbed.clearPath();
        if (openDepthEqualSet == absorbed) openDepthEqualSet = survivor;
        return survivor;
    }

    private void joinAnchor(DepthEqualSet set, Group group) {
        if (group.frameMark != frameMark) return;
        if (!group.queuedThisFrame) {
            adoptAnchor(group, set);
        } else if (set.anchorFrame < 0) {
            set.anchor.set(group.anchor);
            set.anchorFrame = passMark;
            for (int i = 0, n = set.members.size(); i < n; i++) {
                final Group member = set.members.get(i);
                if (member.frameMark == frameMark && !member.queuedThisFrame) adoptAnchor(member, set);
            }
        }
    }

    private static void adoptAnchor(Group group, DepthEqualSet set) {
        if (group.anchored && group.anchor.sameAs(set.anchor)) return;
        group.anchor.set(set.anchor);
        group.anchored = true;
        group.builtCount = -1;
    }

    private static boolean promoted(Group group) {
        return group.streamPath && !group.stream;
    }

    private static boolean wantsInstanced(DepthEqualSet set) {
        if (set.depthEqualMembers > 0) return set.instanced;
        for (int i = 0, n = set.members.size(); i < n; i++) {
            if (promoted(set.members.get(i))) return true;
        }
        return false;
    }

    private void settle(DepthEqualSet set, boolean wantInstanced) {
        switchSetNextFrame(set, (wantInstanced || set.streamMembers > 0) && allCanInstance(set));
    }

    private void refresh(DepthEqualSet set) {
        if (set.checkedFrame == passMark) return;
        set.checkedFrame = passMark;
        if (set.anchorFrame != passMark && set.anchor.stale(camX, camY, camZ)) set.anchor.moveTo(camX, camY, camZ);
        set.anchorFrame = passMark;
        if ((set.streamMembers > 0 || set.instanced) && set.instanced != allCanInstance(set)) {
            ModelDrawInputs.invalidateCurrent();
            set.instanced = !set.instanced;
            set.effectiveFrame = passMark - 1;
        }
    }

    private void adopt(Group group, boolean instanced) {
        if (group.streamPath == instanced) return;
        if (instanced) {
            promote(group);
        } else {
            ModelDrawInputs.invalidateCurrent();
            group.streamPath = false;
            clearPromotionTracking(group);
        }
    }

    private void toAnchorRelative(Group group, Matrix4fc currentMV) {
        scratchMat.set(baseMVInv).mul(currentMV);
        TesrAnchorMath.toAnchorRelative(scratchMat, camX, camY, camZ, group.anchor.x, group.anchor.y, group.anchor.z);
    }

    private void probe(Group group, TemplateBuffer template, Matrix4fc currentMV, int packedLight, int colorABGR, Matrix4f texMatrix) {
        toAnchorRelative(group, currentMV);
        scratchMat.get(matScratch);
        group.probe.record(template, matScratch, packedLight, colorABGR, texMatrix, instanceHash(template, scratchMat, packedLight, colorABGR, texMatrix));
    }

    private static long instanceHash(TemplateBuffer template, Matrix4f anchorRelative, int packedLight, int colorABGR, Matrix4f texMatrix) {
        return TesrAnchorMath.instanceHash(System.identityHashCode(template), anchorRelative, packedLight, colorABGR) ^ TesrAnchorMath.texMatrixHash(texMatrix);
    }

    private long hashSum(Group group) {
        final InstanceColumns cols = group.templateColumns;
        long sum = 0;
        for (int i = 0, n = cols.size; i < n; i++) {
            scratchMat.set(cols.matrices, i * 16);
            sum += instanceHash(cols.templates.get(i), scratchMat, cols.lights.getInt(i), cols.colors.getInt(i), group.instTexMatrices.get(i));
        }
        return sum;
    }

    boolean canCopyInstances(TesrMaterial material) {
        return material.isStream() && streamsInstanced(material);
    }

    @Override
    public boolean hasDraws(RenderLayer layer) {
        final ShadowInstanceStream shadows = shadowInstances.get(layer);
        if (shadows != null && shadows.size() != 0) return true;
        final ObjectArrayList<Group> list = segmentGroups(layer);
        if (list == null) return false;
        final var listSize = list.size();
        final Object[] listArray = list.elements();
        for (int i = 0; i < listSize; i++) {
            if (live((Group) listArray[i])) return true;
        }
        return false;
    }

    void referenceInstances(InstanceColumns src, int start, int end, RenderLayer layer, TesrMaterial material, int colorABGR, Matrix4f texMatrix) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        final Group group = groupFor(layer, material, 0);
        touch(group, layer);
        final boolean cubes = !src.cubes.isEmpty();
        final InstanceColumns dst = cubes ? group.cubeColumns : group.templateColumns;
        final int instances = instanceCount(src, start, end, cubes);
        final TexRun run = group.referenceRun(dst, src, null, colorABGR, texMatrix, false, start);
        run.last.end = end;
        run.parts += end - start;
        run.instances += instances;
        dst.referencedParts += end - start;
        if (glintCapture != null) glintCapture.record(group, dst, run, start, end, instances);
    }

    void referenceGlintLayers(InstanceColumns src, TexRun sourceRun, int start, int end, RenderLayer layer, TesrMaterial material, int colorABGR, Matrix4f first, Matrix4f second) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        final Group group = groupFor(layer, material, 0);
        touch(group, layer);
        final boolean cubes = !src.cubes.isEmpty();
        final InstanceColumns dst = cubes ? group.cubeColumns : group.templateColumns;
        final int instances = instanceCount(src, start, end, cubes);
        final TexRun run = group.referenceRun(dst, src, sourceRun, colorABGR, first, true, start);
        run.last.end = end;
        run.parts += end - start;
        run.instances += instances;
        group.replayRange(dst, run, start, end, instances, second, true);
        dst.referencedParts += end - start;
    }

    void queueGlintLayers(TemplateBuffer template, RenderLayer layer, TesrMaterial material, Matrix4fc currentMV, int packedLight, int colorABGR, int overlayABGR, long entityInfo, Matrix4f first, Matrix4f second) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        final Group group = groupFor(layer, material, 0);
        touch(group, layer);
        final InstanceColumns dst = group.templateColumns;
        final int index = dst.size;
        final TexRun run = group.openOrExtendRun(dst, first, true, false);
        dst.add(template, currentMV, packedLight, colorABGR, overlayABGR, entityInfo);
        run.last.end = dst.size;
        run.parts++;
        run.instances++;
        group.replayRange(dst, run, index, index + 1, 1, second, true);
    }

    void replayRange(Group group, InstanceColumns columns, TexRun original, int start, int end, int instances, Matrix4f matrix) {
        ModelDrawInputs.invalidateCurrent();
        EntityShadowReplay.rejectForeignDraw();
        group.replayRange(columns, original, start, end, instances, matrix, false);
    }

    void sweep(long now) {
        ModelDrawInputs.invalidateCurrent();
        segmentGroups.values().removeIf(index -> index.frameMark != frameMark);
        Arrays.fill(recentGroups, null);
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            final var listSize = list.size();
            final Object[] listArray = list.elements();
            for (int i = listSize - 1; i >= 0; i--) {
                final Group group = (Group) listArray[i];
                if (now - group.lastUsedMs <= GROUP_TTL_MS) continue;
                group.mesh.delete();
                group.deletePackedInstances();
                group.clearScratch();
                list.remove(i);
                final DepthEqualSet set = group.depthEqualSet;
                if (set != null) {
                    set.remove(group);
                    if (group.material.isDepthEqual() && set.depthEqualMembers == 0) set.clearPath();
                }
                final Reference2ObjectOpenHashMap<TesrMaterial, Object2ObjectOpenHashMap<DrawStateKey, Group>> byMaterial = groups.get(group.layer);
                if (byMaterial != null) {
                    final Object2ObjectOpenHashMap<DrawStateKey, Group> byId = byMaterial.get(group.material);
                    if (byId != null) {
                        byId.remove(group.state);
                    }
                }
            }
        }
    }

    private void touch(Group group, RenderLayer layer) {
        if (group.frameMark != frameMark) {
            final DepthEqualSet set = activeDepthEqualSet(group);
            if (set != null) refresh(set);
            if (passMark - group.passMark > IDLE_RESET_FRAMES) {
                resetPromotion(group);
            } else if (promoted(group)) {
                final boolean pinned = set != null && set.streamMembers > 0;
                final Probe probe = group.probe;
                if (probe.probing && probe.finish()) {
                    if (set == null) {
                        resetPromotion(group);
                    } else if (!pinned && set.instanced && allStable(set)) {
                        switchSetNextFrame(set, false);
                    }
                }
                if (group.streamPath && !pinned && nowMs - probe.lastMs >= STABILITY_PROBE_MS) {
                    probe.start(nowMs);
                } else {
                    probe.probing = false;
                }
            }
            if (set != null) {
                if (passMark > set.effectiveFrame) adopt(group, set.instanced);
            } else if (group.stream && !group.streamPath) {
                resetPromotion(group);
            }
            group.queuedThisFrame = false;
            group.frameMark = frameMark;
            group.gpuCubeData = gpuCubeDataActive && group.material.shader() == null
                && (deferred == null || deferred.hasInstancedVariant(instanced.gpuCubeInstancing()));
            group.checkedTemplateInputs = 0;
            group.availableTemplateInputs = 0;
            group.passMark = passMark;
            addToSegment(group);
            group.lastUsedMs = nowMs;
            group.dirty = false;
            group.clearInstances();
            if (set != null) {
                adoptAnchor(group, set);
            } else if (!group.anchored || group.anchor.stale(camX, camY, camZ)) {
                group.anchor.moveTo(camX, camY, camZ);
                group.anchored = true;
                group.builtCount = -1;
            }
            source.declareUse(layer);
        }
        trackQueuedModel(group, drawsInstanced(group));
    }

    private void trackQueuedModel(Group group, boolean instancedPath) {
        final RenderLayer layer = group.layer;
        if (instancedPath) {
            TranslucentPeel.queuedUnordered(layer);
        } else if (group.streamPath) {
            TranslucentPeel.queued(layer, source, layer);
        } else {
            TranslucentPeel.queued(layer, this, group);
        }
    }

    private void addToSegment(Group group) {
        SegmentGroups entry = segmentGroups.get(group.layer);
        if (entry == null) {
            entry = new SegmentGroups();
            segmentGroups.put(group.layer, entry);
        }
        if (entry.frameMark != frameMark) {
            entry.groups.clear();
            entry.frameMark = frameMark;
        }
        entry.groups.add(group);
    }

    private ObjectArrayList<Group> segmentGroups(RenderLayer layer) {
        final SegmentGroups entry = segmentGroups.get(layer);
        return entry != null && entry.frameMark == frameMark ? entry.groups : null;
    }

    private void switchSetNextFrame(DepthEqualSet set, boolean instanced) {
        if (set.instanced == instanced) return;
        ModelDrawInputs.invalidateCurrent();
        set.instanced = instanced;
        set.effectiveFrame = passMark;
    }

    private static DepthEqualSet activeDepthEqualSet(Group group) {
        final DepthEqualSet set = group.depthEqualSet;
        return set != null && set.depthEqualMembers > 0 ? set : null;
    }

    private boolean allStable(DepthEqualSet set) {
        for (int i = 0, n = set.members.size(); i < n; i++) {
            final Group member = set.members.get(i);
            if (member.streamPath && passMark - member.passMark <= IDLE_RESET_FRAMES && (member.probe == null || member.probe.stableProbes < DEMOTE_AFTER_STABLE_PROBES)) return false;
        }
        return true;
    }

    private boolean allCanInstance(DepthEqualSet set) {
        for (int i = 0, n = set.members.size(); i < n; i++) {
            if (!canInstance(set.members.get(i))) return false;
        }
        return true;
    }

    private static void resetPromotion(Group group) {
        if (group.streamPath != group.stream) ModelDrawInputs.invalidateCurrent();
        group.streamPath = group.stream;
        clearPromotionTracking(group);
    }

    private static void clearPromotionTracking(Group group) {
        group.promoteWindowRebakes = 0;
        if (group.probe != null) group.probe.reset();
        group.builtCount = -1;
    }

    void endProjectedShadowFrame() {
        if (shadowRenderer != null) shadowRenderer.endFrame();
    }

    void clear() {
        ModelDrawInputs.invalidateCurrent();
        if (localPoses != null) localPoses.delete();
        localPoses = null;
        shadowInstances.clear();
        if (shadowRenderer != null) shadowRenderer.delete();
        shadowRenderer = null;
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            final var listSize = list.size();
            final Object[] listArray = list.elements();
            for (int i = 0; i < listSize; i++) {
                final Group group = (Group) listArray[i];
                group.clearInstances();
                group.mesh.delete();
                group.deletePackedInstances();
                group.clearScratch();
            }
        }
        byLayer.clear();
        segmentGroups.clear();
        deferredPromotions.clear();
        deferredSwitches.clear();
        peelRecording = false;
        peelReplaying = false;
        groups.clear();
        openScope = 0;
        openDepthEqualSet = null;
        openWriters.clear();
        Arrays.fill(recentGroups, null);
        fallbackMesh.delete();
        fallbackView.clear();
        fallbackScratch = null;
        texApplied = false;
        instanced = null;
        instancedActive = false;
        shadowInstancedActive = false;
        deferred = null;
    }

    @Override
    public void drawLayer(RenderLayer layer) {
        ModelDrawInputs.invalidateCurrent();
        if (glintCapture != null) glintCapture.invalidate();
        final ShadowInstanceStream shadows = shadowInstances.get(layer);
        if (shadows != null && shadows.size() != 0) {
            if (shadowRenderer == null) shadowRenderer = new EntityShadowInstancesRenderer(TesrBatchRenderer.INSTANCE.instanceRing());
            try {
                instancedDraws += shadows.draw(shadowRenderer, deferred);
                instancedInstances += shadows.size();
            } finally {
                if (deferred != null) deferred.rebindCurrentPass();
            }
        }
        final ObjectArrayList<Group> list = segmentGroups(layer);
        if (list == null) return;
        boolean matrixAvailable = true;
        boolean atlasAvailable = true;
        boolean cubeAvailable = true;
        if (deferred != null && anyQueuedInstanced(list)) {
            deferred.rebindCurrentPass();
            matrixAvailable = deferred.hasInstancedVariant(Instancing.TEMPLATE);
            atlasAvailable = deferred.hasInstancedVariant(Instancing.TEMPLATE_ATLAS);
            cubeAvailable = deferred.hasInstancedVariant(Instancing.CUBE);
        }
        final int need = drawUninstanced(list, matrixAvailable, atlasAvailable, cubeAvailable);
        restoreMV();
        if ((need & NEED_MATRIX) != 0) {
            boolean bound = true;
            if (deferred != null) {
                deferred.bindInstancedVariant(Instancing.TEMPLATE);
            } else {
                final TesrShaderPrograms.Entry layerShader = list.get(0).shaderEntry;
                bound = layerShader == null || TesrShaderPrograms.bindInstanced(layerShader);
            }
            if (bound) {
                drawMatrixVariant(list, cubeAvailable, NEED_MATRIX);
            } else {
                drawMatrixCpu(list, cubeAvailable);
                restoreMV();
            }
        }
        if ((need & NEED_ATLAS) != 0) {
            if (deferred != null) deferred.bindInstancedVariant(Instancing.TEMPLATE_ATLAS);
            drawMatrixVariant(list, cubeAvailable, NEED_ATLAS);
        }
        if ((need & NEED_CUBE) != 0) {
            drawCubeVariant(list, cubeAvailable);
        }
        if (need != 0 && deferred != null) {
            deferred.rebindCurrentPass();
        }
        for (int i = 0, n = list.size(); i < n; i++) list.get(i).finishModelInputHints();
    }

    private static final int NEED_MATRIX = 1;
    private static final int NEED_CUBE = 2;
    private static final int NEED_ATLAS = 4;

    private boolean live(Group g) {
        return g.frameMark == frameMark && (g.templateColumns.hasInstances() || g.cubeColumns.hasInstances());
    }

    private static boolean queuedInstanced(Group g) {
        return !g.templateColumns.runs.isEmpty() || !g.cubeColumns.runs.isEmpty();
    }

    private boolean anyQueuedInstanced(ObjectArrayList<Group> list) {
        for (int i = 0, n = list.size(); i < n; i++) {
            final Group group = list.get(i);
            if (live(group) && queuedInstanced(group)) return true;
        }
        return false;
    }

    private static int templateKind(InstanceColumns columns) {
        return columns.anyAtlasSlot ? NEED_ATLAS : NEED_MATRIX;
    }

    private int drawUninstanced(ObjectArrayList<Group> list, boolean matrixAvailable, boolean atlasAvailable, boolean cubeAvailable) {
        final int available = (matrixAvailable ? NEED_MATRIX : 0) | (atlasAvailable ? NEED_ATLAS : 0);
        int need = 0;
        for (int i = 0, n = list.size(); i < n; i++) {
            final Group group = list.get(i);
            if (!live(group)) continue;
            if (!queuedInstanced(group)) {
                drawRetained(group);
                continue;
            }
            if (group.templateColumns.hasInstances()) {
                final int kind = templateKind(group.templateColumns);
                if ((available & kind) != 0) need |= kind;
                else drawInstancesCpu(group, group.templateColumns);
            }
            if (group.cubeColumns.hasInstances()) {
                if (cubeAvailable || group.gpuCubeData) {
                    need |= NEED_CUBE;
                } else {
                    final int kind = templateKind(group.cubeColumns);
                    if ((available & kind) != 0) need |= kind;
                    else drawInstancesCpu(group, group.cubeColumns);
                }
            }
        }
        return need;
    }

    private void drawMatrixVariant(ObjectArrayList<Group> list, boolean cubeAvailable, int kind) {
        for (int i = 0, n = list.size(); i < n; i++) {
            final Group group = list.get(i);
            if (!live(group) || !queuedInstanced(group)) continue;
            if (group.templateColumns.hasInstances() && templateKind(group.templateColumns) == kind) {
                final boolean fixedFunction = deferred == null && GLSMPrograms.getActiveProgram() == 0;
                drawTemplateRuns(group, group.templateColumns, group.material.special().isGlint() && fixedFunction, group.material == EntityMaterials.ITEM_GLINT);
            }
            if (!cubeAvailable && !group.gpuCubeData && group.cubeColumns.hasInstances()
                && templateKind(group.cubeColumns) == kind) {
                drawTemplateRuns(group, group.cubeColumns, group.material.special().isGlint() && deferred == null, false);
            }
        }
        restoreTexMatrix();
    }

    private void drawMatrixCpu(ObjectArrayList<Group> list, boolean cubeAvailable) {
        for (int i = 0, n = list.size(); i < n; i++) {
            final Group group = list.get(i);
            if (!live(group) || !queuedInstanced(group)) continue;
            if (group.templateColumns.hasInstances() && !group.templateColumns.anyAtlasSlot) drawInstancesCpu(group, group.templateColumns);
            if (!cubeAvailable && !group.gpuCubeData && group.cubeColumns.hasInstances()
                && !group.cubeColumns.anyAtlasSlot) drawInstancesCpu(group, group.cubeColumns);
        }
    }

    private void drawCubeVariant(ObjectArrayList<Group> list, boolean cubeAvailable) {
        for (int i = 0, n = list.size(); i < n; i++) {
            final Group group = list.get(i);
            if (!live(group) || !queuedInstanced(group) || !group.cubeColumns.hasInstances()
                || (!cubeAvailable && !group.gpuCubeData)) continue;
            instanced.selectGpuCubePath(group.gpuCubeData);
            if (deferred != null) deferred.bindInstancedVariant(instanced.cubeInstancing());
            drawCubeInstances(group);
        }
        restoreTexMatrix();
    }

    private boolean drawsInstanced(Group group) {
        return group.streamPath && canInstance(group);
    }

    private boolean streamsInstanced(TesrMaterial material) {
        return material.isStream() && instancedActive && instancedShaderReady(TesrShaderPrograms.entryFor(material));
    }

    private boolean canInstance(Group group) {
        return instancedActive && instancedShaderReady(group.shaderEntry);
    }

    private boolean instancedShaderReady(TesrShaderPrograms.Entry entry) {
        return entry == null || deferred != null || TesrShaderPrograms.instancedAvailable(entry);
    }

    private void drawRetained(Group group) {
        source.applyIdsAndRebind(group.state.entity, group.state.block, group.state.item, group.state.glint);
        AngelicaBufferSource.setEntityOverlay(group.entityColor, group.state.overlayUv);
        if (peelReplaying) {
            draw(group);
            return;
        }
        final InstanceColumns cols = group.templateColumns;
        final Snapshot snapshot = group.snapshot;
        boolean instanceChanged = false;
        if (group.builtCount < 0 || !group.mesh.isUploaded()) {
            rebake(group, hashSum(group));
        } else if (group.dirty || group.builtCount != cols.size) {
            final long sum = hashSum(group);
            final boolean sameShape = snapshot.sameTemplates(cols);
            final boolean reorderedOnly = sameShape && sum == snapshot.hashSum && group.material.transparency() != TesrMaterial.Transparency.TRANSLUCENT;
            if (reorderedOnly) {
                snapshot.copyFrom(cols, group.instTexMatrices, sum);
            } else {
                instanceChanged = sameShape && sum != snapshot.hashSum;
                rebake(group, sum);
            }
        }
        draw(group);
        if (instanceChanged && !group.stream && !group.streamPath && rebakesTooOften(group) && withinTemplateBudget(cols.templates)) {
            final DepthEqualSet set = activeDepthEqualSet(group);
            if (set != null) {
                if (set.streamMembers == 0 && allCanInstance(set)) {
                    if (peelRecording) deferredSwitches.add(set);
                    else switchSetNextFrame(set, true);
                }
            } else if (canInstance(group) || group.opaque && templatesMatchLayerDrawMode(group)) {
                if (peelRecording) deferredPromotions.add(group);
                else promote(group);
            }
        }
    }

    private boolean withinTemplateBudget(ObjectArrayList<TemplateBuffer> templates) {
        final TemplateBuffer[] seen = budgetSeen;
        int distinct = 0;
        boolean within = true;
        outer:
        for (int i = 0, n = templates.size(); i < n; i++) {
            final TemplateBuffer template = templates.get(i);
            for (int j = 0; j < distinct; j++) {
                if (seen[j] == template) continue outer;
            }
            if (distinct == PROMOTE_MAX_TEMPLATES) {
                within = false;
                break;
            }
            seen[distinct++] = template;
        }
        Arrays.fill(seen, 0, distinct, null);
        return within;
    }

    private static boolean templatesMatchLayerDrawMode(Group group) {
        final ObjectArrayList<TemplateBuffer> templates = group.templateColumns.templates;
        final int drawMode = group.layer.getDrawMode();
        for (int i = 0, n = templates.size(); i < n; i++) {
            if (templates.get(i).drawMode != drawMode) return false;
        }
        return true;
    }

    private boolean rebakesTooOften(Group group) {
        if (group.promoteWindowRebakes == 0 || nowMs - group.promoteWindowStartMs > PROMOTE_WINDOW_MS) {
            group.promoteWindowStartMs = nowMs;
            group.promoteWindowRebakes = 1;
            return false;
        }
        return ++group.promoteWindowRebakes >= PROMOTE_AFTER_REBAKES;
    }

    void setPeelReplay(boolean recording, boolean replaying) {
        if (peelRecording != recording || peelReplaying != replaying) ModelDrawInputs.invalidateCurrent();
        peelRecording = recording;
        peelReplaying = replaying;
        // Promoting deletes the mesh the peel replays draw, so promotions wait until the peel ends
        if (recording || replaying) return;
        for (int i = 0, n = deferredPromotions.size(); i < n; i++) promote(deferredPromotions.get(i));
        for (int i = 0, n = deferredSwitches.size(); i < n; i++) switchSetNextFrame(deferredSwitches.get(i), true);
        deferredPromotions.clear();
        deferredSwitches.clear();
    }

    private boolean replays(TexRun run) {
        return peelReplaying && run.uploadPass == frameMark
            && instanced.canRedraw(run.uploadGpu, run.uploadRingEpoch, run.uploadBuffer);
    }

    private boolean replaysCubes(TexRun run) {
        return run.uploadGpu == instanced.usesGpuCubes() && replays(run);
    }

    private void drawTemplateRuns(Group group, InstanceColumns cols, boolean combineGlint, boolean itemStencil) {
        for (int r = 0, n = cols.runs.size(); r < n; r++) {
            final TexRun run = cols.runs.get(r);
            applyTexMatrix(run);
            final boolean combined = combineGlint && r + 1 < n && combineRuns(cols, run, cols.runs.get(r + 1));
            if (itemStencil) {
                GLSMAttribStack.glPushAttrib(GL11.GL_STENCIL_BUFFER_BIT);
                GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
                GLSMDepthStencilAlpha.glStencilMask(1);
                GLSMDepthStencilAlpha.glClearStencil(0);
                GLSMFramebuffer.glClear(GL11.GL_STENCIL_BUFFER_BIT);
                GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_EQUAL, 0, 1);
                GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_INCR);
            }
            try {
                if (canRedrawTemplates(run)) {
                    instancedDraws += instanced.redrawTemplates(run.sourceRun, run.color);
                    redrawnInstances += run.parts;
                } else if (replays(run)) {
                    instancedDraws += instanced.replayTemplates(run);
                    redrawnInstances += run.parts;
                } else {
                    final boolean record = run.glintBase || peelRecording;
                    final int draws = instanced.drawTemplates(cols, run, nowMs, record);
                    instancedDraws += draws;
                    group.recordTemplateDraws(draws);
                    if (record) recordUpload(run);
                }
                instancedInstances += run.parts;
            } finally {
                if (itemStencil) GLSMAttribStack.glPopAttrib();
                if (combined) CombinedGlint.end();
            }
            if (combined) r++;
        }
    }

    private void drawCubeInstances(Group group) {
        final InstanceColumns cols = group.cubeColumns;
        if (instanced.usesGpuCubes()) {
            if (group.material.special().isGlint() && deferred == null) {
                for (int index = 0; index < cols.runs.size(); index++) {
                    final TexRun run = cols.runs.get(index);
                    applyTexMatrix(run);
                    final boolean combined = index + 1 < cols.runs.size() && combineRuns(cols, run, cols.runs.get(index + 1));
                    try {
                        drawPreparedCubeRuns(cols, index, index + 1);
                    } finally {
                        if (combined) CombinedGlint.end();
                    }
                    if (combined) index++;
                }
            } else {
                drawPreparedCubeRuns(cols, 0, cols.runs.size());
            }
            return;
        }
        for (int r = 0, n = cols.runs.size(); r < n; r++) {
            final TexRun run = cols.runs.get(r);
            applyTexMatrix(run);
            final boolean combined = group.material.special().isGlint() && deferred == null && r + 1 < n && combineRuns(cols, run, cols.runs.get(r + 1));
            try {
                if (!instanced.usesGpuCubes() && canRedrawCubes(run)) {
                    instanced.redrawCubes(run.sourceRun.uploadOffset, run.instances, run.color);
                    redrawnInstances += run.instances;
                } else if (replaysCubes(run)) {
                    instanced.replayCubes(run.uploadOffset, run.instances, run.uploadGpu);
                    redrawnInstances += run.instances;
                } else {
                    run.uploadOffset = instanced.drawCubes(cols, run);
                    if (run.glintBase || peelRecording) recordCubeUpload(run);
                }
                instancedDraws++;
                cubeInstances += run.instances;
            } finally {
                if (combined) CombinedGlint.end();
            }
            if (combined) r++;
        }
    }

    private void drawPreparedCubeRuns(InstanceColumns columns, int firstRun, int endRun) {
        instanced.beginCubePreparation(columns, firstRun, endRun, frameMark, peelReplaying);
        TexRun applied = null;
        while (instanced.prepareCubeBatch()) {
            try {
                for (int index = 0; index < instanced.preparedCubeDraws(); index++) {
                    final GpuCubeSlices.Slice slice = instanced.preparedCubeDraw(index);
                    if (applied != slice.run) {
                        applyTexMatrix(slice.run);
                        applied = slice.run;
                    }
                    instanced.drawPreparedCubes(slice);
                    instancedDraws++;
                    cubeInstances += slice.cubes;
                    if (slice.replayed) redrawnInstances += slice.cubes;
                }
            } finally {
                instanced.finishCubeBatch();
            }
        }
    }

    private boolean canRedraw(TexRun run) {
        final TexRun base = run.sourceRun;
        return base != null && !base.uploadGpu && base.uploadPass == frameMark && base.parts == run.parts
            && base.instances == run.instances && instanced.canRedraw(base.uploadRingEpoch, base.uploadBuffer);
    }

    private boolean canRedrawTemplates(TexRun run) {
        return canRedraw(run) && (run.sourceRun.uploadKind == Instancing.TEMPLATE
            || run.sourceRun.uploadKind == Instancing.TEMPLATE_ATLAS);
    }

    private boolean canRedrawCubes(TexRun run) {
        return canRedraw(run) && run.sourceRun.uploadKind == Instancing.CUBE;
    }

    private void recordUpload(TexRun run) {
        run.uploadGpu = false;
        run.uploadPass = frameMark;
        run.uploadRingEpoch = instanced.ringEpoch();
        run.uploadBuffer = instanced.ringBuffer();
    }

    private void recordCubeUpload(TexRun run) {
        run.uploadKind = instanced.cubeInstancing();
        run.uploadGpu = instanced.usesGpuCubes();
        run.uploadPass = frameMark;
        run.uploadRingEpoch = instanced.cubeEpoch();
        run.uploadBuffer = instanced.cubeBuffer();
    }

    private static boolean combineRuns(InstanceColumns cols, TexRun first, TexRun second) {
        return matchingGlintGeometry(cols, first, second) && CombinedGlint.begin(second.identity ? IDENTITY : second.matrix);
    }

    static boolean matchingGlintGeometry(InstanceColumns cols, TexRun first, TexRun second) {
        return second.reusedFrom == first && first.parts == second.parts && first.instances == second.instances;
    }

    private void applyTexMatrix(TexRun run) {
        if (run.identity && !texApplied) return;
        if (!texApplied) {
            texApplied = true;
            savedTexMatrix.set(GLStateManager.getTextures().getTextureUnitMatrix(0));
        }
        GLSMMatrices.setTextureMatrix(0, run.identity ? IDENTITY : run.matrix);
        if (!run.identity) texMatrixRuns++;
    }

    private void restoreTexMatrix() {
        if (!texApplied) return;
        texApplied = false;
        GLSMMatrices.setTextureMatrix(0, savedTexMatrix);
    }

    private static final Matrix4f IDENTITY = new Matrix4f();

    static int entityFromInfo(long info) {
        return InstancedAttribs.unpackId(info, 0);
    }

    static int blockEntityFromInfo(long info) {
        return InstancedAttribs.unpackId(info, 16);
    }

    static int itemFromInfo(long info) {
        return InstancedAttribs.unpackId(info, 32);
    }

    private void drawInstancesCpu(Group group, InstanceColumns cols) {
        saveMV();
        GLSMMatrices.setModelViewMatrix(IDENTITY);
        final VertexFormat format = group.layer.getVertexFormat();
        for (int r = 0, rn = cols.runs.size(); r < rn; r++) {
            final TexRun head = cols.runs.get(r);
            final Matrix4f texMatrix = head.identity ? null : head.matrix;
            final InstanceColumns data = head.source != null ? head.source : cols;
            final ObjectArrayList<TemplateBuffer> templates = data.templates;
            for (TexRun seg = head; seg != null; seg = seg.next) {
                final int runEnd = seg.end;
                int sub = seg.start;
                while (sub < runEnd) {
                    final long info = data.infos.getLong(sub);
                    final int overlay = data.overlays.getInt(sub);
                    int subEnd = sub;
                    while (subEnd < runEnd && data.infos.getLong(subEnd) == info && data.overlays.getInt(subEnd) == overlay) {
                        subEnd++;
                    }
                    source.applyIdsAndRebind(entityFromInfo(info), blockEntityFromInfo(info), itemFromInfo(info), GlintMode.fromEntityInfo(info));
                    AngelicaBufferSource.setEntityOverlay(overlay, CapturedRenderingState.overlayUv(info));
                    final SoftwareVertexTransforms transforms = TesrBatchRenderer.INSTANCE.softwareTransforms(format);
                    int start = sub;
                    while (start < subEnd) {
                        final int drawMode = templates.get(start).drawMode;
                        int end = start;
                        int totalVerts = 0;
                        int tiles = 0;
                        while (end < subEnd && templates.get(end).drawMode == drawMode) {
                            final int vertices = templates.get(end).vertexCount;
                            totalVerts += vertices;
                            tiles += (vertices + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
                            end++;
                        }
                        if (prefersSoftwareCompute(transforms, templates, start, end, totalVerts, tiles)) {
                            transforms.begin(totalVerts, end - start);
                            for (int i = start; i < end; i++) {
                                scratchMat.set(data.matrices, i * 16);
                                final int color = head.source != null ? head.color : data.colors.getInt(i);
                                final EntityTextureAtlas.Slot slot = data.atlasSlot(head, i);
                                TesrBatchRenderer.addSoftwareTemplate(transforms, templates.get(i), softwareSources.getInt(i - start), scratchMat, color,
                                    data.lights.getInt(i), slot != null ? slot.uvMatrix : texMatrix);
                            }
                            transforms.prepare();
                            fallbackMesh.borrowGpu(format, drawMode, transforms.bufferId(), transforms.outputOffset(), totalVerts);
                        } else {
                            fallbackScratch = MeshBuffer.ensureCapacity(fallbackScratch, format.getVertexSize() * totalVerts, false);
                            fallbackView.bind(fallbackScratch);
                            fallbackScratch.clear();
                            int written = 0;
                            for (int i = start; i < end; i++) {
                                scratchMat.set(data.matrices, i * 16);
                                final int color = head.source != null ? head.color : data.colors.getInt(i);
                                final EntityTextureAtlas.Slot slot = data.atlasSlot(head, i);
                                written = VertexTransform.writeInstance(fallbackView, written, format, templates.get(i), scratchMat,
                                    scratchVec, color, data.lights.getInt(i), slot != null ? slot.uvMatrix : texMatrix);
                            }
                            fallbackScratch.position(written);
                            fallbackScratch.flip();
                            fallbackMesh.upload(format, drawMode, fallbackScratch, totalVerts);
                        }
                        fallbackMesh.render();
                        streamedInstances += end - start;
                        start = end;
                    }
                    sub = subEnd;
                }
            }
        }
    }

    private boolean prefersSoftwareCompute(SoftwareVertexTransforms transforms, ObjectArrayList<TemplateBuffer> templates,
                                            int start, int end, int vertices, int tiles) {
        if (transforms == null || !transforms.prefersCompute(vertices, end - start, 0, tiles)) return false;
        softwareSources.clear();
        int dynamicVertices = 0;
        for (int i = start; i < end; i++) {
            final TemplateBuffer template = templates.get(i);
            final int handle = template.softwareSource(transforms);
            softwareSources.add(handle);
            if (handle == 0) dynamicVertices += template.vertexCount;
        }
        return transforms.prefersCompute(vertices, end - start, dynamicVertices, tiles);
    }

    private void promote(Group group) {
        ModelDrawInputs.invalidateCurrent();
        group.streamPath = true;
        if (!group.stream) streamPromotions++;
        if (group.probe == null) group.probe = new Probe();
        clearPromotionTracking(group);
        group.probe.lastMs = nowMs;
        group.clearInstances();
        group.mesh.delete();
        group.meshBytes = 0;
    }

    int streamingGroupCount() {
        int count = 0;
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            final var listSize = list.size();
            final Object[] listArray = list.elements();
            for (int i = 0; i < listSize; i++) {
                if (((Group) listArray[i]).streamPath) count++;
            }
        }
        return count;
    }

    static final class InstanceColumns {
        final ObjectArrayList<TemplateBuffer> templates = new ObjectArrayList<>();
        final ObjectArrayList<CubeParams[]> cubes = new ObjectArrayList<>();
        final ObjectArrayList<EntityTextureAtlas.Slot> atlasSlots = new ObjectArrayList<>();
        boolean anyAtlasSlot;
        final FloatArrayList scales = new FloatArrayList();
        final IntArrayList lights = new IntArrayList();
        final IntArrayList colors = new IntArrayList();
        final IntArrayList overlays = new IntArrayList();
        final LongArrayList infos = new LongArrayList();
        final ObjectArrayList<TexRun> runs = new ObjectArrayList<>();
        float[] matrices = new float[16 * 64];
        PackedInstanceRecords packed;
        CompactCubeRecords compact;
        final ObjectArrayList<GpuCubeGeometry> geometryEntries = new ObjectArrayList<>();
        int size;
        int referencedParts;
        long version;

        boolean hasInstances() {
            return size > 0 || referencedParts > 0;
        }

        private void reserveMatrices(int count) {
            final int need = (size + count) * 16;
            if (need > matrices.length) matrices = Arrays.copyOf(matrices, Math.max(need, matrices.length << 1));
        }

        void add(TemplateBuffer templateOrNull, Matrix4fc mv, int light, int color, int overlay, long info) {
            prepareColumns(1);
            reserveMatrices(1);
            mv.get(matrices, size * 16);
            if (templateOrNull != null) {
                if (templates.size() != size) templates.size(size);
                templates.add(templateOrNull);
            }
            lights.add(light);
            colors.add(color);
            overlays.add(overlay);
            infos.add(info);
            size++;
        }

        void addPackedTemplate(TemplateBuffer template, Matrix4fc mv, int light, int color, int overlay, long info) {
            addPackedTemplate(template, mv, light, color, overlay, info, null);
        }

        void addPackedTemplate(TemplateBuffer template, Matrix4fc mv, int light, int color, int overlay, long info,
                               EntityTextureAtlas.Slot slot) {
            if (packed == null) packed = new PackedInstanceRecords();
            packed.addTemplate(size, mv, light, color, overlay, info, slot);
            templates.add(template);
            addAtlasSlot(slot);
            size++;
        }

        void addTemplate(TemplateBuffer template, Matrix4fc mv, int light, int color, int overlay, long info,
                         EntityTextureAtlas.Slot slot) {
            addAtlasSlot(slot);
            add(template, mv, light, color, overlay, info);
        }

        private void addAtlasSlot(EntityTextureAtlas.Slot slot) {
            if (atlasSlots.size() != size) atlasSlots.size(size);
            atlasSlots.add(slot);
            anyAtlasSlot |= slot != null;
        }

        void addPackedCubes(CubeParams[] cubeParams, float scale, Matrix4fc mv, int light, int color,
                            int overlay, long info, EntityTextureAtlas.Slot atlasSlot) {
            if (packed == null) packed = new PackedInstanceRecords();
            packed.addCubes(size, cubeParams, scale, mv, light, color, overlay, info, atlasSlot);
            cubes.add(cubeParams);
            anyAtlasSlot |= atlasSlot != null;
            size++;
        }

        void addCompactCubes(CubeParams[] cubeParams, float scale, Matrix4fc mv, int light, int color,
                             int overlay, long info, EntityTextureAtlas.Slot atlasSlot,
                             GpuCubeGeometry geometry, GpuCubeInstances backend) {
            if (compact == null) compact = new CompactCubeRecords();
            final EntityTextureAtlas.Slot region = atlasSlot != null ? atlasSlot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
            final int descriptor = geometry != null ? geometry.descriptor(backend, atlasSlot)
                : backend.register(cubeParams, atlasSlot, region.u, region.v, region.w, region.h);
            compact.add(size, descriptor, mv, scale, light, color, overlay, info);
            cubes.add(cubeParams);
            atlasSlots.size(size);
            atlasSlots.add(atlasSlot);
            anyAtlasSlot |= atlasSlot != null;
            size++;
        }

        void addLocalCubes(CubeParams[] cubeParams, float scale, ModelPoseBatch poses, int node,
                           int light, int color, int overlay, long info, EntityTextureAtlas.Slot atlasSlot,
                           GpuCubeGeometry geometry, GpuCubeInstances backend) {
            if (compact == null) compact = new CompactCubeRecords();
            final EntityTextureAtlas.Slot region = atlasSlot != null ? atlasSlot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
            final int descriptor = geometry != null ? geometry.descriptor(backend, atlasSlot)
                : backend.register(cubeParams, atlasSlot, region.u, region.v, region.w, region.h);
            compact.addLocal(size, descriptor, poses, node, scale, light, color, overlay, info);
            cubes.add(cubeParams);
            atlasSlots.size(size);
            atlasSlots.add(atlasSlot);
            anyAtlasSlot |= atlasSlot != null;
            size++;
        }

        GpuCubeGeometry geometry(int part) {
            return part < geometryEntries.size() ? geometryEntries.get(part) : null;
        }

        private void prepareColumns(int count) {
            if (compact != null) compact.markColumns(size, count);
            if (packed != null) packed.markColumns(size, count);
            if (compact == null && packed == null) return;
            if (lights.size() == size) return;
            lights.size(size);
            colors.size(size);
            overlays.size(size);
            infos.size(size);
        }

        void writeTemplate(long ptr, int part, boolean overrideColor, int color) {
            if (!overrideColor && packed != null && packed.contains(part)) {
                packed.copyTemplateHead(ptr, part);
                return;
            }
            InstancedAttribs.writeHead(ptr, matrices, part * 16,
                overrideColor ? color : colors.getInt(part), overlays.getInt(part), infos.getLong(part));
            InstancedAttribs.writeLightmap(ptr + InstancedAttribs.OFFSET_LIGHTMAP, lights.getInt(part));
        }

        void writeTemplateAtlas(long pointer, int part, boolean overrideColor, int color) {
            writeTemplate(pointer, part, overrideColor, color);
            final EntityTextureAtlas.Slot slot = overrideColor ? null : atlasSlot(part);
            final EntityTextureAtlas.Slot region = slot == null ? EntityTextureAtlas.Slot.WHOLE_TEXTURE : slot;
            TemplateAtlasInstancedAttribs.writeRect(pointer, region.u, region.v, region.w, region.h);
        }

        long writeCubeRange(long ptr, int first, int end, boolean overrideColor, int color) {
            for (int i = first; i < end;) {
                if (!overrideColor && compact != null && compact.contains(i)) {
                    ptr = compact.writeCubes(ptr, i, cubes.get(i), atlasSlot(i));
                    i++;
                    continue;
                }
                if (!overrideColor && packed != null && packed.contains(i)) {
                    final int next = packed.contiguousEnd(i, end);
                    ptr += packed.copyTo(ptr, i, next);
                    i = next;
                    continue;
                }
                final int off = i * 16;
                final float scale = scales.getFloat(i);
                final int partColor = overrideColor ? color : colors.getInt(i);
                final int light = lights.getInt(i);
                final int overlay = overlays.getInt(i);
                final long info = infos.getLong(i);
                final EntityTextureAtlas.Slot slot = overrideColor ? null : atlasSlot(i);
                final EntityTextureAtlas.Slot region = slot != null ? slot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
                for (CubeParams cube : cubes.get(i)) {
                    cube.writeRows(ptr, matrices, off, scale);
                    InstancedAttribs.writeTail(ptr, partColor, overlay, info);
                    InstancedAttribs.writeLightmap(ptr + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, light);
                    cube.writeTexture(ptr, region.u, region.v, region.w, region.h);
                    ptr += CubeInstancedAttribs.STRIDE;
                }
                i++;
            }
            return ptr;
        }

        EntityTextureAtlas.Slot atlasSlot(int i) {
            return anyAtlasSlot ? atlasSlots.get(i) : null;
        }

        EntityTextureAtlas.Slot atlasSlot(TexRun run, int i) {
            return run.source != null ? null : atlasSlot(i);
        }

        Matrix4f pose(int i, Matrix4f dest) {
            return dest.set(matrices, i * 16);
        }

        void addCubes(TemplateBuffer templateOrNull, CubeParams[] cubeParams, float scale, Matrix4fc mv, int light, int color, int overlay, long info, EntityTextureAtlas.Slot atlasSlot) {
            addCubes(templateOrNull, cubeParams, scale, mv, light, color, overlay, info, atlasSlot, null);
        }

        void addCubes(TemplateBuffer templateOrNull, CubeParams[] cubeParams, float scale, Matrix4fc mv, int light,
                      int color, int overlay, long info, EntityTextureAtlas.Slot atlasSlot, GpuCubeGeometry geometry) {
            geometryEntries.size(size);
            geometryEntries.add(geometry);
            cubes.add(cubeParams);
            if (packed != null || compact != null) {
                atlasSlots.size(size);
                scales.size(size);
            }
            atlasSlots.add(atlasSlot);
            anyAtlasSlot |= atlasSlot != null;
            scales.add(scale);
            add(templateOrNull, mv, light, color, overlay, info);
        }

        void appendRange(InstanceColumns src, int start, int end, int light, int color, int overlay) {
            final int n = end - start;
            prepareColumns(n);
            reserveMatrices(n);
            System.arraycopy(src.matrices, start * 16, matrices, size * 16, n * 16);
            if (src.templates.size() == src.size) {
                if (templates.size() != size) templates.size(size);
                final Object[] srcTemplatesArray = src.templates.elements();
                for (int i = start; i < end; i++) templates.add((TemplateBuffer) srcTemplatesArray[i]);
            }
            if (src.cubes.size() == src.size) {
                final Object[] srcCubesArray = src.cubes.elements();
                for (int i = start; i < end; i++) cubes.add((CubeParams[]) srcCubesArray[i]);
                atlasSlots.size(size + n);
                scales.size(size);
                scales.addElements(scales.size(), src.scales.elements(), start, n);
            }
            fill(lights, n, light);
            fill(colors, n, color);
            fill(overlays, n, overlay);
            infos.size(infos.size() + n);
            size += n;
        }

        void appendReplayRange(InstanceColumns src, int start, int end, Matrix4fc transform, EntityTextureAtlas.Slot atlasSlot) {
            appendReplayRange(src, start, end, transform, atlasSlot, !src.cubes.isEmpty());
        }

        void appendReplayRange(InstanceColumns src, int start, int end, Matrix4fc transform,
                               EntityTextureAtlas.Slot atlasSlot, boolean copyCubes) {
            final int n = end - start;
            prepareColumns(n);
            reserveMatrices(n);
            // Modelview matrices are affine, so only the 3x4 upper part needs multiplying.
            // Also, JOML would copy each matrix into a Matrix4f and back out, so this is faster to do by hand
            final float t00 = transform.m00(), t01 = transform.m01(), t02 = transform.m02();
            final float t10 = transform.m10(), t11 = transform.m11(), t12 = transform.m12();
            final float t20 = transform.m20(), t21 = transform.m21(), t22 = transform.m22();
            final float t30 = transform.m30(), t31 = transform.m31(), t32 = transform.m32();
            final float[] s = src.matrices;
            final float[] d = matrices;
            for (int in = start * 16, out = size * 16, stop = end * 16; in < stop; in += 16, out += 16) {
                for (int c = 0; c < 12; c += 4) {
                    final float x = s[in + c], y = s[in + c + 1], z = s[in + c + 2];
                    d[out + c] = t00 * x + t10 * y + t20 * z;
                    d[out + c + 1] = t01 * x + t11 * y + t21 * z;
                    d[out + c + 2] = t02 * x + t12 * y + t22 * z;
                    d[out + c + 3] = 0.0f;
                }
                final float x = s[in + 12], y = s[in + 13], z = s[in + 14];
                d[out + 12] = t00 * x + t10 * y + t20 * z + t30;
                d[out + 13] = t01 * x + t11 * y + t21 * z + t31;
                d[out + 14] = t02 * x + t12 * y + t22 * z + t32;
                d[out + 15] = 1.0f;
            }
            if (templates.size() != size) templates.size(size);
            appendObjects(templates, src.templates, start, n);
            lights.addElements(lights.size(), src.lights.elements(), start, n);
            colors.addElements(colors.size(), src.colors.elements(), start, n);
            overlays.addElements(overlays.size(), src.overlays.elements(), start, n);
            infos.addElements(infos.size(), src.infos.elements(), start, n);
            if (copyCubes) {
                appendObjects(cubes, src.cubes, start, n);
                geometryEntries.size(size);
                for (int i = start; i < end; i++) geometryEntries.add(src.geometry(i));
                scales.size(size);
                scales.addElements(scales.size(), src.scales.elements(), start, n);
            }
            atlasSlots.size(size + n);
            Arrays.fill(atlasSlots.elements(), size, size + n, atlasSlot);
            anyAtlasSlot |= atlasSlot != null;
            size += n;
        }

        private static <T> void appendObjects(ObjectArrayList<T> dst, ObjectArrayList<T> src, int start, int count) {
            dst.addElements(dst.size(), src.elements(), start, count);
        }

        private static void fill(IntArrayList list, int n, int value) {
            final int from = list.size();
            list.size(from + n);
            Arrays.fill(list.elements(), from, from + n, value);
        }

        void clear() {
            version++;
            templates.clear();
            cubes.clear();
            atlasSlots.clear();
            anyAtlasSlot = false;
            geometryEntries.clear();
            scales.clear();
            lights.clear();
            colors.clear();
            overlays.clear();
            infos.clear();
            runs.clear();
            size = 0;
            referencedParts = 0;
            if (packed != null) packed.clear();
            if (compact != null) compact.clear();
        }
    }

    int groupCount() {
        int count = 0;
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            count += list.size();
        }
        return count;
    }

    static final class Group {
        final RenderLayer layer;
        final TesrMaterial material;
        final int blockEntityId;
        final boolean opaque;
        final boolean stream;
        final boolean mergeRuns;
        final boolean couplable;
        final boolean costSelectable;
        long coupledScope;
        Class<?> renderableClass;
        int rebakesWindow;
        final Anchor anchor = new Anchor();
        boolean anchored;
        long frameMark = -1;
        long passMark = -1;
        long lastUsedMs;
        final int entityColor;
        final int itemId;
        final DrawStateKey state;

        final InstanceColumns templateColumns = new InstanceColumns();
        final InstanceColumns cubeColumns = new InstanceColumns();
        final ObjectArrayList<Matrix4f> instTexMatrices = new ObjectArrayList<>();
        private final ObjectArrayList<Matrix4f> texMatrixPool = new ObjectArrayList<>();
        private int texMatrixPoolUsed;
        private final ObjectArrayList<TexRun> runPool = new ObjectArrayList<>();
        private int runPoolUsed;
        final Snapshot snapshot = new Snapshot();
        boolean dirty;
        boolean gpuCubeData;
        private int checkedTemplateInputs, availableTemplateInputs;
        private ReferenceOpenHashSet<TemplateBuffer> modelInputMeshes;
        private TemplateBuffer lastModelInput;
        private int previousModelMeshes, previousModelRuns, previousTemplateDrawMeshes;
        private int templateDrawMeshes;
        private boolean keptMultiCubes;
        DepthEqualSet depthEqualSet;
        final TesrShaderPrograms.Entry shaderEntry;
        final boolean packedStream;

        int builtCount = -1;
        int builtVertexCount;
        boolean streamPath;
        long promoteWindowStartMs;
        int promoteWindowRebakes;
        boolean queuedThisFrame;
        Probe probe;
        final MeshBuffer mesh = new MeshBuffer();
        ByteBuffer scratch;
        final NumericBuffer scratchView = NumericKernels.buffer();
        int meshBytes;

        void addTexMatrix(Matrix4f src) {
            if (src == null) {
                instTexMatrices.add(null);
                return;
            }
            if (texMatrixPoolUsed == texMatrixPool.size()) {
                texMatrixPool.add(new Matrix4f());
            }
            instTexMatrices.add(texMatrixPool.get(texMatrixPoolUsed++).set(src));
        }

        TexRun openOrExtendRun(InstanceColumns cols, Matrix4f texMatrix) {
            return openOrExtendRun(cols, texMatrix, false, false);
        }

        TexRun openOrExtendRun(InstanceColumns cols, Matrix4f texMatrix, boolean stableMatrix, boolean glintBase) {
            final ObjectArrayList<TexRun> list = cols.runs;
            final int part = cols.size;
            final boolean identity = texMatrix == null;
            final int size = list.size();
            if (identity && size != 0) {
                final TexRun tail = list.get(size - 1);
                if (tail.identity && tail.reusedFrom == null && tail.source == null
                    && tail.glintBase == glintBase && tail.last.end == part) return tail;
            }
            int floor = Math.max(0, mergeRuns ? size - MERGE_SCAN : size - 1);
            final Object[] listArray = list.elements();
            for (int i = size - 1; i >= floor; i--) {
                final TexRun head = (TexRun) listArray[i];
                if (head.reusedFrom != null || head.source != null) continue;
                if (head.glintBase != glintBase) {
                    if (opaque) floor = Math.max(0, floor - 1);
                    continue;
                }
                if (head.identity != identity || (!identity && head.matrixSource != texMatrix && !head.matrix.equals(texMatrix))) continue;
                if (head.last.end != part) {
                    final TexRun segment = pooledRun(part);
                    head.last.next = segment;
                    head.last = segment;
                }
                return head;
            }
            final TexRun head = pooledRun(part);
            head.identity = identity;
            if (!identity) head.matrix.set(texMatrix);
            if (stableMatrix) head.matrixSource = texMatrix;
            head.glintBase = glintBase;
            list.add(head);
            return head;
        }

        TexRun referenceRun(InstanceColumns cols, InstanceColumns src, TexRun sourceRun, int color, Matrix4f texMatrix, boolean stableMatrix, int start) {
            final ObjectArrayList<TexRun> list = cols.runs;
            final var listSize = list.size();
            final Object[] listArray = list.elements();
            for (int i = listSize - 1; i >= 0; i--) {
                final TexRun head = (TexRun) listArray[i];
                if (head.source != src || head.reusedFrom != null || head.color != color || head.matrixSource != texMatrix && !head.matrix.equals(texMatrix)) continue;
                if (head.last.end != start) {
                    final TexRun segment = pooledRun(start);
                    head.last.next = segment;
                    head.last = segment;
                }
                if (head.sourceRun != sourceRun) head.sourceRun = null;
                return head;
            }
            final TexRun head = pooledRun(start);
            head.identity = false;
            head.matrix.set(texMatrix);
            head.source = src;
            head.sourceRun = sourceRun;
            head.color = color;
            if (stableMatrix) head.matrixSource = texMatrix;
            list.add(head);
            return head;
        }

        private void replayRange(InstanceColumns cols, TexRun original, int start, int end, int instances, Matrix4f matrix, boolean stableMatrix) {
            TexRun head = null;
            final var colsRunsSize = cols.runs.size();
            final Object[] colsRunsArray = cols.runs.elements();
            for (int i = colsRunsSize - 1; i >= 0; i--) {
                final TexRun candidate = (TexRun) colsRunsArray[i];
                if (candidate.reusedFrom == original && (candidate.matrixSource == matrix || candidate.matrix.equals(matrix))) {
                    head = candidate;
                    break;
                }
            }
            if (head == null) {
                head = pooledRun(start);
                head.matrix.set(matrix);
                head.identity = false;
                head.reusedFrom = original;
                head.source = original.source;
                head.color = original.color;
                if (stableMatrix) head.matrixSource = matrix;
                cols.runs.add(head);
            } else if (head.last.end != start) {
                final TexRun segment = pooledRun(start);
                head.last.next = segment;
                head.last = segment;
            }
            head.sourceRun = original.sourceRun;
            head.last.end = end;
            head.parts += end - start;
            head.instances += instances;
        }

        private TexRun pooledRun(int part) {
            if (runPoolUsed == runPool.size()) {
                runPool.add(new TexRun());
            }
            final TexRun run = runPool.get(runPoolUsed++);
            run.start = part;
            run.end = part;
            run.parts = 0;
            run.instances = 0;
            run.next = null;
            run.reusedFrom = null;
            run.source = null;
            run.matrixSource = null;
            run.glintBase = false;
            run.ordered = !opaque || material.special() != TesrMaterial.SpecialRender.NONE
                || material.isDepthEqual() || material.isNoDepthWrite() || material.shader() != null;
            run.sourceRun = null;
            run.uploadPass = -1;
            run.uploadGpu = false;
            run.uploadKind = Instancing.NONE;
            run.last = run;
            return run;
        }

        void clearInstances() {
            if (modelInputMeshes != null) modelInputMeshes.clear();
            lastModelInput = null;
            templateDrawMeshes = 0;
            keptMultiCubes = false;
            templateColumns.clear();
            cubeColumns.clear();
            instTexMatrices.clear();
            texMatrixPoolUsed = 0;
            runPoolUsed = 0;
        }

        private boolean selectTemplateInput(TemplateBuffer template, int cubes, boolean atlas) {
            if (modelInputMeshes == null) modelInputMeshes = new ReferenceOpenHashSet<>();
            if (lastModelInput != template) {
                modelInputMeshes.add(template);
                lastModelInput = template;
            }
            final int observedMeshes = modelInputMeshes.size();
            final int knownMeshes = previousTemplateDrawMeshes == 0 ? previousModelMeshes
                : Math.min(previousModelMeshes, previousTemplateDrawMeshes);
            final int meshes = knownMeshes + Math.max(0, observedMeshes - previousModelMeshes);
            final int runs = Math.max(previousModelRuns, Math.max(templateColumns.runs.size(), cubeColumns.runs.size()));
            final int stride = atlas ? TemplateAtlasInstancedAttribs.STRIDE : InstancedAttribs.STRIDE;
            final long cubeBytes = gpuCubeData ? GpuCubeLayout.PART_STRIDE + (long) cubes * GpuCubeLayout.REFERENCE_STRIDE
                : (long) cubes * CubeInstancedAttribs.STRIDE;
            final boolean selected = MultiCubeInputPolicy.useTemplate(cubes, stride, cubeBytes, meshes, runs);
            keptMultiCubes |= !selected;
            return selected;
        }

        /** Records actual mesh draws produced by the existing template buckets. */
        void recordTemplateDraws(int draws) {
            templateDrawMeshes = Math.max(templateDrawMeshes, draws);
        }

        /** Keeps primitive cost hints and releases this segment's temporary geometry references. */
        void finishModelInputHints() {
            if (modelInputMeshes == null || modelInputMeshes.isEmpty()) return;
            previousModelMeshes = modelInputMeshes.size();
            previousModelRuns = Math.max(templateColumns.runs.size(), cubeColumns.runs.size());
            if (!keptMultiCubes && templateDrawMeshes > 0) previousTemplateDrawMeshes = templateDrawMeshes;
            previousTemplateDrawMeshes = Math.min(previousTemplateDrawMeshes, previousModelMeshes);
            modelInputMeshes.clear();
            lastModelInput = null;
            templateDrawMeshes = 0;
            keptMultiCubes = false;
        }

        void deletePackedInstances() {
            if (cubeColumns.compact != null) {
                cubeColumns.compact.delete();
                cubeColumns.compact = null;
            }
            if (templateColumns.packed != null) {
                templateColumns.packed.delete();
                templateColumns.packed = null;
            }
            if (cubeColumns.packed != null) {
                cubeColumns.packed.delete();
                cubeColumns.packed = null;
            }
        }

        void clearScratch() {
            scratchView.clear();
            scratch = null;
        }

        Group(RenderLayer layer, TesrMaterial material, int blockEntityId, DrawStateKey state) {
            this.layer = layer;
            this.material = material;
            this.blockEntityId = blockEntityId;
            this.state = state;
            this.itemId = state.item;
            this.entityColor = state.color;
            this.opaque = material.transparency() == TesrMaterial.Transparency.OPAQUE;
            this.costSelectable = opaque && material.special() == TesrMaterial.SpecialRender.NONE
                && !material.isDepthEqual() && !material.isNoDepthWrite() && material.shader() == null
                && RENDER_BACKEND.isOpenGL();
            this.stream = material.isStream();
            this.mergeRuns = material.isDepthEqual() && material.isNoDepthWrite();
            this.streamPath = stream;
            this.couplable = material.isDepthEqual() || !material.isNoDepthWrite();
            this.shaderEntry = TesrShaderPrograms.entryFor(material);
            this.packedStream = stream && shaderEntry == null;
        }
    }

    long retainedBytes() {
        long bytes = shadowRenderer == null ? 0 : shadowRenderer.allocatedBytes();
        if (localPoses != null) bytes += localPoses.allocatedBytes();
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            for (int i = 0, n = list.size(); i < n; i++) {
                final Group group = list.get(i);
                bytes += group.meshBytes;
                if (group.scratch != null) bytes += group.scratch.capacity();
                if (group.templateColumns.packed != null) bytes += group.templateColumns.packed.capacity();
                if (group.cubeColumns.packed != null) bytes += group.cubeColumns.packed.capacity();
                if (group.cubeColumns.compact != null) bytes += group.cubeColumns.compact.capacity();
            }
        }
        return bytes;
    }

    private void rebake(Group group, long hashSum) {
        rebakes++;
        group.rebakesWindow++;
        long tesrRebakeToken = RenderProfiling.beginCpu(Z_TESR_REBAKE);
        try {
            if (tesrRebakeToken != 0) RenderProfiling.detail(tesrRebakeToken, attribution(group));
            rebakeInner(group, hashSum);
        } finally {
            RenderProfiling.endCpu(tesrRebakeToken);
        }
    }

    void collectRebakers(ObjectArrayList<Group> out) {
        for (final ObjectArrayList<Group> list : byLayer.values()) {
            for (int i = 0, n = list.size(); i < n; i++) {
                final Group group = list.get(i);
                if (group.rebakesWindow > 0) out.add(group);
            }
        }
    }

    static String attribution(Group group) {
        final StringBuilder sb = new StringBuilder();
        if (group.renderableClass != null) {
            sb.append(group.renderableClass.getSimpleName());
        } else {
            sb.append("id").append(group.blockEntityId);
        }
        final ResourceLocation tex = group.layer.getTextureId();
        if (tex != null) {
            final String path = tex.getPath();
            sb.append(' ').append(path, path.lastIndexOf('/') + 1, path.length());
        }
        sb.append('/').append(group.material.transparency());
        return sb.toString();
    }

    private void rebakeInner(Group group, long hashSum) {
        final VertexFormat format = group.layer.getVertexFormat();
        final InstanceColumns cols = group.templateColumns;
        int totalVerts = 0;
        int tiles = 0;
        for (int i = 0, n = cols.templates.size(); i < n; i++) {
            final int vertices = cols.templates.get(i).vertexCount;
            totalVerts += vertices;
            tiles += (vertices + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
        }
        final int bytes = format.getVertexSize() * totalVerts;
        final SoftwareVertexTransforms transforms = TesrBatchRenderer.INSTANCE.softwareTransforms(format);
        if (prefersSoftwareCompute(transforms, cols.templates, 0, cols.size, totalVerts, tiles)) {
            transforms.begin(totalVerts, cols.size);
            for (int i = 0, count = cols.size; i < count; i++) {
                scratchMat.set(cols.matrices, i * 16);
                TesrBatchRenderer.addSoftwareTemplate(transforms, cols.templates.get(i), softwareSources.getInt(i), scratchMat,
                    cols.colors.getInt(i), cols.lights.getInt(i), group.instTexMatrices.get(i));
            }
            transforms.prepare();
            group.mesh.copyFromGpu(format, group.layer.getDrawMode(), transforms.bufferId(),
                transforms.outputOffset(), totalVerts);
        } else {
            group.scratch = MeshBuffer.ensureCapacity(group.scratch, bytes, false);
            group.scratchView.bind(group.scratch);
            group.scratch.clear();
            int written = 0;
            for (int i = 0, n = cols.size; i < n; i++) {
                scratchMat.set(cols.matrices, i * 16);
                written = VertexTransform.writeInstance(group.scratchView, written, format, cols.templates.get(i), scratchMat,
                    scratchVec, cols.colors.getInt(i), cols.lights.getInt(i), group.instTexMatrices.get(i));
            }
            group.scratch.position(written);
            group.scratch.flip();
            group.mesh.upload(format, group.layer.getDrawMode(), group.scratch, totalVerts, true);
        }
        group.snapshot.copyFrom(cols, group.instTexMatrices, hashSum);
        group.builtVertexCount = totalVerts;
        group.meshBytes = Math.toIntExact(group.mesh.allocatedBytes());
        group.builtCount = cols.size;
    }

    private void draw(Group group) {
        retainedDraws++;
        drawMV.set(baseMV).translate((float) (group.anchor.x - camX), (float) (group.anchor.y - camY), (float) (group.anchor.z - camZ));
        saveMV();
        GLSMMatrices.setModelViewMatrix(drawMV);
        group.mesh.render();
    }

    private void saveMV() {
        if (!mvSaved) {
            mvSaved = true;
            savedMV.set(GLSMMatrices.getModelViewMatrix());
        }
    }

    private void restoreMV() {
        if (mvSaved) {
            mvSaved = false;
            GLSMMatrices.setModelViewMatrix(savedMV);
        }
    }
}
