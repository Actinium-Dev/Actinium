package dhj.embeddedt.embeddium.impl.render.chunk.region;

import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import lombok.Getter;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import dhj.embeddedt.embeddium.impl.gl.arena.PendingUpload;
import dhj.embeddedt.embeddium.impl.gl.arena.TerrainRetirement;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.gl.texture.GlBufferTexture;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainCleanup;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.culling.RenderPassIndex;
import dhj.embeddedt.embeddium.impl.common.util.MathUtil;
import org.jetbrains.annotations.Nullable;

import java.util.*;

public class RenderRegion {
    public static final int REGION_WIDTH = 8;
    public static final int REGION_HEIGHT = 4;
    public static final int REGION_LENGTH = 8;

    public static final int REGION_BLOCK_WIDTH = REGION_WIDTH * 16;
    public static final int REGION_BLOCK_HEIGHT = REGION_HEIGHT * 16;
    public static final int REGION_BLOCK_LENGTH = REGION_LENGTH * 16;

    private static final int REGION_WIDTH_M = RenderRegion.REGION_WIDTH - 1;
    private static final int REGION_HEIGHT_M = RenderRegion.REGION_HEIGHT - 1;
    private static final int REGION_LENGTH_M = RenderRegion.REGION_LENGTH - 1;

    public static final int REGION_WIDTH_SH = Integer.bitCount(REGION_WIDTH_M);
    public static final int REGION_HEIGHT_SH = Integer.bitCount(REGION_HEIGHT_M);
    public static final int REGION_LENGTH_SH = Integer.bitCount(REGION_LENGTH_M);

    public static final int REGION_SIZE = REGION_WIDTH * REGION_HEIGHT * REGION_LENGTH;

    static {
        if(!MathUtil.isPowerOfTwo(REGION_WIDTH) || !MathUtil.isPowerOfTwo(REGION_HEIGHT) || !MathUtil.isPowerOfTwo(REGION_LENGTH)) {
            throw new IllegalStateException("Region width/height/length are not powers of two");
        }
    }

    private static final int MINIMUM_GEOMETRY_ARENA_BYTES = 512 * 1024;
    private static final int MINIMUM_INDEX_ARENA_BYTES = 64 * 1024;

    private final StagingBuffer stagingBuffer;

    /**
     * Element size shared by the region's geometry pages. Each element holds whole primitives for every pass.
     */
    private final int commonVertexStride;
    private final long maxGeometryBytes;

    private final int x, y, z;

    @Getter
    private final int id;

    private final RenderSection[] sections = new RenderSection[RenderRegion.REGION_SIZE];
    private final byte[] visualFlags = new byte[REGION_SIZE];
    private int visualSections;
    @Getter
    private final long[] sectionLoadTimes = new long[RenderRegion.REGION_SIZE];
    @Getter
    private long newestSectionLoadTime;

    private int sectionCount;

    // The terrain API retains a live key set. Vintage fastutil's array map returns a snapshot.
    private final Map<TerrainRenderPass, SectionRenderDataStorage> sectionRenderData = new Reference2ReferenceOpenHashMap<>();

    private @Nullable DeviceResources resources;
    private @Nullable TerrainRetirement terrainRetirement;
    private @Nullable Set<TerrainRenderPass> terrainPassKeys;
    private static final TerrainRenderPass[] NO_PASSES = new TerrainRenderPass[0];
    private volatile TerrainRenderPass[] terrainPasses = NO_PASSES;

    /**
     * Incremented each time the set of render passes in the region is changed.
     */
    @Getter
    private int passSetUpdateCount = 0;

    /**
     * Incremented each time the built data of any section in this region changes, or a section is added to or
     * removed from the region. Consumers that derive per-region state from section data can compare this against a
     * cached value to skip recomputation.
     */
    @Getter
    private int dataRevision = 0;

