package dhj.embeddedt.embeddium.impl.render.chunk.map;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainColumns;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class ChunkTracker implements ClientChunkEventListener {
    private final Long2IntOpenHashMap chunkStatus = new Long2IntOpenHashMap();
    private final LongOpenHashSet chunkReady = new LongOpenHashSet();

    private final Set<Subscription> subscriptions = new ReferenceOpenHashSet<>();

    private int requiredNeighborRadius;
    private TerrainColumnsImpl trackedColumns;

    public ChunkTracker() {
        this(1);
    }

    /**
     * Constructs a new chunk tracker.
     * @param requiredNeighborRadius the radius of chunks around a given chunk that must be available before the chunk
     *                               itself is considered loaded (0 requires no chunks to be loaded, 1 requires
     *                               all adjacent chunks). Note that a radius of 0 is guaranteed to produce incorrect
     *                               rendering of the edge chunks for blocks that rely on data from the adjacent chunk
     *                               (e.g. fences, fluids). Vanilla handles this by updating the chunks again as
     *                               neighbors load, but this wastes CPU time and looks bad
     */
    public ChunkTracker(int requiredNeighborRadius) {
        if (requiredNeighborRadius < 0) {
            throw new IllegalArgumentException("requiredNeighborRadius must be nonnegative");
        }
        this.requiredNeighborRadius = requiredNeighborRadius;
    }

    /**
     * Returns how many chunk rings around a chunk must be loaded before the tracker publishes that chunk as ready.
     *
     * <p>An installed source may supply inputs beyond the loaded chunk boundary.</p>
     *
     * @return the current required neighbor radius (0 when chunks are published as soon as they load)
     */
    public synchronized int getRequiredNeighborRadius() {
        return this.trackedColumns == null ? this.requiredNeighborRadius : this.trackedColumns.radius;
    }

    /**
     * Takes exclusive ownership of the world's column registrations at the given neighbor
     * radius. Existing column status is cleared and coordinate-only events are ignored
     * until the registration closes. The source can register columns after this method
     * returns and will be called when the world next reconciles its loaded columns.
     */
    public synchronized TerrainColumns track(TerrainColumns.Source source, int radius) {
        Objects.requireNonNull(source, "source");
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be nonnegative");
        }
        if (this.trackedColumns != null) {
            throw new IllegalStateException("Terrain columns already have a source");
        }

        TerrainColumnsImpl columns = new TerrainColumnsImpl(source, radius);
        this.clearReadyChunks();
        this.chunkStatus.clear();
        for (Subscription subscription : this.subscriptions) {
            subscription.sealOrdinaryEvents();
        }

        this.trackedColumns = columns;
        return columns;
    }

    public synchronized void setRequiredNeighborRadius(int radius) {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be nonnegative");
        }
        if (this.trackedColumns != null) {
            this.requiredNeighborRadius = radius;
            return;
        }
        if (this.requiredNeighborRadius == radius) {
            return;
        }
        boolean fullUpdate = radius > this.requiredNeighborRadius;
        if (fullUpdate) {
            this.clearReadyChunks();
        }
        this.requiredNeighborRadius = radius;
        var trackedChunksIterator = this.chunkStatus.keySet().iterator();
        while (trackedChunksIterator.hasNext()) {
            long pos = trackedChunksIterator.nextLong();
            if (!fullUpdate && this.chunkReady.contains(pos)) {
                continue;
            }
            var x = PositionUtil.unpackChunkX(pos);
            var z = PositionUtil.unpackChunkZ(pos);
            this.updateMerged(x, z);
        }
    }

    @Override
    public void updateMapCenter(int chunkX, int chunkZ) {

    }

    @Override
    public void updateLoadDistance(int loadDistance) {

    }

    @Override
    public synchronized void onChunkStatusAdded(int x, int z, int flags) {
        if (this.trackedColumns != null) {
            return;
        }
        var key = PositionUtil.packChunk(x, z);

        var prev = this.chunkStatus.get(key);
        var cur = prev | flags;

        if (prev == cur) {
            return;
        }

        this.chunkStatus.put(key, cur);

        this.updateNeighbors(x, z);
    }

    @Override
    public synchronized void onChunkStatusRemoved(int x, int z, int flags) {
        if (this.trackedColumns != null) {
            return;
        }
        var key = PositionUtil.packChunk(x, z);

        var prev = this.chunkStatus.get(key);
        int cur = prev & ~flags;

        if (prev == cur) {
            return;
        }

        if (cur == this.chunkStatus.defaultReturnValue()) {
            this.chunkStatus.remove(key);
        } else {
            this.chunkStatus.put(key, cur);
        }

        this.updateNeighbors(x, z);
    }

    /**
     * Reconciles the tracked state with the chunks actually loaded by the world.
     *
     * The normal load/unload event stream can miss transitions (e.g. chunk data written to a
     * chunk the tracker never saw load, or mods mutating the world's chunk map directly),
     * which leaves the tracker permanently out of sync with no way to recover: affected chunks
     * never satisfy the neighbor-readiness gate and are never published to subscribers. This
     * method diffs the tracked set against the world's authoritative loaded set and replays
     * the difference through the regular event methods, so neighbor-readiness gating and
     * subscription notifications behave exactly as if the events had arrived normally.
     *
     * @param actuallyLoadedChunkKeys packed coordinates of the chunks currently loaded in the
     *                                world; not modified by this method
     */
    public synchronized void reconcile(LongSet actuallyLoadedChunkKeys) {
        if (this.trackedColumns != null) {
            this.trackedColumns.source.reconcile();
            return;
        }
        int unknown = this.chunkStatus.defaultReturnValue();

        // Collect the diff first: replaying the events mutates chunkStatus, which must not
        // happen while either set is being iterated.
        LongArrayList missingFromTracker = null;
        var loadedIterator = actuallyLoadedChunkKeys.iterator();
        while (loadedIterator.hasNext()) {
            long key = loadedIterator.nextLong();
            if (this.chunkStatus.get(key) == unknown) {
                if (missingFromTracker == null) {
                    missingFromTracker = new LongArrayList();
                }
                missingFromTracker.add(key);
            }
        }

        LongArrayList missingFromWorld = null;
        var trackedIterator = this.chunkStatus.keySet().iterator();
        while (trackedIterator.hasNext()) {
            long key = trackedIterator.nextLong();
            if (!actuallyLoadedChunkKeys.contains(key)) {
                if (missingFromWorld == null) {
                    missingFromWorld = new LongArrayList();
                }
                missingFromWorld.add(key);
            }
        }

        if (missingFromTracker != null) {
            final var size = missingFromTracker.size();
            final var array = missingFromTracker.elements();
            for (int i = 0; i < size; i++) {
                long key = array[i];
                this.onChunkStatusAdded(PositionUtil.unpackChunkX(key), PositionUtil.unpackChunkZ(key), ChunkStatus.FLAG_ALL);
            }
        }

        if (missingFromWorld != null) {
            final var size = missingFromWorld.size();
            final var array = missingFromWorld.elements();
            for (int i = 0; i < size; i++) {
                long key = array[i];
                this.onChunkStatusRemoved(PositionUtil.unpackChunkX(key), PositionUtil.unpackChunkZ(key), ChunkStatus.FLAG_ALL);
            }
        }
    }

    private void updateNeighbors(int x, int z) {
        int r = this.requiredNeighborRadius;
        for (int ox = -r; ox <= r; ox++) {
            for (int oz = -r; oz <= r; oz++) {
                this.updateMerged(ox + x, oz + z);
            }
        }
    }

    private void updateMerged(int x, int z) {
        long key = PositionUtil.packChunk(x, z);

        int r = this.requiredNeighborRadius;
        int flags = this.chunkStatus.get(key);

        for (int ox = -r; ox <= r; ox++) {
            for (int oz = -r; oz <= r; oz++) {
                flags &= this.chunkStatus.get(PositionUtil.packChunk(ox + x, oz + z));
            }
        }

        if (flags == ChunkStatus.FLAG_ALL) {
            if (this.chunkReady.add(key)) {
                this.publishChunkAdded(key);
            }
        } else {
            if (this.chunkReady.remove(key)) {
                this.publishChunkRemoved(key);
            }
        }
    }

    private void publishChunkAdded(long key) {
        for (Subscription subscription : this.subscriptions) {
            subscription.onChunkAdded(key);
        }
    }

    private void publishChunkRemoved(long key) {
        for (Subscription subscription : this.subscriptions) {
            subscription.onChunkRemoved(key);
        }
    }

    private void clearReadyChunks() {
        var iterator = this.chunkReady.iterator();
        while (iterator.hasNext()) {
            long key = iterator.nextLong();
            if (this.trackedColumns == null) {
                this.publishChunkRemoved(key);
            } else {
                this.publishOrderedEvent(key, false);
            }
        }
        this.chunkReady.clear();
    }

    private void publishOrderedEvent(long key, boolean load) {
        if (!this.subscriptions.isEmpty()) {
            ColumnEvent event = new ColumnEvent(key, load);
            for (Subscription subscription : this.subscriptions) {
                subscription.addOrderedEvent(event);
            }
        }
    }

    private final class TerrainColumnsImpl implements TerrainColumns {
        private final int radius;
        private final boolean retainReadyCenter;
        private Long2ObjectOpenHashMap<Object> generations = new Long2ObjectOpenHashMap<>();
        private Source source;

        private TerrainColumnsImpl(Source source, int radius) {
            this.source = source;
            this.radius = radius;
            this.retainReadyCenter = source.retainReadyCenter();
        }

        @Override
        public boolean replace(int x, int z, Object expected, Object generation, int flags) {
            if ((flags & ~ChunkStatus.FLAG_ALL) != 0 || (generation == null && flags != 0)) {
                throw new IllegalArgumentException("Invalid terrain column flags");
            }

            synchronized (ChunkTracker.this) {
                long key = PositionUtil.packChunk(x, z);
                if (trackedColumns != this || this.generations.get(key) != expected) {
                    return false;
                }

                int previousFlags = chunkStatus.get(key);
                if (expected == generation && previousFlags == flags) {
                    return true;
                }
                if (expected != generation) {
                    if (chunkReady.remove(key)) {
                        publishOrderedEvent(key, false);
                    }
                    if (generation == null) {
                        this.generations.remove(key);
                    } else {
                        this.generations.put(key, generation);
                    }
                }

                if (flags == 0) {
                    chunkStatus.remove(key);
                } else {
                    chunkStatus.put(key, flags);
                }

                this.updateReady(x, z);
                if (previousFlags != ChunkStatus.FLAG_ALL || flags != ChunkStatus.FLAG_ALL) {
                    this.updateAdjacentCenters(x, z);
                }
                return true;
            }
        }

        @Override
        public void inputChanged(int x, int z) {
            synchronized (ChunkTracker.this) {
                if (trackedColumns == this) {
                    this.updateAdjacentCenters(x, z);
                }
            }
        }

        @Override
        public void close() {
            synchronized (ChunkTracker.this) {
                if (trackedColumns == this) {
                    clearReadyChunks();
                    chunkStatus.clear();
                    this.generations = null;
                    this.source = null;
                    trackedColumns = null;
                }
            }
        }

        private void updateAdjacentCenters(int x, int z) {
            for (int dx = -this.radius; dx <= this.radius; dx++) {
                for (int dz = -this.radius; dz <= this.radius; dz++) {
                    if (dx != 0 || dz != 0) {
                        this.updateReady(x + dx, z + dz);
                    }
                }
            }
        }

        private void updateReady(int x, int z) {
            long key = PositionUtil.packChunk(x, z);
            if (chunkStatus.get(key) == ChunkStatus.FLAG_ALL
                    && (this.retainReadyCenter && chunkReady.contains(key) || this.neighborsReady(x, z))) {
                if (chunkReady.add(key)) {
                    publishOrderedEvent(key, true);
                }
            } else if (chunkReady.remove(key)) {
                publishOrderedEvent(key, false);
            }
        }

        private boolean neighborsReady(int x, int z) {
            for (int dx = -this.radius; dx <= this.radius; dx++) {
                for (int dz = -this.radius; dz <= this.radius; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    int neighborX = x + dx;
                    int neighborZ = z + dz;
                    if (chunkStatus.get(PositionUtil.packChunk(neighborX, neighborZ)) != ChunkStatus.FLAG_ALL
                            && !this.source.supplies(x, z, neighborX, neighborZ)) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    public synchronized LongCollection getReadyChunks() {
        return LongSets.unmodifiable(new LongOpenHashSet(this.chunkReady));
    }

    /**
     * Creates an independent event stream for one renderer.
     */
    public synchronized Subscription subscribe() {
        Subscription subscription = new Subscription(this);
        this.subscriptions.add(subscription);
        return subscription;
    }

    private synchronized LongCollection snapshotReadyChunks(Subscription subscription) {
        this.requireSubscribed(subscription);
        subscription.clearPendingEvents();
        return LongSets.unmodifiable(new LongOpenHashSet(this.chunkReady));
    }

    private synchronized @Nullable PendingEvents drainEvents(Subscription subscription) {
        this.requireSubscribed(subscription);
        if (subscription.orderedEvents == null && subscription.unloadQueue.isEmpty()
                && subscription.loadQueue.isEmpty()) return null;
        PendingEvents events = new PendingEvents(
            subscription.orderedEvents,
            subscription.unloadQueue.isEmpty() ? LongSets.EMPTY_SET : new LongOpenHashSet(subscription.unloadQueue),
            subscription.loadQueue.isEmpty() ? LongSets.EMPTY_SET : new LongOpenHashSet(subscription.loadQueue)
        );
        subscription.clearPendingEvents();
        return events;
    }

    private synchronized void unsubscribe(Subscription subscription) {
        this.requireSubscribed(subscription);
        this.subscriptions.remove(subscription);
        subscription.clearPendingEvents();
        subscription.subscribed = false;
    }

    private void requireSubscribed(Subscription subscription) {
        if (subscription.owner != this || !subscription.subscribed || !this.subscriptions.contains(subscription)) {
            throw new IllegalStateException("Chunk tracker subscription is not active");
        }
    }

    private record PendingEvents(@Nullable List<ColumnEvent> ordered, LongCollection unloads, LongCollection loads) {
    }

    private record ColumnEvent(long key, boolean load) {
    }

    /**
     * Holds pending chunk events for exactly one world renderer.
     */
    public static final class Subscription {
        private final ChunkTracker owner;
        private final LongSet unloadQueue = new LongOpenHashSet();
        private final LongSet loadQueue = new LongOpenHashSet();
        private List<ColumnEvent> orderedEvents;
        private boolean subscribed = true;

        private Subscription(ChunkTracker owner) {
            this.owner = owner;
        }

        private void onChunkAdded(long key) {
            if (!this.unloadQueue.remove(key)) {
                this.loadQueue.add(key);
            }
        }

        private void onChunkRemoved(long key) {
            if (!this.loadQueue.remove(key)) {
                this.unloadQueue.add(key);
            }
        }

        private void addOrderedEvent(ColumnEvent event) {
            if (this.orderedEvents == null) {
                this.orderedEvents = new ArrayList<>();
            }
            this.orderedEvents.add(event);
        }

        private void sealOrdinaryEvents() {
            var unloads = this.unloadQueue.iterator();
            while (unloads.hasNext()) {
                this.addOrderedEvent(new ColumnEvent(unloads.nextLong(), false));
            }
            this.unloadQueue.clear();
            var loads = this.loadQueue.iterator();
            while (loads.hasNext()) {
                this.addOrderedEvent(new ColumnEvent(loads.nextLong(), true));
            }
            this.loadQueue.clear();
        }

        private void clearPendingEvents() {
            this.orderedEvents = null;
            this.unloadQueue.clear();
            this.loadQueue.clear();
        }

        /**
         * Captures the owner's complete ready set and discards events already represented by that snapshot.
         */
        public LongCollection snapshotReadyChunks() {
            return this.owner.snapshotReadyChunks(this);
        }

        /**
         * Delivers this renderer's pending events without consuming another renderer's stream.
         * A registered source can produce several ordered transitions for the same coordinates.
         */
        public void forEachEvent(ChunkEventHandler loadEventHandler, ChunkEventHandler unloadEventHandler) {
            PendingEvents events = this.owner.drainEvents(this);
            if (events == null) return;
            if (events.ordered != null) {
                for (int i = 0; i < events.ordered.size(); i++) {
                    var event = events.ordered.get(i);
                    ChunkEventHandler handler = event.load ? loadEventHandler : unloadEventHandler;
                    handler.apply(PositionUtil.unpackChunkX(event.key), PositionUtil.unpackChunkZ(event.key));
                }
            }
            if (!events.unloads.isEmpty()) forEachChunk(events.unloads, unloadEventHandler);
            if (!events.loads.isEmpty()) forEachChunk(events.loads, loadEventHandler);
        }

        /**
         * Stops event delivery and releases this subscription from its owner.
         */
        public void unsubscribe() {
            this.owner.unsubscribe(this);
        }
    }

    public static void forEachChunk(LongCollection queue, ChunkEventHandler handler) {
        var iterator = queue.iterator();

        while (iterator.hasNext()) {
            var pos = iterator.nextLong();

            var x = PositionUtil.unpackChunkX(pos);
            var z = PositionUtil.unpackChunkZ(pos);

            handler.apply(x, z);
        }
    }

    public interface ChunkEventHandler {
        void apply(int x, int z);
    }
}
