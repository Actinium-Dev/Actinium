package dhj.embeddedt.embeddium.impl.render.chunk.data;

import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferSegment;
import dhj.embeddedt.embeddium.impl.gl.arena.TerrainRetirement;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainCleanup;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.util.VertexRange;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.runtime.EmbeddiumRuntimeOptions;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainMesh;

public class SectionRenderDataStorage {
    private static final AtomicLong NEXT_CAPTURE_GENERATION = new AtomicLong();
    private final TerrainMesh[] captureMeshes = DebugCapabilities.isAvailable() ? new TerrainMesh[RenderRegion.REGION_SIZE] : null;

    /** Returns the generation currently installed in this pass, including meshes built before recording. */
    public TerrainMesh captureMesh(int index) { return captureMeshes == null ? null : captureMeshes[index]; }

    /** Associates completed uploads with their copied worker attribution. */
    public void attachCapture(int index, CaptureContext source, boolean indicesOnly) {
        if (captureMeshes == null || captureMeshes[index] == null) return;
        TerrainMesh mesh = captureMeshes[index];
        captureMeshes[index] = indicesOnly
            ? new TerrainMesh(mesh.generation(), mesh.indexGeneration(), mesh.build(), source)
            : new TerrainMesh(mesh.generation(), mesh.indexGeneration(), source, null);
    }
    private final GlBufferSegment[] allocations = new GlBufferSegment[RenderRegion.REGION_SIZE];
    private final GlBufferSegment[] indexAllocations = new GlBufferSegment[RenderRegion.REGION_SIZE];
    private @Nullable TerrainRetirement retirement;
    private @Nullable TerrainRow[] terrainRows;
    private @Nullable TerrainRow[] viewRows;
    private @Nullable TerrainRange[] drawRanges;
    private long drawRevision;

    /** Enable transactional rows only for a renderer with a client policy. */
    private void setTerrainRetirement(TerrainRetirement retirement) {
        this.retirement = retirement;
        this.terrainRows = new TerrainRow[RenderRegion.REGION_SIZE];
        this.drawRanges = new TerrainRange[RenderRegion.REGION_SIZE];
    }

    public boolean tracksTerrain() {
        return terrainRows != null;
    }

    /** A complete replacement, retaining layout and allocation identity through an arena migration. */
    public record TerrainRow(RenderSection owner, long geometryId, long indexId,
                             GlBufferSegment vertices, @Nullable GlBufferSegment indices,
                             int vertexCount, Map<ModelQuadFacing, VertexRange> ranges, @Nullable TerrainMesh capture) {
        public TerrainRow withIndices(GlBufferSegment indices, long indexId, @Nullable CaptureContext source) {
            var nextCapture = capture == null ? null : new TerrainMesh(capture.generation(),
                NEXT_CAPTURE_GENERATION.incrementAndGet(), capture.build(), source);
            return new TerrainRow(owner, geometryId, indexId, vertices, indices, vertexCount, ranges, nextCapture);
        }
    }

    public @Nullable TerrainRow terrainRow(int slot) {
        return terrainRows == null ? null : terrainRows[slot];
    }

    /** The temporary index selection never takes ownership of a resident allocation. */
    public @Nullable TerrainRow terrainDrawRow(int slot) {
        return viewRows != null && viewRows[slot] != null ? viewRows[slot] : terrainRow(slot);
    }

    /** Rebind only the metadata used by draws. An intervening replacement cancels this borrow. */
    public void selectTerrainIndices(TerrainRow resident, @Nullable TerrainRow selected) {
        int slot = resident.owner().getSectionIndex();
        if (terrainRow(slot) != resident) return;
        if (selected == null && (viewRows == null || viewRows[slot] == null)) return;
        if (viewRows == null) viewRows = new TerrainRow[RenderRegion.REGION_SIZE];
        viewRows[slot] = selected;
        drawRanges[slot] = null;
        var row = selected == null ? resident : selected;
        if (captureMeshes != null) captureMeshes[slot] = row.capture();
        invalidateCachedBatches();
        storageStrategy.rebase(getDataPointer(slot), row.vertices().getOffset() * verticesPerArenaElement,
            row.indices().getOffset() * Integer.BYTES, primitiveType);
        pushSectionMeta(slot);
    }

