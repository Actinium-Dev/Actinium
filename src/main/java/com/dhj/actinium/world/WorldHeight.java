package com.dhj.actinium.world;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.jetbrains.annotations.Nullable;

/** Half-open build limits shared by terrain, visibility and the section snapshots of one renderer. */
public record WorldHeight(int minY, int maxY) {
    /** Exposes the captured limits through the meshing thread's block access proxy. */
    public interface View {
        /** Returns the limits that were used to build this snapshot. */
        WorldHeight worldHeight();
    }

    /** Plain block access implementations such as model previews have no world bounds. */
    public static @Nullable WorldHeight forAccess(IBlockAccess access) {
        if (access instanceof View view) return view.worldHeight();
        return access instanceof World world ? detect(world) : null;
    }

    /** Locate both transitions of the world's build predicate once per renderer initialization. */
    public static WorldHeight detect(World world) {
        var probe = new BlockPos.MutableBlockPos();
        int inside = findInterior(world, probe);
        int min = lastInside(world, probe, inside, (long) Integer.MIN_VALUE - 1);
        int max = lastInside(world, probe, inside, (long) Integer.MAX_VALUE + 1);
        return new WorldHeight(min, Math.incrementExact(max));
    }

    private static int findInterior(World world, BlockPos.MutableBlockPos probe) {
        if (!world.isOutsideBuildHeight(probe)) return probe.getY();
        if (!world.isOutsideBuildHeight(probe.setPos(0, world.getSeaLevel(), 0))) return probe.getY();
        if (!world.isOutsideBuildHeight(probe.setPos(0, world.getHeight() - 1, 0))) return probe.getY();
        if (!world.isOutsideBuildHeight(probe.setPos(world.getSpawnPoint()))) return probe.getY();
        throw new IllegalStateException("Cannot locate a valid build height in " + world);
    }

    /** Server height settings may arrive after the client has created the world. */
    public boolean matches(World world, BlockPos.MutableBlockPos probe) {
        return !world.isOutsideBuildHeight(probe.setPos(0, minY, 0))
                && !world.isOutsideBuildHeight(probe.setPos(0, maxY - 1, 0))
                && (minY == Integer.MIN_VALUE || world.isOutsideBuildHeight(probe.setPos(0, minY - 1, 0)))
                && world.isOutsideBuildHeight(probe.setPos(0, maxY, 0));
    }

    private static int lastInside(World world, BlockPos.MutableBlockPos probe, int inside, long outside) {
        while (Math.abs(outside - inside) > 1) {
            int mid = (int) ((outside + inside) >> 1);
            if (world.isOutsideBuildHeight(probe.setPos(0, mid, 0))) {
                outside = mid;
            } else {
                inside = mid;
            }
        }
        return inside;
    }

    public int minSection() {
        return minY >> 4;
    }

    public int maxSection() {
        return ((maxY - 1) >> 4) + 1;
    }

    /** Sparse columns store sections outside the vanilla array and expose them through chunk queries. */
    public boolean usesColumnQueries(ExtendedBlockStorage[] storage) {
        return storage.length < maxSection() - minSection();
    }

    public boolean isSectionEmpty(Chunk chunk, int sectionY) {
        if (sectionY < minSection() || sectionY >= maxSection()) return true;
        var storage = chunk.getBlockStorageArray();
        if (usesColumnQueries(storage)) {
            int base = sectionY << 4;
            return chunk.isEmptyBetween(Math.max(minY, base), Math.min(maxY - 1, base + 15));
        }
        var entry = section(storage, sectionY);
        return entry == null || entry.isEmpty();
    }

    /** A storage slot is only a candidate. Its base Y identifies the section in world space. */
    public @Nullable ExtendedBlockStorage section(ExtendedBlockStorage[] storage, int sectionY) {
        if (sectionY < minSection() || sectionY >= maxSection()) return null;
        int base = sectionY << 4;
        int relative = sectionY - minSection();
        if (relative < storage.length) {
            var entry = storage[relative];
            if (entry != null && entry.getYLocation() == base) return entry;
            if (entry == null && minSection() == 0 && storage.length == maxSection()) return null;
        }

        if (sectionY >= 0 && sectionY < storage.length) {
            var entry = storage[sectionY];
            if (entry != null && entry.getYLocation() == base) return entry;
        }

        // Some dimensions retain shifted storage even when their build limits are unchanged.
        for (var entry : storage) {
            if (entry != null && entry.getYLocation() == base) return entry;
        }

        // Chunk.read can label reverse-ordered negative sections with their packet slot's Y.
        if (sectionY < 0 && maxSection() > 0 && storage.length == maxSection() - minSection()) {
            int slot = maxSection() - 1 - sectionY;
            var entry = storage[slot];
            if (entry != null && entry.getYLocation() == (slot << 4)) return entry;
        }
        return null;
    }
}