    RenderRegion(int x, int y, int z, int id, StagingBuffer stagingBuffer, int commonVertexStride) {
        this(x, y, z, id, stagingBuffer, commonVertexStride, Long.MAX_VALUE);
    }

    RenderRegion(int x, int y, int z, int id, StagingBuffer stagingBuffer, int commonVertexStride, long maxGeometryBytes) {
        this.x = x;
        this.y = y;
        this.z = z;

        this.id = id;
        this.stagingBuffer = stagingBuffer;
        this.commonVertexStride = commonVertexStride;
        this.maxGeometryBytes = maxGeometryBytes;
    }

    public static long key(int x, int y, int z) {
        // 128-block regions need 19 bits per horizontal axis. The remaining 26 cover all int block heights.
        return ((long) x << 45) | ((z & 0x7FFFFL) << 26) | (y & 0x3FFFFFFL);
    }

    public int getChunkX() {
        return this.x << REGION_WIDTH_SH;
    }

    public int getChunkY() {
        return this.y << REGION_HEIGHT_SH;
    }

    public int getChunkZ() {
        return this.z << REGION_LENGTH_SH;
    }

    public int getOriginX() {
        return this.getChunkX() << 4;
    }

    public int getOriginY() {
        return this.getChunkY() << 4;
    }

    public int getOriginZ() {
        return this.getChunkZ() << 4;
    }

    public int getCenterX() {
        return (this.getChunkX() + REGION_WIDTH / 2) << 4;
    }

    public int getCenterY() {
        return (this.getChunkY() + REGION_HEIGHT / 2) << 4;
    }

    public int getCenterZ() {
        return (this.getChunkZ() + REGION_LENGTH / 2) << 4;
    }

    public void delete(CommandList commandList) {
        if (this.terrainRetirement != null) {
            try (var cleanup = new TerrainCleanup()) {
                for (var storage : this.sectionRenderData.values()) cleanup.run(() -> storage.delete(commandList));
                if (!this.sectionRenderData.isEmpty()) {
                    this.sectionRenderData.clear();
                    this.passSetChanged();
                }
                if (this.resources != null) {
                    cleanup.run(() -> this.resources.delete(commandList));
                    this.resources = null;
                }
                Arrays.fill(this.sections, null);
                Arrays.fill(this.sectionLoadTimes, 0);
            }
            return;
        }
        for (var storage : this.sectionRenderData.values()) {
            storage.delete(commandList);
        }

        if (!this.sectionRenderData.isEmpty()) {
            this.sectionRenderData.clear();
            this.passSetChanged();
        }

        if (this.resources != null) {
            this.resources.delete(commandList);
            this.resources = null;
        }

        Arrays.fill(this.sections, null);
        Arrays.fill(this.sectionLoadTimes, 0);
    }

    public boolean isEmpty() {
        return this.sectionCount == 0;
    }

    public void onSectionDataChanged() {
        this.dataRevision++;
    }

    public SectionRenderDataStorage getStorage(TerrainRenderPass pass) {
        return this.sectionRenderData.get(pass);
    }

    void setTerrainRetirement(TerrainRetirement retirement) {
        if (this.terrainRetirement != null || this.resources != null || !this.sectionRenderData.isEmpty()) {
            throw new IllegalStateException("Terrain retirement must be attached once before region resources are created");
        }
        this.terrainRetirement = retirement;
        this.terrainPassKeys = Collections.unmodifiableSet(this.sectionRenderData.keySet());
    }

    public @Nullable TerrainRetirement terrainRetirement() {
        return this.terrainRetirement;
    }

    public SectionRenderDataStorage createStorage(TerrainRenderPass pass, RenderPassConfiguration<?> renderPassConfiguration) {
        var storage = this.sectionRenderData.get(pass);
        if (storage == null) {
            storage = allocateStorage(pass, renderPassConfiguration);
            publishStorage(pass, storage);
        }
        return storage;
    }