    /** Resolve offsets from the live segments, whose addresses can change during compaction. */
    public @Nullable TerrainRange terrainRange(RenderSection section) {
        int slot = section.getSectionIndex();
        var row = terrainDrawRow(slot);
        if (row == null || row.owner() != section || row.geometryId() != section.terrainGeometryId()
            || !section.ownsTerrainSlot() || section.getRegion() != region
            || allocations[slot] != row.vertices() || indexAllocations[slot] != terrainRows[slot].indices()) return null;
        var vertices = row.vertices();
        var indices = row.indices();
        var vertexArena = vertices.getArena();
        var indexArena = indices == null ? null : indices.getArena();
        if (vertexArena.isDeleted() || indexArena != null && indexArena.isDeleted()) return null;
        int vertexBuffer = vertexArena.getBufferObject().handle();
        int indexBuffer = indexArena == null ? 0 : indexArena.getBufferObject().handle();
        var cached = drawRanges[slot];
        boolean sameBuffers = cached != null && cached.geometryId() == row.geometryId() && cached.indexId() == row.indexId()
            && cached.vertexBuffer() == vertexBuffer && cached.indexBuffer() == indexBuffer;
        // Row changes clear this slot. Arena moves keep the region pending until all cached ranges are invalidated.
        if (sameBuffers && !region.pendingTerrainRebase()) return cached;
        int baseVertex = vertices.getOffset() * verticesPerArenaElement;
        int firstIndex = indices == null ? 0 : indices.getOffset();
        if (sameBuffers && cached.baseVertex() == baseVertex && cached.firstIndex() == firstIndex) return cached;
        return drawRanges[slot] = new TerrainRange(row.geometryId(), row.indexId(), vertexBuffer,
            indexBuffer, baseVertex, row.vertexCount(), firstIndex, indices == null ? 0 : indices.getLength());
    }

    /**
     * Installed ranges certify their offsets until the row or the arena changes. During a migration the region
     * marks all passes pending before returning to the caller, and rebase invalidates the cached ranges.
     */
    public boolean matchesTerrainRange(RenderSection section, TerrainRange expected, GlBufferArena page) {
        if (region == null || page.isDeleted()) return false;
        var resources = region.getResources();
        var indexArena = resources == null ? null : resources.getIndexArena();
        int indexBuffer = indexArena == null || indexArena.isDeleted() ? 0 : indexArena.getBufferObject().handle();
        return matchesTerrainRange(section, expected, page, page.getBufferObject().handle(), indexArena,
            indexBuffer, region.pendingTerrainRebase());
    }

    /** The caller resolves the page and index buffer once, at the same validation point for every member. */
    public boolean matchesTerrainRange(RenderSection section, TerrainRange expected, GlBufferArena page,
                                       int vertexBuffer, @Nullable GlBufferArena indexArena, int indexBuffer,
                                       boolean pendingRebase) {
        int slot = section.getSectionIndex();
        var row = terrainDrawRow(slot);
        if (row == null || row.owner() != section || section.getRegion() != region
            || !section.ownsTerrainSlot() || section.terrainGeometryId() != expected.geometryId()
            || getGeometryArena(slot) != page || expected.vertexBuffer() != vertexBuffer) return false;
        if (expected.indexCount() == 0 ? expected.indexBuffer() != 0
            : indexBuffer == 0 || expected.indexBuffer() != indexBuffer) return false;
        if (drawRanges[slot] == expected && !pendingRebase) return true;

        var resident = terrainRow(slot);
        var index = row.indices();
        // A restored row or a pending arena migration may carry an equal range without its old cached object.
        return resident != null && row.geometryId() == expected.geometryId() && row.indexId() == expected.indexId()
            && allocations[slot] == row.vertices() && indexAllocations[slot] == resident.indices()
            && (index == null ? expected.indexCount() == 0 : index.getArena() == indexArena && indexBuffer != 0)
            && expected.baseVertex() == row.vertices().getOffset() * verticesPerArenaElement
            && expected.vertexCount() == row.vertexCount()
            && expected.firstIndex() == (index == null ? 0 : index.getOffset())
            && expected.indexCount() == (index == null ? 0 : index.getLength());
    }

