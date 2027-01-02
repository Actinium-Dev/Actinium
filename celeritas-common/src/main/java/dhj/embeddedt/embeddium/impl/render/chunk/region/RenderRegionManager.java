package dhj.embeddedt.embeddium.impl.render.chunk.region;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.impl.common.util.MathUtil;
import dhj.embeddedt.embeddium.impl.gl.arena.PendingUpload;
import dhj.embeddedt.embeddium.impl.gl.arena.TerrainRetirement;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.FallbackStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.MappedStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainCleanup;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Iterator;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class RenderRegionManager {
    private final Long2ReferenceOpenHashMap<RenderRegion> regions = new Long2ReferenceOpenHashMap<>();
    private final BitSet regionIds = new BitSet();
    private int nextFreeId = 0;

    private final StagingBuffer stagingBuffer;
    private TerrainRetirement retirement;
    private TerrainCleanup retirementCleanup;
    private @Nullable TerrainViewIndices viewIndices;
    private long nextViewIndex;
    private TerrainPublication publication;

    /** Publishes metadata with the rows already in place. Roll back rows before notifying clients of a withdrawal. */
    public interface TerrainPublication {
        /** Commit all section metadata with the staged rows. */
        void publish(Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> outputs, Consumer<Throwable> rollbackRows);

        /** Keep demand for a valid result rejected only because a peer lost ownership. */
        void retry(TerrainTask task);
    }

    /** A subscribed renderer publishes section data inside the same transaction as its storage rows. */
    public void enableTerrainTransactions(TerrainPublication publication) {
        this.publication = Objects.requireNonNull(publication);
        // Link the cleanup path when the renderer subscribes, before workers can contend
        // with the render thread over class loading during the first region retirement.
        this.retirementCleanup = new TerrainCleanup();
        this.retirement = new TerrainRetirement();
    }

    /** A null pass prepares all sorted passes for the same compute dispatch. */
    public @Nullable TerrainScope useViewIndices(CommandList commands, SortedRenderLists lists,
                                                @Nullable TerrainRenderPass pass, CameraTransform camera) {
        if (retirement == null || lists.terrainView() == null || lists.terrainView().primary()
            || pass != null && !pass.isSorted() || !lists.terrainCurrent()) return null;
        if (viewIndices == null || !viewIndices.matches(lists, camera)) {
            clearViewIndices();
            viewIndices = new TerrainViewIndices(lists, camera, retirement, --nextViewIndex);
        }
        return viewIndices.borrow(commands, stagingBuffer, pass);
    }

    /** Suspend the outer camera's metadata while a nested camera may upload or draw terrain. */
    public TerrainScope saveViewIndices() {
        var saved = viewIndices;
        if (saved != null) {
            try {
                saved.bind(false);
            } catch (RuntimeException | Error failure) {
                try (TerrainScope restore = () -> saved.bind(true)) {
                    throw failure;
                }
            }
        }
        viewIndices = null;
        return () -> {
            try (TerrainScope restore = () -> {
                viewIndices = saved;
                if (saved != null) saved.bind(true);
            }) {
                clearViewIndices();
            }
        };
    }

    public void clearViewIndices() {
        if (viewIndices == null) return;
        var old = viewIndices;
        viewIndices = null;
        old.retire();
    }

    private final RenderPassConfiguration<?> renderPassConfiguration;

    private final int commonVertexStride;
    private final long maxGeometryBytes;

    public RenderRegionManager(CommandList commandList, RenderPassConfiguration<?> renderPassConfiguration) {
        this.stagingBuffer = createStagingBuffer(commandList);
        this.renderPassConfiguration = renderPassConfiguration;
        this.commonVertexStride = computeCommonVertexStride(renderPassConfiguration);
        this.maxGeometryBytes = renderPassConfiguration.getAllKnownRenderPasses()
                .mapToLong(pass -> pass.vertexFetchMode().maxGeometryBufferBytes())
                .min().orElse(Long.MAX_VALUE);
    }

    /**
     * Picks the element size of every region's geometry arena. It holds a whole number of primitives for every pass, so
     * each allocation starts on a primitive boundary. Shaders rely on this to find a vertex's corner from
     * {@code gl_VertexID}.
     */
    private static int computeCommonVertexStride(RenderPassConfiguration<?> renderPassConfiguration) {
        return renderPassConfiguration.getAllKnownRenderPasses()
                .mapToInt(TerrainRenderPass::bytesPerPrimitive)
                .reduce(1, MathUtil::lcm);
    }

    public void update() {
        this.stagingBuffer.flip();

        try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
            if (retirement != null) retirement.collect(commandList);
            Iterator<RenderRegion> it = this.regions.values()
                    .iterator();

            while (it.hasNext()) {
                RenderRegion region = it.next();
                region.update(commandList);

                if (region.isEmpty()) {
                    region.delete(commandList);

                    it.remove();

                    this.regionIds.clear(region.getId());
                    this.nextFreeId = Math.min(this.nextFreeId, region.getId());
                }
            }
        }
    }

    public void uploadMeshes(CommandList commandList, Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> results, Runnable graphUpdateTrigger) {
        final long perfStart = GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.CHUNK_UPLOAD) : 0L;
        final long cpuToken = RenderProfiling.beginCpu(ProfilePoint.CHUNK_UPLOAD);
        boolean submitted = false;
        try {
            for (var holder : results) holder.output().beginProfileUpload(cpuToken);
            if (retirement != null) {
                try (var batch = new TerrainUploadBatch(commandList, renderPassConfiguration, retirement, graphUpdateTrigger)) {
                    submitted = batch.submit(stagingBuffer, results, publication);
                }
                return;
            }
            this.stagingBuffer.beginUploadBatch();
            try {
                for (var entry : this.createMeshUploadQueues(results)) {
                    new MeshUploader(commandList, entry.getKey(), graphUpdateTrigger).processResults(entry.getValue());
                }
            } finally {
                this.stagingBuffer.endUploadBatch(commandList);
            }
            submitted = true;
        } finally {
            try {
                for (var holder : results) {
                    var result = holder.output();
                    if (result.hasProfileTask() || result.hasCaptureTask()) result.finishProfileTask(submitted
                        ? TaskEvent.Stage.UPLOAD_SUBMITTED : TaskEvent.Stage.UPLOAD_BATCH_FAILED,
                        cpuToken, submitted ? result.uploadBytes() : -1);
                }
            } finally {
                try {
                    RenderProfiling.endCpu(cpuToken);
                } finally {
                    GLSMPerfDebug.end(GLSMPerfDebug.Stage.CHUNK_UPLOAD, perfStart);
                }
            }
        }
    }

    private Reference2ReferenceMap.FastEntrySet<RenderRegion, ObjectArrayList<ChunkTaskOutput>> createMeshUploadQueues(Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> results) {
        var map = new Reference2ReferenceOpenHashMap<RenderRegion, ObjectArrayList<ChunkTaskOutput>>();

        final var size = results.size();
        final Object[] array = results instanceof ObjectArrayList<?> list ? list.elements() : null;
        Iterator<ChunkJobResult.Success<? extends ChunkTaskOutput>> iterator = array == null ? results.iterator() : null;
        for (int i = 0; i < size; i++) {
            ChunkJobResult.Success<? extends ChunkTaskOutput> holder = array == null
                ? iterator.next() : (ChunkJobResult.Success<? extends ChunkTaskOutput>) array[i];
            var result = holder.output();
            var queue = map.computeIfAbsent(result.render.getRegion(), k -> new ObjectArrayList<>());
            queue.add(result);
        }

        return map.reference2ReferenceEntrySet();
    }

    private class MeshUploader {
        private final ObjectArrayList<PendingSectionUpload> uploads = new ObjectArrayList<>();
        private final CommandList commandList;
        private final RenderRegion region;
        private final Runnable graphUpdateTrigger;

        private boolean needIndexBuffer;

        private MeshUploader(CommandList commandList, RenderRegion region, Runnable graphUpdateTrigger) {
            this.commandList = commandList;
            this.region = region;
            this.graphUpdateTrigger = graphUpdateTrigger;
        }

        private void processBuildResult(ChunkBuildOutput result) {
            region.removeMeshes(result.render.getSectionIndex());

            var entries = FastutilIterators.fastIterator(result.meshes);
            while (entries.hasNext()) {
                var entry = entries.next();
                BuiltSectionMeshParts mesh = Objects.requireNonNull(entry.getValue());

                needIndexBuffer |= mesh.indexBuffer() != null;

                uploads.add(new PendingMeshRebuildUpload(result.render, mesh, entry.getKey(),
                        PendingUpload.of(mesh.vertexBuffer()), PendingUpload.of(mesh.indexBuffer()), result.renderCapture()));
            }
        }

        private void processSortResult(ChunkSortOutput result) {
            needIndexBuffer = true;

            var entries = FastutilIterators.fastIterator(result.meshes);
            while (entries.hasNext()) {
                var entry = entries.next();
                var pass = entry.getKey();
                var mesh = entry.getValue();

                var storage = region.getStorage(pass);

                if (storage != null) {
                    storage.removeIndexBuffer(result.render.getSectionIndex());
                }

                uploads.add(new PendingMeshSortUpload(result.render, pass, PendingUpload.of(mesh.indexData()), result.renderCapture()));
            }
        }

        public void processResults(Collection<? extends ChunkTaskOutput> results) {
            final var outputCount = results.size();
            final Object[] outputArray = results instanceof ObjectArrayList<?> list ? list.elements() : null;
            Iterator<? extends ChunkTaskOutput> outputIterator = outputArray == null ? results.iterator() : null;
            for (int i = 0; i < outputCount; i++) {
                ChunkTaskOutput output = outputArray == null ? outputIterator.next() : (ChunkTaskOutput) outputArray[i];
                if (output instanceof ChunkBuildOutput result) {
                    processBuildResult(result);
                } else if (output instanceof ChunkSortOutput result) {
                    processSortResult(result);
                } else {
                    throw new IllegalStateException("Unexpected result type: " + output.getClass().getName());
                }
            }

            if (uploads.isEmpty()) {
                return;
            }

            var resources = region.createResources(commandList);

            final var uploadCount = uploads.size();
            final Object[] uploadArray = uploads.elements();
            boolean bufferChanged = resources.uploadGeometry(commandList,
                Arrays.stream(uploadArray, 0, uploadCount)
                      .map(upload -> ((PendingSectionUpload) upload).vertexUpload()).filter(Objects::nonNull)
                      .collect(Collectors.toCollection(ArrayList::new)));

            if (needIndexBuffer) {
                bufferChanged |= resources.getOrCreateIndexArena(commandList).upload(commandList,
                    Arrays.stream(uploadArray, 0, uploadCount)
                          .map(upload -> ((PendingSectionUpload) upload).indexUpload()).filter(Objects::nonNull));
            }

            if (RenderProfiling.isEnabled()) {
                long bytes = 0;
                BitSet sections = new BitSet();
                for (int i = 0; i < uploadCount; i++) {
                    PendingSectionUpload upload = (PendingSectionUpload) uploadArray[i];
                    sections.set(upload.section().getSectionIndex());
                    if (upload.vertexUpload() != null) bytes += upload.vertexUpload().getLength();
                    if (upload.indexUpload() != null) bytes += upload.indexUpload().getLength();
                }
                RenderProfiling.add(ProfileCounter.CHUNK_UPLOAD_BYTES, bytes);
                RenderProfiling.add(ProfileCounter.CHUNK_UPLOAD_SECTIONS, sections.cardinality());
            }

            if (bufferChanged) {
                region.refresh(commandList);
            }

            int previousPassCookie = region.getPassSetUpdateCount();

            for (int i = 0; i < uploadCount; i++) {
                PendingSectionUpload upload = (PendingSectionUpload) uploadArray[i];
                var storage = region.createStorage(upload.pass(), renderPassConfiguration);
                if (upload instanceof PendingMeshRebuildUpload meshUpload) {
                    var indexResult = upload.indexUpload() != null ? upload.indexUpload().getResult() : null;
                    storage.setMeshes(upload.section().getSectionIndex(),
                            upload.vertexUpload().getResult(), indexResult, meshUpload.meshData().ranges());
                    storage.attachCapture(upload.section().getSectionIndex(), upload.renderCapture(), false);
                } else if (upload instanceof PendingMeshSortUpload) {
                    storage.replaceIndexBuffer(upload.section().getSectionIndex(), upload.indexUpload().getResult());
                    storage.attachCapture(upload.section().getSectionIndex(), upload.renderCapture(), true);
                } else {
                    throw new IllegalStateException();
                }
                TerrainCapture.installed(upload.section(), storage, upload.pass().name(), upload instanceof PendingMeshSortUpload);
            }

            region.removeEmptyStorages(commandList);

            if (region.getPassSetUpdateCount() != previousPassCookie) {
                graphUpdateTrigger.run();
            }
        }
    }

    public void delete(CommandList commandList) {
        if (retirement != null) {
            try (var cleanup = this.retirementCleanup) {
                cleanup.run(this::clearViewIndices);
                for (var region : this.regions.values()) cleanup.run(() -> region.delete(commandList));
                this.regions.clear();
                cleanup.run(() -> retirement.close(commandList));
                cleanup.run(() -> this.stagingBuffer.delete(commandList));
            }
            return;
        }
        for (RenderRegion region : this.regions.values()) region.delete(commandList);
        this.regions.clear();
        this.stagingBuffer.delete(commandList);
    }

    public Collection<RenderRegion> getLoadedRegions() {
        return this.regions.values();
    }

    public StagingBuffer getStagingBuffer() {
        return this.stagingBuffer;
    }

    public RenderRegion createForChunk(int chunkX, int chunkY, int chunkZ) {
        return this.create(chunkX >> RenderRegion.REGION_WIDTH_SH,
                chunkY >> RenderRegion.REGION_HEIGHT_SH,
                chunkZ >> RenderRegion.REGION_LENGTH_SH);
    }

    private int getNextId() {
        int id = this.nextFreeId;
        this.nextFreeId = this.regionIds.nextClearBit(id + 1);
        this.regionIds.set(id);
        return id;
    }

    @NotNull
    private RenderRegion create(int x, int y, int z) {
        var key = RenderRegion.key(x, y, z);
        var instance = this.regions.get(key);

        if (instance == null) {
            this.regions.put(key, instance = new RenderRegion(x, y, z, this.getNextId(), this.stagingBuffer,
                    this.commonVertexStride, this.maxGeometryBytes));
            if (retirement != null) instance.setTerrainRetirement(retirement);
        }

        return instance;
    }

    public int getRegionIdsLength() {
        return this.regionIds.length();
    }

    private interface PendingSectionUpload {
        RenderSection section();
        TerrainRenderPass pass();
        PendingUpload vertexUpload();
        PendingUpload indexUpload();
        CaptureContext renderCapture();
    }

    private record PendingMeshRebuildUpload(RenderSection section, BuiltSectionMeshParts meshData, TerrainRenderPass pass,
                                            PendingUpload vertexUpload, PendingUpload indexUpload, CaptureContext renderCapture) implements PendingSectionUpload {}

    private record PendingMeshSortUpload(RenderSection section, TerrainRenderPass pass, PendingUpload indexUpload, CaptureContext renderCapture) implements PendingSectionUpload {
        @Override
        public PendingUpload vertexUpload() {
            return null;
        }
    }


    private static StagingBuffer createStagingBuffer(CommandList commandList) {
        if (MappedStagingBuffer.isSupported(RenderDevice.INSTANCE)) {
            return new MappedStagingBuffer(commandList);
        }

        return new FallbackStagingBuffer(commandList);
    }
}
