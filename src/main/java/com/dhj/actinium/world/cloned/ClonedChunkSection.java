package com.dhj.actinium.world.cloned;

import com.dhj.actinium.world.WorldHeight;
import com.dhj.actinium.compat.fluidlogged.FluidStateStorage;
import com.dhj.actinium.compat.fluidlogged.FluidloggedCompat;
import com.dhj.actinium.world.WorldSlice;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import it.unimi.dsi.fastutil.shorts.Short2ObjectMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import lombok.Getter;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

/**
 * An immutable snapshot of one chunk section for use off the main thread.
 *
 * <p>The snapshot owns an independent {@link ExtendedBlockStorage} copy rather than keeping the
 * live section's storage, so a block change made on the main thread while a chunk build is running
 * cannot alter the geometry the worker produces. Light arrays, the biome table and the tile entity
 * map are copied for the same reason. A section recycled through the cache's free pool is fully
 * re-initialized: {@link #init} refuses a section that is still referenced by a task or
 * still cached, and overwrites every copied array, so no data of a previous position survives.
 */
public class ClonedChunkSection {
    private static final int LIGHT_TYPE_COUNT = EnumSkyBlock.values().length;
    private static final ExtendedBlockStorage EMPTY_SECTION = new ExtendedBlockStorage(0, false);

    private static final int SECTION_BLOCK_COUNT = 16 * 16 * 16;

    /** Lazily built and shared; see {@link #getUnpackedFluidData()}. */
    private static volatile Object[] EMPTY_FLUID_STATES;

    private final Short2ObjectMap<TileEntity> blockEntities = new Short2ObjectOpenHashMap<>();
    private final World world;

    private ExtendedBlockStorage data;

    @Getter
    private @Nullable FluidStateStorage fluidData;

    /** Unpacked form of {@link #fluidData}; rebuilt after every {@link #init}. */
    private volatile Object[] unpackedFluidData;

    private final Biome[] biomeData = new Biome[16 * 16];
    private @Nullable ColumnBiomes columnBiomes;

    // Workers must never read the live light engine's mutable arrays.
    private final NibbleArray[] lightData = new NibbleArray[LIGHT_TYPE_COUNT];

    private long lastUsedTimestamp = Long.MAX_VALUE;

    private SectionPos sectionPos;

    private static final int CACHE_REFERENCE = 1;
    private static final int TASK_REFERENCE = 2;
    private static final AtomicIntegerFieldUpdater<ClonedChunkSection> OWNERSHIP =
            AtomicIntegerFieldUpdater.newUpdater(ClonedChunkSection.class, "ownership");

    // The low bit is the cache's reference; the other bits count task references.
    // Only the thread that changes the combined state to zero can recycle this section.
    private volatile int ownership;

    ClonedChunkSection(World world) {
        this.world = world;
    }

    public final boolean isUnowned() {
        return this.ownership == 0;
    }

    void retainForCache() {
        if (!OWNERSHIP.compareAndSet(this, 0, CACHE_REFERENCE)) {
            throw new IllegalStateException("Caching a live ClonedChunkSection: " + this.sectionPos);
        }
    }

    // The caller holds the cache's position-map lock, so the cache reference cannot be removed here.
    void retainForTask() {
        if ((this.ownership & CACHE_REFERENCE) == 0) {
            throw new IllegalStateException("Acquiring an uncached ClonedChunkSection: " + this.sectionPos);
        }
        OWNERSHIP.addAndGet(this, TASK_REFERENCE);
    }

    boolean releaseFromCache() {
        if ((this.ownership & CACHE_REFERENCE) == 0) {
            throw new IllegalStateException("Evicting an uncached ClonedChunkSection: " + this.sectionPos);
        }
        return OWNERSHIP.decrementAndGet(this) == 0;
    }

    boolean releaseFromTask() {
        int state;
        do {
            state = this.ownership;
            if (state < TASK_REFERENCE) {
                throw new IllegalStateException("Released a ClonedChunkSection more often than acquired: " + this.sectionPos);
            }
        } while (!OWNERSHIP.compareAndSet(this, state, state - TASK_REFERENCE));
        return state == TASK_REFERENCE;
    }

    /** One prepare call can create several snapshots of the same column at the same sea-level sample plane. */
    static final class ColumnBiomes {
        private Chunk chunk;
        private int sampleY;
        private Biome[] sampled;

        void copy(Chunk chunk, int sampleY, Biome[] target, World world, SectionPos pos) {
            if (this.chunk == chunk && this.sampleY == sampleY && chunk.x == pos.x() && chunk.z == pos.z()) {
                System.arraycopy(sampled, 0, target, 0, target.length);
            } else {
                sampleBiomes(target, world, pos.x(), pos.z(), sampleY);
                this.chunk = chunk.x == pos.x() && chunk.z == pos.z() ? chunk : null;
                this.sampleY = sampleY;
                this.sampled = target;
            }
        }
    }

    /** Keep the sampling context local to initialization. Cached snapshots never retain a live column. */
    void initForSlice(SectionPos pos, WorldHeight height, @Nullable ColumnBiomes biomes) {
        this.columnBiomes = biomes;
        try {
            init(pos, height);
        } finally {
            this.columnBiomes = null;
        }
    }