    /** Freeze the input ranges before any row of the batch is modified. */
    public TerrainRow prepareTerrainRow(RenderSection section, long generation, GlBufferSegment vertices,
                                        @Nullable GlBufferSegment indices, BuiltSectionMeshParts mesh,
                                        @Nullable CaptureContext source) {
        int count = 0;
        var ranges = Map.copyOf(mesh.ranges());
        if (indices != null && (ranges.size() != 1 || !ranges.containsKey(ModelQuadFacing.UNASSIGNED))) {
            throw new IllegalArgumentException("A sorted terrain mesh requires one unassigned range for " + section);
        }
        for (var facing : ModelQuadFacing.VALUES) {
            var part = ranges.get(facing);
            if (part == null) continue;
            if (part.vertexStart() != count || part.vertexCount() <= 0
                || part.vertexCount() % primitiveType.getVerticesPerPrimitive() != 0) {
                throw new IllegalArgumentException("Invalid terrain facing range for " + section);
            }
            count = Math.addExact(count, part.vertexCount());
        }
        long captureId = captureMeshes == null ? 0 : NEXT_CAPTURE_GENERATION.incrementAndGet();
        var capture = captureMeshes == null ? null : new TerrainMesh(captureId, captureId, source, null);
        return new TerrainRow(section, generation, indices == null ? 0 : generation, vertices, indices, count, ranges, capture);
    }

    /** Check all arithmetic and page ownership before switching the first live row. */
    public void validateTerrainRow(TerrainRow row) {
        var owner = row.owner();
        if (owner.getRegion() != region || !owner.ownsTerrainSlot()) {
            throw new IllegalStateException("Terrain row lost its section");
        }
        var resources = Objects.requireNonNull(region.getResources());
        var v = row.vertices();
        var i = row.indices();
        resources.getGeometryPage(v.getArena());
        if (row.vertexCount() <= 0 || v.getArena().isDeleted() || v.getOffset() < 0
            || (long) v.getLength() * verticesPerArenaElement < row.vertexCount()
            || (long) v.getOffset() * verticesPerArenaElement + row.vertexCount() > Integer.MAX_VALUE
            || (i != null) != (storageStrategy == SectionRenderDataUnsafe.Strategy.FULL)) {
            throw new IllegalStateException("Invalid terrain vertex allocation for " + owner);
        }
        if (i != null && (i.getArena() != resources.getIndexArena() || i.getArena().isDeleted() || i.getOffset() < 0
            || i.getLength() != SectionRenderDataUnsafe.elementsForVertices(row.vertexCount(), primitiveType)
            || ((long) i.getOffset() + i.getLength()) * Integer.BYTES > Integer.MAX_VALUE)) {
            throw new IllegalStateException("Invalid terrain index allocation for " + owner);
        }
    }

    /** The caller retains the displaced row until all rows and callbacks have committed. */
    public void installTerrainRow(int slot, @Nullable TerrainRow row) {
        var rows = Objects.requireNonNull(terrainRows);
        if (rows[slot] != null) numAllocations--;
        rows[slot] = row;
        drawRanges[slot] = null;
        if (viewRows != null) viewRows[slot] = null;
        allocations[slot] = row == null ? null : row.vertices();
        indexAllocations[slot] = row == null ? null : row.indices();
        if (captureMeshes != null) captureMeshes[slot] = row == null ? null : row.capture();
        invalidateCachedBatches();
        if (row == null) {
            storageStrategy.clearRow(pMeshDataArray, slot);
        } else {
            numAllocations++;
            storageStrategy.writeMeshesAndSliceMask(pMeshDataArray, slot, row.vertices().getOffset() * verticesPerArenaElement,
                row.indices() == null ? 0 : row.indices().getOffset() * Integer.BYTES, row.ranges(), primitiveType);
        }
        pushSectionMeta(slot);
    }

