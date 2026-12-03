package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.world.World;

/** Caches packed TESR light per world tick and entity shadow block samples per display frame. */
public final class TesrLightCache {

    private static final int MISSING = Integer.MIN_VALUE;

    private static final Long2IntOpenHashMap CACHE = new Long2IntOpenHashMap();
    private static final Long2ObjectOpenHashMap<ShadowReceiverImpl> SHADOW_RECEIVERS = new Long2ObjectOpenHashMap<>();
    private static final ObjectArrayList<ShadowReceiverImpl> RECEIVER_POOL = new ObjectArrayList<>();
    private static final MutableBlockPos BELOW_RECEIVER = new MutableBlockPos();
    private static int receiversUsed;

    static {
        CACHE.defaultReturnValue(MISSING);
    }

    private static World samplerWorld;
    private static long cachedTick = Long.MIN_VALUE;

    private TesrLightCache() {
    }

    /** Releases cached values and the sampled world reference. */
    public static void clear() {
        CACHE.clear();
        beginFrame();
        samplerWorld = null;
        cachedTick = Long.MIN_VALUE;
    }

    /** Expires shadow samples at the start of each display frame. */
    public static void beginFrame() {
        SHADOW_RECEIVERS.clear();
        receiversUsed = 0;
    }

    /** Samples visibility, light and bounds once per receiver for the current display frame. */
    public static ShadowReceiver getShadowReceiver(World world, BlockPos receiver) {
        selectWorld(world);
        final long key = receiver.toLong();
        ShadowReceiverImpl sample = SHADOW_RECEIVERS.get(key);
        if (sample != null) return sample;
        if (receiversUsed == RECEIVER_POOL.size()) RECEIVER_POOL.add(new ShadowReceiverImpl());
        sample = RECEIVER_POOL.get(receiversUsed++);
        sample.bounds = null;
        sample.light = 0;
        BELOW_RECEIVER.setPos(receiver.getX(), receiver.getY() - 1, receiver.getZ());
        final IBlockState state = world.getBlockState(BELOW_RECEIVER);
        if (state.getRenderType() != EnumBlockRenderType.INVISIBLE) {
            sample.light = world.getLightFromNeighbors(receiver);
            if (sample.light > 3 && state.isFullCube()) sample.bounds = state.getBoundingBox(world, receiver);
        }
        SHADOW_RECEIVERS.put(key, sample);
        return sample;
    }

    private static final class ShadowReceiverImpl implements ShadowReceiver {
        private AxisAlignedBB bounds;
        private int light;

        @Override
        public AxisAlignedBB bounds() { return bounds; }

        @Override
        public int light() { return light; }
    }

    public static int get(World world, BlockPos pos, int minBlockLight) {
        if (minBlockLight != 0 || !GLStateManager.isMainThread()) {
            return world.getCombinedLight(pos, minBlockLight);
        }
        return lookup(world, pos, world.getTotalWorldTime());
    }

    private static void selectWorld(World world) {
        if (world != samplerWorld) {
            clear();
            samplerWorld = world;
        }
    }

    static int lookup(World world, BlockPos pos, long tick) {
        selectWorld(world);
        if (tick != cachedTick) {
            CACHE.clear();
            cachedTick = tick;
        }

        final long key = pos.toLong();
        int packed = CACHE.get(key);
        if (packed == MISSING) {
            packed = world.getCombinedLight(pos, 0);
            CACHE.put(key, packed);
        }
        return packed;
    }

}