    /** A transaction can validate a new pass without exposing it through the region's live pass set. */
    SectionRenderDataStorage allocateStorage(TerrainRenderPass pass, RenderPassConfiguration<?> configuration) {
        boolean pulled = pass.vertexFetchMode().isPulled();
        int stride = pulled ? pass.bytesPerPrimitive() : pass.vertexType().getVertexFormat().getStride();
        if (this.commonVertexStride % stride != 0) {
            throw new IllegalStateException("Pass " + pass + " record size " + stride
                + " does not divide the region geometry stride " + this.commonVertexStride);
        }
        var primitive = configuration.getPrimitiveTypeForPass(pass);
        int verticesPerRecord = pulled ? primitive.getVerticesPerPrimitive() : 1;
        int passIndex = RenderPassIndex.indexOf(pass);
        return new SectionRenderDataStorage(primitive, pass.isSorted(),
            this.commonVertexStride / stride * verticesPerRecord, this, passIndex);
    }

    void publishStorage(TerrainRenderPass pass, SectionRenderDataStorage storage) {
        this.sectionRenderData.put(pass, storage);
        passSetChanged();
    }

    void withdrawStorage(TerrainRenderPass pass, SectionRenderDataStorage storage) {
        if (this.sectionRenderData.remove(pass, storage)) passSetChanged();
    }

    private void passSetChanged() {
        if (terrainPassKeys != null) {
            // Search readers can finish using the old array while a render-thread upload replaces the set.
            terrainPasses = sectionRenderData.isEmpty() ? NO_PASSES
                : sectionRenderData.keySet().toArray(new TerrainRenderPass[sectionRenderData.size()]);
        }
        passSetUpdateCount++;
    }

    /** The public key set remains live. Internal searches need only the current pass identities. */
    public void collectPasses(Set<TerrainRenderPass> destination) {
        var keys = getPasses();
        if (keys != terrainPassKeys) {
            destination.addAll(keys);
            return;
        }
        for (var pass : terrainPasses) destination.add(pass);
    }

    public boolean hasSortedPass() {
        var keys = getPasses();
        if (keys == terrainPassKeys) {
            for (var pass : terrainPasses) if (pass.isSorted()) return true;
        } else {
            for (var pass : keys) if (pass.isSorted()) return true;
        }
        return false;
    }

    public void removeEmptyStorages(CommandList commandList) {
        if (this.sectionRenderData.isEmpty()) {
            return;
        }

        int before = sectionRenderData.size();
        try {
            sectionRenderData.values().removeIf(storage -> {
                if (!storage.isEmpty()) return false;
                storage.delete(commandList);
                return true;
            });
        } finally {
            if (sectionRenderData.size() != before) passSetChanged();
        }
    }

    public void removeMeshes(int sectionIndex) {
        if (this.sectionRenderData.isEmpty()) {
            return;
        }
        for (var storage : this.sectionRenderData.values()) {
            storage.removeMeshes(sectionIndex);
        }
    }

    public boolean hasSectionsInPass(TerrainRenderPass pass) {
        return this.sectionRenderData.containsKey(pass);
    }

    public Set<TerrainRenderPass> getPasses() {
        return this.terrainPassKeys == null ? this.sectionRenderData.keySet() : this.terrainPassKeys;
    }

    public void refresh(CommandList commandList) {
        if (this.resources != null) {
            this.resources.deleteTessellations(commandList);
            this.resources.deleteGeometryTextures();
        }

        for (var storage : this.sectionRenderData.values()) {
            storage.onBufferResized();
        }
    }

    /** A managed arena relocates its live segments before the renderer can rebase every pass. */
    public boolean pendingTerrainRebase() {
        return resources != null && resources.buffersMoved;
    }

    void refreshAfterTerrainUpload(CommandList commands) {
        var resources = this.resources;
        if (resources != null && resources.buffersMoved) {
            this.refresh(commands);
            this.onSectionDataChanged();
            resources.buffersMoved = false;
        }
    }