    private void release(GlBufferSegment allocation) {
        if (retirement == null) allocation.delete();
        else retirement.retire(allocation);
    }

    private final long pMeshDataArray;
    private final ChunkPrimitiveType primitiveType;
    private final SectionRenderDataUnsafe.Strategy storageStrategy;

    /**
     * Number of vertices one element of the region's geometry arena holds. The arena allocates in elements of the
     * region's common vertex stride, while the metadata rows address vertices, so every arena offset is scaled by this
     * factor when it is written into a row.
     */
    private final int verticesPerArenaElement;

    private int numAllocations;

    /**
     * Region and pass index tag this storage for the compute cull backend, and are installed by
     * {@link RenderRegion#createStorage}. Both stay unset for a storage that no region owns, which keeps such a
     * storage out of the section mirror entirely.
     */
    private @Nullable RenderRegion region;
    private int passIndex = -1;

    /**
     * Slot of every section in the section mirror, indexed by local section index. Written by whoever rebuilds a
     * section and read by the cull walk on the render thread, hence the volatile array reference. A {@code -1} entry
     * means the section has no mirror slot.
     */
    private volatile int[] slotCache;

    /**
     * Whether this storage serves the compute cull path, decided once when the region attaches it. The availability
     * probe reads the configured multidraw mode, and a renderer that reloads builds fresh storages, so evaluating it
     * at attach time keeps the per-section upload path free of driver queries.
     */
    private boolean publishesSectionMeta;

    /**
     * Cache key of one batch slot: the culling mode plus the view it is drawn from.
     *
     * @param useBlockFaceCulling whether the batch was built with block face culling
     * @param view               which view draws the batch; views 0 and 1 share pre-built keys because they are
     *                           drawn every frame and would otherwise allocate one key per region
     */
    public record BatchCacheParams(boolean useBlockFaceCulling, int view) {
        private static final BatchCacheParams[] SHARED = {
                new BatchCacheParams(false, 0), new BatchCacheParams(true, 0),
                new BatchCacheParams(false, 1), new BatchCacheParams(true, 1)
        };

        public static BatchCacheParams of(boolean useBlockFaceCulling, int view) {
            if (view == 0 || view == 1) {
                return SHARED[view * 2 + (useBlockFaceCulling ? 1 : 0)];
            }
            return new BatchCacheParams(useBlockFaceCulling, view);
        }
    }

    // Two slots cover the batches drawn every frame: a key is the (culling, view) pair, so the main view and the
    // shadow view, whose passes differ in block face culling, fit side by side. Any further key replaces the key
    // stored in the second slot, so a third key in use keeps evicting the previous second-slot batch until the next
    // mesh update invalidates both slots.
    private BatchCacheParams firstBatchParams;
    private CachedBatch firstCachedBatch;
    private BatchCacheParams secondBatchParams;
    private CachedBatch secondCachedBatch;
    private boolean cachedBatchesStale;

    /**
     * Holds the GL buffers of discarded batches until the rebuild for the same slot takes them over, so a rebuilt
     * batch uploads into a buffer that already has the right name and layout.
     */
    private final BatchBufferRecycler<GlMutableBuffer> batchBufferRecycler = new BatchBufferRecycler<>();

    /**
     * Creates FULL metadata for sorted passes and COMPACT metadata for unsorted passes.
     *
     * @param verticesPerArenaElement number of vertices one element of the owning region's geometry arena holds
     */
    public SectionRenderDataStorage(ChunkPrimitiveType primitiveType, boolean sorted, int verticesPerArenaElement) {
        this(primitiveType, sorted, verticesPerArenaElement, null, -1);
    }

