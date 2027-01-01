package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkUpdateType;
import dhj.embeddedt.embeddium.impl.render.chunk.PackedSectionMetadata;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.OcclusionCuller;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongComparators;
import it.unimi.dsi.fastutil.longs.LongHeaps;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3ic;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;

public class VisibleChunkCollector implements OcclusionCuller.Visitor {
    private final RenderListPool.Slot renderLists;
    private final EnumMap<ChunkUpdateType, ObjectArrayFIFOQueue<RenderSection>> sortedRebuildLists;
    private final int[] rebuildQueueOverflowCounts;

    private final LongArrayList[] rebuildCandidates;
    // Keep only the actual selected prefix until the render-thread publication.
    private final @Nullable RenderSection[][] observedQueues;

    private final int targetQueueSize;

    private final SectionLattice lattice;

    private final boolean captureTerrain;
    private final @Nullable TerrainOrder terrainOrder;
    private final int cameraX, cameraY, cameraZ;

    private boolean hasAdditionalUpdates;
    private boolean rebuildListsFinished;

    public VisibleChunkCollector(SectionLattice lattice, RenderListPool.Slot renderLists, int frame, int targetQueueSize, Vector3ic cameraBlockPos) {
        this(lattice, renderLists, targetQueueSize, cameraBlockPos, false, null, false);
    }

    VisibleChunkCollector(SectionLattice lattice, RenderListPool.Slot renderLists, int targetQueueSize, Vector3ic cameraBlockPos,
                          boolean captureTerrain, @Nullable TerrainOrder terrainOrder) {
        this(lattice, renderLists, targetQueueSize, cameraBlockPos, captureTerrain, terrainOrder, false);
    }

    VisibleChunkCollector(SectionLattice lattice, RenderListPool.Slot renderLists, int targetQueueSize,
                          Vector3ic cameraBlockPos, boolean captureTerrain, @Nullable TerrainOrder terrainOrder,
                          boolean observeRequests) {
        this.lattice = lattice;
        this.observedQueues = observeRequests ? new RenderSection[ChunkUpdateType.VALUES.length][] : null;
        this.captureTerrain = captureTerrain;
        this.terrainOrder = terrainOrder;

        this.renderLists = renderLists;
        this.sortedRebuildLists = new EnumMap<>(ChunkUpdateType.class);
        this.rebuildQueueOverflowCounts = new int[ChunkUpdateType.VALUES.length];
        this.rebuildCandidates = new LongArrayList[ChunkUpdateType.VALUES.length];
        this.targetQueueSize = targetQueueSize;
        this.cameraX = cameraBlockPos.x();
        this.cameraY = cameraBlockPos.y();
        this.cameraZ = cameraBlockPos.z();

        for (var type : ChunkUpdateType.VALUES) {
            this.sortedRebuildLists.put(type, new ObjectArrayFIFOQueue<>());
        }
    }

    /**
     * Returns the ordered render lists this search produced. The list belongs to the pool slot and
     * stays readable until the slot is reused by the search after next.
     */
    List<ChunkRenderList> getSortedRenderLists() {
        return this.renderLists.lists();
    }

    private ChunkRenderList createRenderList(RenderRegion region) {
        return this.renderLists.acquire(region);
    }

    @Override
    public void visit(int latticeIndex, int regionId, int sectionIndex, int chunkX, int chunkY, int chunkZ, int meta, boolean visible) {
        ChunkRenderList renderList = this.renderLists.get(regionId);
        RenderSection section = this.captureTerrain || renderList == null ? this.lattice.sectionAt(latticeIndex) : null;

        if (renderList == null) {
            renderList = this.createRenderList(Objects.requireNonNull(section).getRegion());
        }

        if (visible) {
            int visualsFlags = PackedSectionMetadata.getCompactVisualsFlags(meta);
            if (this.captureTerrain) {
                var owner = Objects.requireNonNull(section);
                renderList.capture(sectionIndex, visualsFlags, owner, owner.terrainGeometryId());
            } else if (visualsFlags != 0) {
                renderList.add(sectionIndex, visualsFlags);
            }

            ChunkUpdateType type = PackedSectionMetadata.getCompactPendingUpdate(meta);

            // Skip sections with an in-flight build to avoid redundant work. This is an advisory
            // check only: submitRebuildTasks() will validate getPendingUpdate() independently before
            // scheduling, so a stale read here cannot cause a double submission.
            if (type != null && !PackedSectionMetadata.isCompactBuildInFlight(meta)
                    && (!this.captureTerrain || !Objects.requireNonNull(section).terrainSuspended())) {
                this.addRebuildCandidate(latticeIndex, chunkX, chunkY, chunkZ, type, section);
            }
        }
    }