    /**
     * Fills this section with a fresh snapshot of the section at {@code pos}.
     *
     * @throws IllegalStateException when the section is still cached or still referenced by a task,
     *                               because overwriting it would corrupt an in-flight build
     */
    void init(SectionPos pos, WorldHeight height) {
        if (!this.isUnowned()) {
            throw new IllegalStateException("Reusing a live ClonedChunkSection: " + this.sectionPos);
        }

        Chunk chunk = this.world.getChunk(pos.x(), pos.z());

        if (chunk == null) {
            throw new RuntimeException(String.format("Couldn't retrieve chunk at %d, %d", pos.x(), pos.z()));
        }

        this.sectionPos = pos;
        var storage = chunk.getBlockStorageArray();
        if (height.usesColumnQueries(storage)) {
            this.data = copyColumnSection(chunk, pos, height);
            this.lightData[EnumSkyBlock.BLOCK.ordinal()] = this.data == EMPTY_SECTION ? null : this.data.getBlockLight();
            this.lightData[EnumSkyBlock.SKY.ordinal()] = this.data == EMPTY_SECTION ? null : this.data.getSkyLight();
        } else {
            ExtendedBlockStorage live = height.section(storage, pos.y());
            this.data = live == null || live.isEmpty() ? EMPTY_SECTION : copyIntoOwnedStorage(live);
            if (this.data == EMPTY_SECTION) {
                copyLightData(live, this.lightData);
            } else {
                this.lightData[EnumSkyBlock.BLOCK.ordinal()] = copyLightArray(live.getBlockLight(), data.getBlockLight());
                this.lightData[EnumSkyBlock.SKY.ordinal()] = copyLightArray(live.getSkyLight(), data.getSkyLight());
            }
        }
        copyBlockEntities(this.blockEntities, chunk, pos);
        if (columnBiomes == null) {
            copyBiomeData(this.biomeData, this.world, pos.x(), pos.z(), height);
        } else {
            columnBiomes.copy(chunk, Math.clamp(world.getSeaLevel(), height.minY(), height.maxY() - 1),
                biomeData, world, pos);
        }
        this.fluidData = FluidloggedCompat.IS_LOADED ? new FluidStateStorage(chunk, pos.minY()) : null;
        this.unpackedFluidData = null;
    }

    /**
     * Drops every reference this section holds into the live world and clears the copied data, so a
     * section waiting in the cache's free pool cannot keep a chunk's tile entities, biomes or light
     * arrays alive. The block state copy is kept: it holds immutable block state objects only and is
     * overwritten in full by the next {@link #init}.
     */
    void reset() {
        this.sectionPos = null;
        this.fluidData = null;
        this.unpackedFluidData = null;
        this.blockEntities.clear();
        Arrays.fill(this.biomeData, null);
        Arrays.fill(this.lightData, null);
    }