    /** Probe the region's compute support and allocate optional tables before acquiring the native heap. */
    public SectionRenderDataStorage(ChunkPrimitiveType primitiveType, boolean sorted, int verticesPerArenaElement,
                                    @Nullable RenderRegion region, int passIndex) {
        this.storageStrategy = sorted ? SectionRenderDataUnsafe.Strategy.FULL : SectionRenderDataUnsafe.Strategy.COMPACT;
        this.primitiveType = primitiveType;
        this.verticesPerArenaElement = verticesPerArenaElement;
        if (region != null) {
            this.attachRegion(region, passIndex);
            if (region.terrainRetirement() != null) this.setTerrainRetirement(region.terrainRetirement());
        }
        this.pMeshDataArray = this.storageStrategy.allocateHeap();
        if (this.pMeshDataArray == 0) {
            throw new OutOfMemoryError("Failed to allocate mesh data array");
        }
    }

    public boolean isEmpty() {
        return this.numAllocations == 0;
    }

    /**
     * {@return the primitive type used to derive COMPACT element counts and to rebase metadata}
     */
    public ChunkPrimitiveType getPrimitiveType() {
        return this.primitiveType;
    }

    public SectionRenderDataUnsafe.Strategy getStrategy() {
        return this.storageStrategy;
    }

    /**
     * Attaches the storage to its region once, deciding whether to publish sections to the compute mirror.
     *
     * @param region    the owning region, whose origin addresses the storage's sections
     * @param passIndex the stable index of the render pass this storage holds, see {@code RenderPassIndex}
     */
    public void attachRegion(RenderRegion region, int passIndex) {
        if (this.region != null) {
            throw new IllegalStateException("Storage is already attached to region " + this.region.getId());
        }
        this.region = region;
        this.passIndex = passIndex;
        this.publishesSectionMeta = GpuCulling.mode().computeEnabled() && GpuCulling.isAvailable();
    }

    /**
     * {@return the region whose sections this storage holds, or {@code null} while the storage is unattached}
     */
    public @Nullable RenderRegion getRegion() {
        return this.region;
    }

    /**
     * {@return the stable index of this storage's render pass, or {@code -1} while the storage is unattached}
     */
    public int getPassIndex() {
        return this.passIndex;
    }

    /**
     * {@return the slot of every section indexed by local section index, or {@code null} while no section has been
     * published to the section mirror}
     */
    public int @Nullable [] getSlotCache() {
        return this.slotCache;
    }

    public void setMeshes(int localSectionIndex,
                          GlBufferSegment allocation, @Nullable GlBufferSegment indexAllocation,
                          Map<ModelQuadFacing, VertexRange> ranges) {
        if (terrainRows != null) throw new IllegalStateException("Managed meshes require a terrain upload transaction");
        if (this.allocations[localSectionIndex] != null) {
            this.allocations[localSectionIndex].delete();
            this.allocations[localSectionIndex] = null;
            this.numAllocations--;
        }

        if (this.indexAllocations[localSectionIndex] != null) {
            this.indexAllocations[localSectionIndex].delete();
            this.indexAllocations[localSectionIndex] = null;
        }

        this.allocations[localSectionIndex] = allocation;
        this.indexAllocations[localSectionIndex] = indexAllocation;
        this.numAllocations++;

        int vertexOffset = allocation.getOffset() * this.verticesPerArenaElement;
        int indexOffset = indexAllocation != null ? indexAllocation.getOffset() * 4 : 0;

        this.storageStrategy.writeMeshesAndSliceMask(this.pMeshDataArray, localSectionIndex,
                vertexOffset, indexOffset, ranges, this.primitiveType);
        if (captureMeshes != null) {
            long generation = NEXT_CAPTURE_GENERATION.incrementAndGet();
            captureMeshes[localSectionIndex] = new TerrainMesh(generation, generation, null, null);
        }

        this.invalidateCachedBatches();
        this.pushSectionMeta(localSectionIndex);
    }

    public void removeMeshes(int localSectionIndex) {
        if (terrainRows != null) terrainRows[localSectionIndex] = null;
        if (drawRanges != null) drawRanges[localSectionIndex] = null;
        if (viewRows != null) viewRows[localSectionIndex] = null;
        if (captureMeshes != null) captureMeshes[localSectionIndex] = null;
        if (this.allocations[localSectionIndex] != null) {
            this.release(this.allocations[localSectionIndex]);
            this.allocations[localSectionIndex] = null;
            this.numAllocations--;

            this.invalidateCachedBatches();
        }

        this.storageStrategy.clearRow(this.pMeshDataArray, localSectionIndex);
        removeIndexBuffer(localSectionIndex);
        this.removeSectionMeta(localSectionIndex);
    }