    /**
     * Drops the cached batches of every pass, because the buffers they draw from are gone or moved.
     */
    private void invalidateCachedBatches() {
        for (var storage : this.sectionRenderData.values()) {
            storage.invalidateCachedBatches();
        }
    }

    public void addSection(RenderSection section) {
        var sectionIndex = section.getSectionIndex();
        var prev = this.sections[sectionIndex];

        if (prev != null) {
            throw new IllegalStateException("Section has already been added to the region");
        }

        this.sections[sectionIndex] = section;
        this.updateVisualFlags(section, section.getVisualsServiceFlags());
        this.sectionLoadTimes[sectionIndex] = 0;
        this.sectionCount++;
        this.dataRevision++;
    }

    public void removeSection(RenderSection section) {
        var sectionIndex = section.getSectionIndex();
        var prev = this.sections[sectionIndex];

        if (prev == null) {
            throw new IllegalStateException("Section was not loaded within the region");
        } else if (prev != section) {
            throw new IllegalStateException("Tried to remove the wrong section");
        }

        for (var storage : this.sectionRenderData.values()) {
            storage.removeMeshes(sectionIndex);
        }

        this.updateVisualFlags(section, 0);
        this.sections[sectionIndex] = null;
        this.sectionLoadTimes[sectionIndex] = 0;
        this.sectionCount--;
        this.dataRevision++;
    }

    /** The render thread can reject empty slots without visiting the section objects in a captured search. */
    public void updateVisualFlags(RenderSection section, int flags) {
        int index = section.getSectionIndex();
        if (this.sections[index] != section) return;
        int previous = this.visualFlags[index];
        if (previous == flags) return;
        if (previous == 0) this.visualSections++;
        if (flags == 0) this.visualSections--;
        this.visualFlags[index] = (byte) flags;
    }

    public boolean hasVisualSections() {
        return this.visualSections != 0;
    }

    public int visualFlags(int index) {
        return this.visualFlags[index] & 0xff;
    }

    public void updateSectionLoadTime(RenderSection section) {
        long timestamp = System.nanoTime();
        this.sectionLoadTimes[section.getSectionIndex()] = timestamp;
        this.newestSectionLoadTime = timestamp;
    }

    @Nullable
    public RenderSection getSection(int id) {
        return this.sections[id];
    }

    /**
     * {@return the device resources of this region, or {@code null} while the region holds no uploaded geometry} Every
     * pass of the region shares these resources.
     */
    @Nullable
    public DeviceResources getResources() {
        return this.resources;
    }

    public boolean hasMultipleGeometryPages() {
        return this.resources != null && this.resources.getGeometryPageCount() > 1;
    }

    public DeviceResources createResources(CommandList commandList) {
        if (this.resources == null) {
            this.resources = new DeviceResources(commandList, this.stagingBuffer, this.commonVertexStride,
                    this.maxGeometryBytes, this.terrainRetirement);
        }

        return this.resources;
    }

    public void update(CommandList commandList) {
        var resources = this.resources;

        if (resources == null) {
            return;
        }

        if (resources.shouldDelete()) {
            resources.delete(commandList);
            this.resources = null;
            this.invalidateCachedBatches();
        } else if (resources.deleteEmptyGeometryPages(commandList) | resources.deleteIndexArenaIfPossible(commandList)) {
            this.invalidateCachedBatches();
        }
    }

    public static class DeviceResources {
        private final List<GeometryPage> geometryPages = new ArrayList<>(1);
        private final StagingBuffer stagingBuffer;
        private final int stride;
        private final long maxGeometryBytes;
        private final @Nullable TerrainRetirement terrainRetirement;
        private final @Nullable Runnable markBuffersMoved;
        private boolean buffersMoved;
        private GlBufferArena indexArena;