    private void addRebuildCandidate(int latticeIndex, int chunkX, int chunkY, int chunkZ, ChunkUpdateType type,
                                     @Nullable RenderSection section) {
        long dx = ((long) chunkX << 4) + 8 - this.cameraX;
        long dy = ((long) chunkY << 4) + 8 - this.cameraY;
        long dz = ((long) chunkZ << 4) + 8 - this.cameraZ;
        long distanceSq = Math.min(dx * dx + dy * dy + dz * dz, Integer.MAX_VALUE);
        long rank = distanceSq;
        if (this.terrainOrder != null) {
            rank = this.terrainOrder.rank(Objects.requireNonNull(section), type, null, distanceSq, latticeIndex);
            if (rank != (int) rank) {
                throw new IllegalArgumentException("VISIBLE terrain rank must fit a signed int");
            }
        }

        var candidates = this.rebuildCandidates[type.ordinal()];

        if (candidates == null) {
            candidates = this.rebuildCandidates[type.ordinal()] = new LongArrayList();
        }

        candidates.add((rank << 32) | Integer.toUnsignedLong(latticeIndex));
    }

    public void finishRebuildLists() {
        if (this.rebuildListsFinished) {
            throw new IllegalStateException("Rebuild lists already finished");
        }

        this.rebuildListsFinished = true;

        var types = ChunkUpdateType.VALUES;

        for (int i = 0; i < types.length; i++) {
            var candidates = this.rebuildCandidates[i];

            if (candidates == null) {
                continue;
            }

            var type = types[i];
            long[] keys = candidates.elements();
            int count = candidates.size();

            // Do not limit the queue size for rebuilds
            int limit = type == ChunkUpdateType.INITIAL_BUILD ? Math.min(count, this.targetQueueSize) : count;

            // Only use max-heap selection when we need 1/3 or less of the full list
            if (limit == 0) {
                this.rebuildQueueOverflowCounts[i] += count;
                this.hasAdditionalUpdates = true;
                this.rebuildCandidates[i] = null;
                continue;
            }
            if (limit * 3 < count) {
                keys = selectSmallest(keys, count, limit);
            } else {
                Arrays.sort(keys, 0, count);
            }

            var queue = this.sortedRebuildLists.get(type);
            var observed = this.observedQueues == null ? null : new RenderSection[limit];

            for (int j = 0; j < limit; j++) {
                var section = Objects.requireNonNull(this.lattice.sectionAt((int) keys[j]));
                queue.enqueue(section);
                if (observed != null) observed[j] = section;
            }

            if (observed != null) this.observedQueues[i] = observed;

            if (limit < count) {
                this.rebuildQueueOverflowCounts[i] += count - limit;
                this.hasAdditionalUpdates = true;
            }

            this.rebuildCandidates[i] = null;
        }
    }

    /**
     * {@return the {@code k} smallest of the first {@code count} keys, in ascending order}
     *
     * <p>Uses a bounded max-heap: once it holds {@code k} keys, a candidate larger than the heap's root is rejected
     * with a single comparison, so for the common case where most candidates are farther than the cutoff this runs
     * in roughly linear time instead of the {@code n log n} of a full sort.</p>
     */
    private static long[] selectSmallest(long[] keys, int count, int k) {
        var comparator = LongComparators.OPPOSITE_COMPARATOR;

        long[] heap = Arrays.copyOf(keys, k);
        LongHeaps.makeHeap(heap, k, comparator);

        for (int i = k; i < count; i++) {
            long key = keys[i];

            if (key < heap[0]) {
                heap[0] = key;
                LongHeaps.downHeap(heap, k, 0, comparator);
            }
        }

        Arrays.sort(heap);

        return heap;
    }

    void notifyQueued(TerrainPipeline pipeline) {
        if (this.observedQueues == null) return;
        var types = ChunkUpdateType.VALUES;
        for (int i = 0; i < types.length; i++) {
            var selected = this.observedQueues[i];
            if (selected == null) continue;
            for (var section : selected) pipeline.requestQueued(section, types[i]);
        }
    }

    public SortedRenderLists createRenderLists() {
        return new SortedRenderLists(this.renderLists.lists(), this.captureTerrain);
    }

    public ChunkRebuildLists getRebuildLists() {
        if (!this.rebuildListsFinished) {
            throw new IllegalStateException("finishRebuildLists() must be called on the search thread first");
        }

        Object2IntMap<ChunkUpdateType> overflowCounts = new Object2IntLinkedOpenHashMap<>();
        if (this.hasAdditionalUpdates) {
            var values = ChunkUpdateType.VALUES;
            for (int i = 0; i < values.length; i++) {
                if (this.rebuildQueueOverflowCounts[i] != 0) {
                    overflowCounts.put(values[i], this.rebuildQueueOverflowCounts[i]);
                }
            }
        }
        return new ChunkRebuildLists(this.sortedRebuildLists, this.hasAdditionalUpdates, overflowCounts);
    }
}