    public void removeIndexBuffer(int localSectionIndex) {
        if (terrainRow(localSectionIndex) != null) throw new IllegalStateException("Cannot detach live terrain indices");
        if (this.indexAllocations[localSectionIndex] != null) {
            this.release(this.indexAllocations[localSectionIndex]);
            this.indexAllocations[localSectionIndex] = null;

            this.invalidateCachedBatches();
        }
    }

    public void replaceIndexBuffer(int localSectionIndex, GlBufferSegment indexAllocation) {
        if (terrainRows != null) throw new IllegalStateException("Managed indices require a terrain upload transaction");
        if (this.storageStrategy == SectionRenderDataUnsafe.Strategy.COMPACT) {
            throw new UnsupportedOperationException("COMPACT metadata does not support index buffer replacement");
        }
        if (indexAllocation == null) {
            throw new IllegalArgumentException("indexAllocation must not be null");
        }

        removeIndexBuffer(localSectionIndex);

        this.indexAllocations[localSectionIndex] = indexAllocation;

        var pMeshData = this.getDataPointer(localSectionIndex);
        int indexOffset = indexAllocation.getOffset() * 4;

        this.storageStrategy.writeIndexOffsets(pMeshData, indexOffset, this.primitiveType);
        if (captureMeshes != null && captureMeshes[localSectionIndex] != null) {
            TerrainMesh mesh = captureMeshes[localSectionIndex];
            captureMeshes[localSectionIndex] = new TerrainMesh(mesh.generation(), NEXT_CAPTURE_GENERATION.incrementAndGet(), mesh.build(), null);
        }

        this.invalidateCachedBatches();
        this.pushSectionMeta(localSectionIndex);
    }

    /** Returns the arena whose buffer contains this section's vertex data. */
    public @Nullable GlBufferArena getGeometryArena(int sectionIndex) {
        var allocation = this.allocations[sectionIndex];
        return allocation == null ? null : allocation.getArena();
    }

    public void onBufferResized() {
        if (drawRanges != null) Arrays.fill(drawRanges, null);
        for (int sectionIndex = 0; sectionIndex < RenderRegion.REGION_SIZE; sectionIndex++) {
            this.updateMeshes(sectionIndex);
        }

        this.invalidateCachedBatches();
    }

    private void updateMeshes(int sectionIndex) {
        var allocation = this.allocations[sectionIndex];

        if (allocation == null) {
            return;
        }

        var indexAllocation = viewRows != null && viewRows[sectionIndex] != null
            ? viewRows[sectionIndex].indices() : this.indexAllocations[sectionIndex];
        int vertexOffset = allocation.getOffset() * this.verticesPerArenaElement;
        int indexOffset = indexAllocation != null ? indexAllocation.getOffset() * 4 : 0;

        this.storageStrategy.rebase(this.getDataPointer(sectionIndex), vertexOffset, indexOffset, this.primitiveType);
        this.pushSectionMeta(sectionIndex);
    }

    /**
     * {@return the address of one section's metadata row}
     */
    public long getDataPointer(int sectionIndex) {
        return this.storageStrategy.heapPointer(this.pMeshDataArray, sectionIndex);
    }

    /**
     * {@return the address of the first metadata row, after any strategy-specific header}
     */
    public long getRowBasePointer() {
        return this.storageStrategy.getRowBasePointer(this.pMeshDataArray);
    }

    /**
     * {@return the slice mask for one section}
     */
    public int getSliceMask(int sectionIndex) {
        return this.storageStrategy.getSliceMask(this.pMeshDataArray, sectionIndex);
    }