        public DeviceResources(CommandList commandList, StagingBuffer stagingBuffer, int stride) {
            this(commandList, stagingBuffer, stride, Long.MAX_VALUE, null);
        }

        private DeviceResources(CommandList commandList, StagingBuffer stagingBuffer, int stride, long maxGeometryBytes,
                                @Nullable TerrainRetirement terrainRetirement) {
            this.stagingBuffer = stagingBuffer;
            this.stride = stride;
            this.maxGeometryBytes = maxGeometryBytes / stride * stride;
            this.terrainRetirement = terrainRetirement;
            this.markBuffersMoved = terrainRetirement != null ? () -> this.buffersMoved = true : null;
            this.addGeometryPage(commandList);
        }

        private GeometryPage addGeometryPage(CommandList commands) {
            var page = new GeometryPage(new GlBufferArena(commands, this.stride, MINIMUM_GEOMETRY_ARENA_BYTES,
                    this.maxGeometryBytes, this.stagingBuffer, this.terrainRetirement, this.markBuffersMoved));
            this.geometryPages.add(page);
            return page;
        }

        /** Uploads section meshes whole so each draw can address one geometry buffer. */
        public boolean uploadGeometry(CommandList commands, List<PendingUpload> queue) {
            for (var upload : queue) {
                if (upload.getLength() > this.maxGeometryBytes) {
                    throw new IllegalArgumentException("Section mesh exceeds the geometry page limit: "
                            + upload.getLength() + " > " + this.maxGeometryBytes + " bytes");
                }
            }
            boolean changed = false;
            for (int i = 0; i < this.geometryPages.size() && !queue.isEmpty(); i++) {
                changed |= this.geometryPages.get(i).arena.uploadAvailable(commands, queue);
            }
            while (!queue.isEmpty()) {
                changed |= this.addGeometryPage(commands).arena.uploadAvailable(commands, queue);
            }
            return changed;
        }

        public int getGeometryPageCount() {
            return this.geometryPages.size();
        }

        public GeometryPage getGeometryPage(int index) {
            return this.geometryPages.get(index);
        }

        public GeometryPage getGeometryPage(GlBufferArena arena) {
            for (var page : this.geometryPages) {
                if (page.arena == arena) return page;
            }
            throw new IllegalArgumentException("Geometry arena does not belong to this region");
        }

        public GlTessellation getTessellation(TerrainRenderPass.TessellationKey key) {
            return this.getGeometryPage(0).getTessellation(key);
        }

        public void updateTessellation(CommandList commands, TerrainRenderPass.TessellationKey key, GlTessellation tessellation) {
            this.getGeometryPage(0).updateTessellation(commands, key, tessellation);
        }

        public void deleteTessellations(CommandList commands) {
            for (var page : this.geometryPages) page.deleteTessellations(commands);
        }

        private void deleteGeometryTextures() {
            for (var page : this.geometryPages) page.deleteGeometryTexture();
        }

        public GlBuffer getVertexBuffer() {
            return this.getGeometryPage(0).getVertexBuffer();
        }

        public GlBuffer getIndexBuffer() {
            if (this.indexArena == null) {
                throw new IllegalStateException("Attempted to retrieve index buffer for a non-indexed region");
            }
            return this.indexArena.getBufferObject();
        }

        public void delete(CommandList commandList) {
            if (this.terrainRetirement != null) {
                try (var cleanup = new TerrainCleanup()) {
                    for (var page : this.geometryPages) {
                        cleanup.run(() -> page.deleteTessellations(commandList));
                        cleanup.run(page::deleteGeometryTexture);
                        cleanup.run(() -> page.arena.delete(commandList));
                    }
                    this.geometryPages.clear();
                    if (this.indexArena != null) cleanup.run(() -> this.indexArena.delete(commandList));
                }
                return;
            }
            for (var page : this.geometryPages) page.delete(commandList);
            this.geometryPages.clear();
            if (this.indexArena != null) {
                this.indexArena.delete(commandList);
            }
        }

