package dhj.embeddedt.embeddium.impl.render.chunk.region;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gl.arena.PendingUpload;
import dhj.embeddedt.embeddium.impl.gl.arena.TerrainRetirement;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage.TerrainRow;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Reuses a secondary camera's sorted indices across compute preparation and the corresponding draw passes. */
final class TerrainViewIndices {
    private final SortedRenderLists lists;
    private final CameraTransform camera;
    private final TerrainRetirement retirement;
    private final long indexId;
    private final Reference2ReferenceOpenHashMap<TerrainRenderPass, PassRange> prepared = new Reference2ReferenceOpenHashMap<>();
    private final ObjectArrayList<Selection> selections = new ObjectArrayList<>();
    private int activeStart;
    private int activeEnd;

    TerrainViewIndices(SortedRenderLists lists, CameraTransform camera, TerrainRetirement retirement, long indexId) {
        this.lists = lists;
        this.camera = camera;
        this.retirement = retirement;
        this.indexId = indexId;
    }

    boolean matches(SortedRenderLists lists, CameraTransform camera) {
        return this.lists == lists && this.camera.equals(camera);
    }

    @Nullable TerrainScope borrow(CommandList commands, StagingBuffer staging, @Nullable TerrainRenderPass pass) {
        if (activeEnd != 0) throw new IllegalStateException("Nested terrain draw without saving the enclosing view");
        int start;
        int end;
        if (pass == null) {
            for (var candidate : lists.getPasses()) prepare(commands, staging, candidate);
            start = 0;
            end = selections.size();
        } else {
            if (!lists.hasPass(pass)) return null;
            var range = prepare(commands, staging, pass);
            start = range.start();
            end = range.end();
        }
        if (start == end || !lists.terrainCurrent()) return null;
        activeStart = start;
        activeEnd = end;
        try {
            bind(true);
            return this::restore;
        } catch (RuntimeException | Error failure) {
            try {
                restore();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private PassRange prepare(CommandList commands, StagingBuffer staging, TerrainRenderPass pass) {
        if (!pass.isSorted()) return PassRange.EMPTY;
        var existing = prepared.get(pass);
        if (existing != null) return existing;
        var view = Objects.requireNonNull(lists.terrainView());
        var pipeline = Objects.requireNonNull(lists.terrainPipeline());
        int previous = selections.size();
        if (pipeline.sortForView(view, pass, camera) && lists.terrainCurrent()) {
            var pending = new ObjectArrayList<Transfer>();
            try (var batch = new TerrainUploadBatch.Transfers(commands, staging)) {
                for (int i = 0; i < lists.getNumRegions(); i++) {
                    var list = lists.getRegion(i);
                    var storage = list.getRegion().getStorage(pass);
                    if (storage != null) transfer(commands, batch, pass, list, storage, pending);
                }
            } catch (RuntimeException | Error failure) {
                retireSince(previous);
                throw failure;
            }
        }
        var range = previous == selections.size() ? PassRange.EMPTY : new PassRange(previous, selections.size());
        prepared.put(pass, range);
        return range;
    }

    /** Retain only the GPU selections after each region, even for a view spanning many sorted sections. */
    private void transfer(CommandList commands, TerrainUploadBatch.Transfers batch, TerrainRenderPass pass,
                          ChunkRenderList list, SectionRenderDataStorage storage, ObjectArrayList<Transfer> pending) {
        int retained = 0;
        try {
            var primitive = storage.getPrimitiveType();
            for (int j = 0; j < list.getSectionsWithGeometryCount(); j++) {
                int slot = list.geometrySectionIndex(j);
                var section = list.terrainSection(slot);
                if (section == null) continue;
                var sort = section.getTranslucencySortStates().get(pass);
                if (sort == null) continue;
                var row = storage.terrainRow(slot);
                if (row == null || row.owner() != section || row.indices() == null
                    || row.vertexCount() != (long) sort.quadCount() * primitive.getVerticesPerPrimitive()) {
                    throw new IllegalStateException("Secondary sort lost its geometry for " + section);
                }
                var buffer = new NativeBuffer(primitive.getIndexBufferSize(sort.quadCount()));
                pending.add(new Transfer(row, Objects.requireNonNull(PendingUpload.of(buffer))));
                primitive.generateSortedIndexBuffer(buffer.getDirectBuffer(), sort.quadCount(), sort,
                    (float) (camera.x - section.getOriginX()), (float) (camera.y - section.getOriginY()),
                    (float) (camera.z - section.getOriginZ()));
            }
            if (pending.isEmpty()) return;
            batch.begin();
            var region = list.getRegion();
            try {
                region.getResources().getIndexArena().upload(commands, pending.stream().map(Transfer::upload));
            } finally {
                region.refreshAfterTerrainUpload(commands);
            }
            for (var transfer : pending) {
                var row = transfer.resident().withIndices(transfer.upload().getResult(), indexId, null);
                storage.validateTerrainRow(row);
                selections.add(new Selection(storage, transfer.resident(), row));
                retained++;
            }
        } finally {
            for (int i = 0; i < pending.size(); i++) {
                var upload = pending.get(i).upload();
                if (i >= retained && upload.allocation() != null) retirement.retire(upload.allocation());
                upload.getDataBuffer().free();
            }
            pending.clear();
        }
    }

    void bind(boolean enable) {
        if (enable && !lists.terrainCurrent()) return;
        Throwable failure = null;
        for (int i = activeStart; i < activeEnd; i++) {
            var selection = selections.get(i);
            try {
                selection.storage().selectTerrainIndices(selection.resident(), enable ? selection.temporary() : null);
            } catch (RuntimeException | Error cause) {
                if (failure == null) failure = cause;
                else if (failure != cause) failure.addSuppressed(cause);
            }
        }
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }

    private void restore() {
        try {
            bind(false);
        } finally {
            activeStart = activeEnd = 0;
        }
    }

    void retire() {
        try {
            restore();
        } finally {
            retireSince(0);
            prepared.clear();
        }
    }

    private void retireSince(int first) {
        for (int i = first; i < selections.size(); i++) retirement.retire(selections.get(i).temporary().indices());
        selections.removeElements(first, selections.size());
    }

    private record Transfer(TerrainRow resident, PendingUpload upload) {}

    private record Selection(SectionRenderDataStorage storage, TerrainRow resident, TerrainRow temporary) {}

    private record PassRange(int start, int end) {
        static final PassRange EMPTY = new PassRange(0, 0);
    }
}