    /**
     * Publishes one section's row to the section mirror and records its slot. A section whose slice mask became empty
     * has nothing to draw, so its slot is released instead of being uploaded.
     *
     * <p>Rows are only written while the compute cull path is both selected and available, and availability is the
     * value this storage was attached with, so the upload path never probes the driver. Releasing a slot stays
     * unconditional, so a storage that published while the compute path was active still gives its slots back after
     * the mode or the context changed.
     */
    private void pushSectionMeta(int localSectionIndex) {
        int sliceMask = this.getSliceMask(localSectionIndex);

        if (sliceMask == 0) {
            this.removeSectionMeta(localSectionIndex);
            return;
        }

        if (!this.publishesSectionMeta || !GpuCulling.mode().computeEnabled()) {
            // The rebuild dropped the section's previous vertex range, so a row published for it no longer describes
            // the storage and has to go as well.
            this.removeSectionMeta(localSectionIndex);
            return;
        }

        RenderRegion region = this.region;

        if (region == null) {
            return;
        }

        var row = terrainRow(localSectionIndex);
        int slot = row != null ? GpuCulling.sectionMeta().updateOwned(this,
                row.owner().getOriginX(), row.owner().getOriginY(), row.owner().getOriginZ(), localSectionIndex,
                this.getDataPointer(localSectionIndex), sliceMask, this.storageStrategy, this.primitiveType)
            : GpuCulling.sectionMeta()
                .update(this.passIndex, region.getOriginX(), region.getOriginY(), region.getOriginZ(),
                        localSectionIndex, this.getDataPointer(localSectionIndex), sliceMask, this.storageStrategy,
                        this.primitiveType);

        if (slot < 0) {
            return;
        }

        int[] cache = this.slotCache;

        if (cache == null) {
            cache = new int[RenderRegion.REGION_SIZE];
            Arrays.fill(cache, -1);
            this.slotCache = cache;
        }

        cache[localSectionIndex] = slot;
    }

    /**
     * Releases one section's mirror slot, if it holds one.
     */
    private void removeSectionMeta(int localSectionIndex) {
        RenderRegion region = this.region;

        if (region == null) {
            return;
        }

        int[] cache = this.slotCache;

        if (cache != null) {
            cache[localSectionIndex] = -1;
        }

        if (this.retirement != null) {
            GpuCulling.sectionMeta().removeOwned(this, localSectionIndex);
            return;
        }
        GpuCulling.sectionMeta()
                .remove(this.passIndex, region.getOriginX(), region.getOriginY(), region.getOriginZ(),
                        localSectionIndex);
    }

    public @Nullable CachedBatch getCachedMultiDrawBatch(CommandList commands, BatchCacheParams params) {
        this.retireStaleBatches(commands);

        if (params.equals(firstBatchParams)) {
            return firstCachedBatch;
        } else if (params.equals(secondBatchParams)) {
            return secondCachedBatch;
        } else {
            return null;
        }
    }

    public void storeCachedMultiDrawBatch(CommandList commands, BatchCacheParams params, CachedBatch batch) {
        this.retireStaleBatches(commands);

        if (params.equals(firstBatchParams) || firstBatchParams == null) {
            if (firstCachedBatch != null) {
                this.discardCachedBatch(commands, firstCachedBatch);
            }
            firstBatchParams = params;
            firstCachedBatch = batch;
        } else {
            if (secondCachedBatch != null) {
                this.discardCachedBatch(commands, secondCachedBatch);
            }
            secondBatchParams = params;
            secondCachedBatch = batch;
        }
    }

    public void invalidateCachedBatches() {
        this.cachedBatchesStale = true;
        this.drawRevision++;
    }

    /** Shared by the CPU batch cache and the per-pass compute walk, including index borrows and arena rebases. */
    public long drawRevision() {
        return this.drawRevision;
    }

    private void retireStaleBatches(CommandList commands) {
        if (!this.cachedBatchesStale) {
            return;
        }

        if (firstCachedBatch != null) {
            this.discardCachedBatch(commands, firstCachedBatch);
            firstCachedBatch = null;
        }
        if (secondCachedBatch != null) {
            this.discardCachedBatch(commands, secondCachedBatch);
            secondCachedBatch = null;
        }
        firstBatchParams = null;
        secondBatchParams = null;
        this.cachedBatchesStale = false;
    }