        public GlBufferArena getGeometryArena() {
            return this.getGeometryPage(0).arena;
        }

        public GlBufferArena getIndexArena() {
            return this.indexArena;
        }

        public GlBufferArena getOrCreateIndexArena(CommandList commandList) {
            if (this.indexArena == null) {
                this.indexArena = new GlBufferArena(commandList, 4, MINIMUM_INDEX_ARENA_BYTES, Long.MAX_VALUE,
                        this.stagingBuffer, this.terrainRetirement, this.markBuffersMoved);
            }
            return this.indexArena;
        }

        public boolean shouldDelete() {
            for (var page : this.geometryPages) {
                if (!page.arena.isEmpty()) return false;
            }
            return true;
        }

        private boolean deleteEmptyGeometryPages(CommandList commands) {
            return this.geometryPages.removeIf(page -> {
                if (!page.arena.isEmpty()) return false;
                page.delete(commands);
                return true;
            });
        }

        /**
         * Releases the index arena when it holds no allocation any more. The tessellations of the sorted passes bind
         * that buffer, so they are dropped with it.
         *
         * @return whether the index arena was released
         */
        public boolean deleteIndexArenaIfPossible(CommandList commandList) {
            if (this.indexArena == null || !this.indexArena.isEmpty()) {
                return false;
            }

            this.deleteTessellations(commandList);
            this.indexArena.delete(commandList);
            this.indexArena = null;

            return true;
        }
    }

    /** Owns one vertex buffer and the views the terrain passes use to read it. */
    public static final class GeometryPage {
        private final GlBufferArena arena;
        private final Map<TerrainRenderPass.TessellationKey, GlTessellation> tessellations = new Object2ReferenceOpenHashMap<>();
        // Render-thread only. The map owns the views, including those shared by equal pass keys.
        private TerrainRenderPass.TessellationKey lastKey;
        private GlTessellation lastTessellation;
        private GlBufferTexture geometryTexture;

        private GeometryPage(GlBufferArena arena) {
            this.arena = arena;
        }

        public GlBufferArena getArena() {
            return this.arena;
        }

        public GlBuffer getVertexBuffer() {
            return this.arena.getBufferObject();
        }

        public GlTessellation getTessellation(TerrainRenderPass.TessellationKey key) {
            if (key == this.lastKey && this.lastTessellation != null) return this.lastTessellation;
            var tessellation = this.tessellations.get(key);
            if (tessellation != null) {
                this.lastKey = key;
                this.lastTessellation = tessellation;
            }
            return tessellation;
        }

        private void forgetTessellation() {
            this.lastKey = null;
            this.lastTessellation = null;
        }

        public void updateTessellation(CommandList commands, TerrainRenderPass.TessellationKey key, GlTessellation tessellation) {
            this.forgetTessellation();
            try {
                var previous = this.tessellations.put(key, tessellation);
                if (previous != null) previous.delete(commands);
            } finally {
                // Deletion can re-enter a lookup, even when the backend throws.
                this.forgetTessellation();
            }
        }

        private void deleteTessellations(CommandList commands) {
            this.forgetTessellation();
            try {
                for (var tessellation : this.tessellations.values()) tessellation.delete(commands);
                this.tessellations.clear();
            } finally {
                this.forgetTessellation();
            }
        }

        public GlBufferTexture getOrCreateGeometryTexture() {
            if (this.geometryTexture == null) this.geometryTexture = new GlBufferTexture();
            return this.geometryTexture;
        }

        private void deleteGeometryTexture() {
            if (this.geometryTexture != null) {
                this.geometryTexture.delete();
                this.geometryTexture = null;
            }
        }

        private void delete(CommandList commands) {
            this.deleteTessellations(commands);
            this.deleteGeometryTexture();
            this.arena.delete(commands);
        }
    }
}