    /** Sparse columns resolve block and light storage by world position on the client thread. */
    static ExtendedBlockStorage copyColumnSection(Chunk chunk, SectionPos pos, WorldHeight height) {
        if (pos.y() < height.minSection() || pos.y() >= height.maxSection()) return EMPTY_SECTION;

        boolean empty = height.isSectionEmpty(chunk, pos.y());
        boolean sky = chunk.getWorld().provider.hasSkyLight();
        var snapshot = new ExtendedBlockStorage(pos.minY(), sky);
        var cursor = new BlockPos.MutableBlockPos();
        int top = Math.min(pos.maxY(), height.maxY() - 1);
        for (int y = Math.max(pos.minY(), height.minY()); y <= top; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    cursor.setPos(pos.minX() + x, y, pos.minZ() + z);
                    if (!empty) snapshot.set(x, y & 15, z, chunk.getBlockState(cursor));
                    snapshot.setBlockLight(x, y & 15, z, chunk.getLightFor(EnumSkyBlock.BLOCK, cursor));
                    if (sky) snapshot.setSkyLight(x, y & 15, z, chunk.getLightFor(EnumSkyBlock.SKY, cursor));
                }
            }
        }
        return snapshot;
    }

    private ExtendedBlockStorage copyIntoOwnedStorage(ExtendedBlockStorage live) {
        ExtendedBlockStorage target = this.data;

        // Only local block coordinates address this private copy. sectionPos carries the absolute height.
        if (target == null || target == EMPTY_SECTION
                || (target.getSkyLight() != null) != (live.getSkyLight() != null)) {
            target = new ExtendedBlockStorage(live.getYLocation(), live.getSkyLight() != null);
        }

        copyBlockStates(live, target);
        return target;
    }

    /**
     * Copies every block state of {@code source} into {@code target}. All 4096 entries are written,
     * so a target reused from an earlier position cannot keep stale blocks.
     */
    static void copyBlockStates(ExtendedBlockStorage source, ExtendedBlockStorage target) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    target.set(x, y, z, source.get(x, y, z));
                }
            }
        }
    }

    /**
     * Copies the light arrays of the live section, replacing the entries of {@code target}. An array
     * the live section does not have (block light of a sky-less section, or sky light in a world
     * without sky) is stored as {@code null} so the previous position's light cannot survive.
     */
    static void copyLightData(@Nullable ExtendedBlockStorage source, NibbleArray[] target) {
        target[EnumSkyBlock.BLOCK.ordinal()] = copyLightArray(source == null ? null : source.getBlockLight(), null);
        target[EnumSkyBlock.SKY.ordinal()] = copyLightArray(source == null ? null : source.getSkyLight(), null);
    }

    /** Only the exclusively owned, nonempty block storage can supply reusable arrays. */
    static @Nullable NibbleArray copyLightArray(@Nullable NibbleArray source, @Nullable NibbleArray owned) {
        if (source == null) return null;
        byte[] bytes = source.getData();
        if (owned != null && owned.getClass() == NibbleArray.class) {
            byte[] destination = owned.getData();
            if (bytes != destination && bytes.length == destination.length) {
                System.arraycopy(bytes, 0, destination, 0, bytes.length);
                return owned;
            }
        }
        return new NibbleArray(bytes.clone());
    }

    /** Re-fills the whole biome table of the chunk column {@code (chunkX, chunkZ)}. */
    static void copyBiomeData(Biome[] target, World world, int chunkX, int chunkZ, WorldHeight height) {
        sampleBiomes(target, world, chunkX, chunkZ, Math.clamp(world.getSeaLevel(), height.minY(), height.maxY() - 1));
    }

    private static void sampleBiomes(Biome[] target, World world, int chunkX, int chunkZ, int sampleY) {
        BlockPos.MutableBlockPos biomePos = new BlockPos.MutableBlockPos();

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                biomePos.setPos(baseX + x, sampleY, baseZ + z);
                target[((z & 15) << 4) | (x & 15)] = world.getBiome(biomePos);
            }
        }
    }

    /**
     * Re-fills {@code target} with the tile entities of {@code chunk} that fall inside the section at
     * {@code pos}, clearing the entries of a previous position first.
     */
    static void copyBlockEntities(Short2ObjectMap<TileEntity> target, Chunk chunk, SectionPos pos) {
        target.clear();

        if (chunk.getTileEntityMap().isEmpty()) {
            return;
        }

        StructureBoundingBox box = new StructureBoundingBox(pos.minX(), pos.minY(), pos.minZ(),
                pos.maxX(), pos.maxY(), pos.maxZ());

        for (Map.Entry<BlockPos, TileEntity> entry : chunk.getTileEntityMap().entrySet()) {
            BlockPos entityPos = entry.getKey();

            if (box.isVecInside(entityPos)) {
                target.put(packLocal(entityPos.getX() & 15, entityPos.getY() & 15, entityPos.getZ() & 15), entry.getValue());
            }
        }
    }

    public IBlockState getBlockState(int x, int y, int z) {
        return this.data.get(x, y, z);
    }

    public Biome[] getBiomeData() {
        return this.biomeData;
    }

    public TileEntity getBlockEntity(int x, int y, int z) {
        return this.blockEntities.get(packLocal(x, y, z));
    }

    public SectionPos getPosition() {
        return this.sectionPos;
    }

    public int getLightLevel(int x, int y, int z, EnumSkyBlock type) {
        NibbleArray lightArray = this.lightData[type.ordinal()];
        return lightArray != null ? lightArray.get(x, y, z) : type.defaultLightValue;
    }

    public long getLastUsedTimestamp() {
        return this.lastUsedTimestamp;
    }

    public void setLastUsedTimestamp(long timestamp) {
        this.lastUsedTimestamp = timestamp;
    }

    static short packLocal(int x, int y, int z) {
        return (short) (x << 8 | z << 4 | y);
    }

    /**
     * The section's fluid states as a flat 16x16x16 table, unpacked once and then shared by every slice that clones
     * this section. {@link FluidStateStorage} is already an immutable copy taken while the section was cloned on the
     * main thread, so the table never changes once built and needs no per-task copy.
     */
    public Object[] getUnpackedFluidData() {
        Object[] unpacked = this.unpackedFluidData;

        if (unpacked == null) {
            unpacked = this.buildUnpackedFluidData();
            this.unpackedFluidData = unpacked;
        }

        return unpacked;
    }

    private Object[] buildUnpackedFluidData() {
        if (this.fluidData == null || this.fluidData.isEmpty()) {
            return emptyFluidStates();
        }

        Object[] unpacked = new Object[SECTION_BLOCK_COUNT];

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    unpacked[WorldSlice.getLocalBlockIndex(x, y, z)] = this.fluidData.get(x, y, z);
                }
            }
        }

        return unpacked;
    }

    /** One shared table of empty fluid states, since most sections carry none and every slice needs the same one. */
    private static Object[] emptyFluidStates() {
        Object[] states = EMPTY_FLUID_STATES;

        if (states == null) {
            states = new Object[SECTION_BLOCK_COUNT];
            Arrays.fill(states, FluidloggedCompat.getEmptyFluidState());
            EMPTY_FLUID_STATES = states;
        }

        return states;
    }
}