    /**
     * {@return the buffer of a discarded batch for a new batch to upload into, or {@code null} when none is held}
     */
    public @Nullable GlMutableBuffer takeSpareBatchBuffer(CommandList commands) {
        this.retireStaleBatches(commands);
        return this.batchBufferRecycler.take();
    }

    /**
     * Discards the cached batch of {@code params} ahead of its rebuild so that the new batch can take over its
     * buffer. The params stay in place, so {@link #storeCachedMultiDrawBatch} puts the new batch in the same slot.
     */
    public void retireCachedMultiDrawBatch(CommandList commands, BatchCacheParams params) {
        this.retireStaleBatches(commands);

        if (params.equals(firstBatchParams)) {
            if (firstCachedBatch != null) {
                this.discardCachedBatch(commands, firstCachedBatch);
                firstCachedBatch = null;
            }
        } else if (params.equals(secondBatchParams)) {
            if (secondCachedBatch != null) {
                this.discardCachedBatch(commands, secondCachedBatch);
                secondCachedBatch = null;
            }
        }
    }

    private void discardCachedBatch(CommandList commands, CachedBatch batch) {
        if (retirement != null) {
            batch.detachBuffers(retirement::retire);
        } else if (EmbeddiumRuntimeOptions.reuseIndirectTerrainBuffers()) {
            batch.detachBuffers(buffer -> this.batchBufferRecycler.retire(buffer, commands::deleteBuffer));
        }
        batch.delete(commands);
    }

    public void delete(CommandList commands) {
        if (captureMeshes != null) Arrays.fill(captureMeshes, null);
        if (retirement != null) {
            try (var cleanup = new TerrainCleanup()) {
                if (firstCachedBatch != null) cleanup.run(() -> discardCachedBatch(commands, firstCachedBatch));
                if (secondCachedBatch != null) cleanup.run(() -> discardCachedBatch(commands, secondCachedBatch));
                firstCachedBatch = secondCachedBatch = null;
                firstBatchParams = secondBatchParams = null;
                cleanup.run(this::releaseAllSectionMeta);
                cleanup.run(this::releaseRows);
            }
            return;
        }
        if (firstCachedBatch != null) {
            firstCachedBatch.delete(commands);
            firstCachedBatch = null;
        }
        if (secondCachedBatch != null) {
            secondCachedBatch.delete(commands);
            secondCachedBatch = null;
        }
        firstBatchParams = null;
        secondBatchParams = null;
        this.batchBufferRecycler.drain(commands::deleteBuffer);

        this.releaseAllSectionMeta();
        this.releaseRows();
    }

    private void releaseRows() {
        this.drawRevision++;
        for (var allocation : this.allocations) {
            if (allocation != null) {
                release(allocation);
            }
        }

        for (var allocation : this.indexAllocations) {
            if (allocation != null) {
                release(allocation);
            }
        }

        Arrays.fill(this.allocations, null);
        Arrays.fill(this.indexAllocations, null);
        if (terrainRows != null) Arrays.fill(terrainRows, null);
        if (viewRows != null) Arrays.fill(viewRows, null);
        if (drawRanges != null) Arrays.fill(drawRanges, null);

        this.storageStrategy.freeHeap(this.pMeshDataArray);

        this.numAllocations = 0;
    }

    /**
     * Retires every mirror slot this storage still holds.
     */
    private void releaseAllSectionMeta() {
        if (retirement != null) {
            GpuCulling.sectionMeta().releaseOwner(this);
            return;
        }
        int[] cache = this.slotCache;
        RenderRegion region = this.region;

        if (cache == null || region == null) {
            return;
        }

        for (int localSectionIndex = 0; localSectionIndex < cache.length; localSectionIndex++) {
            if (cache[localSectionIndex] < 0) {
                continue;
            }

            cache[localSectionIndex] = -1;
            GpuCulling.sectionMeta()
                    .remove(this.passIndex, region.getOriginX(), region.getOriginY(), region.getOriginZ(),
                            localSectionIndex);
        }
    }
}
