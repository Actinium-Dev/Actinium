package net.coderbot.iris.block_rendering;

import dhj.embeddedt.embeddium.api.shader.BlockRenderLayer;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import lombok.Getter;
import lombok.Setter;
import net.coderbot.iris.block_rendering.BlockMaterialMapping.BlockIdMaps;
import net.coderbot.iris.shaderpack.IdMap;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.ItemMaterialHelper;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;

public class BlockRenderingSettings {
	public static final BlockRenderingSettings INSTANCE = new BlockRenderingSettings();
	public static final int CACHE_MISS = Integer.MIN_VALUE;

	private static final int NBT_CACHE_INTERVAL_TICKS = 20;
    static final int TE_NBT_CACHE_MAX = 8192;
	private static final Object TE_NBT_CACHE_LOCK = new Object();
	private record TeNbtIdCacheEntry(WeakReference<TileEntity> tileEntity, Block block, int metadata,
	                                 int shaderId, long tick) {
	}

    private static final Long2ObjectLinkedOpenHashMap<TeNbtIdCacheEntry> TE_NBT_ID_CACHE = new Long2ObjectLinkedOpenHashMap<>(256);

    /** Material rules belong to a pack and are shared by the dimensions that use its IdMap. */
    public record Materials(IdMap ids, BlockIdMaps blocks, Map<Block, BlockRenderLayer> layers,
                            NbtConditionalIdMap<NamespacedId> entities, NbtConditionalIdMap<NamespacedId> items) {
        private Materials(IdMap ids) {
            this(ids, BlockMaterialMapping.createBlockIdMaps(ids.getBlockProperties(), ids.getTagEntries(), ids.hasLegacySection()),
                BlockMaterialMapping.createBlockTypeMap(ids.getBlockRenderTypeMap()),
                BlockMaterialMapping.createNamespacedNbtMap(ids.getEntityNbtEntries()),
                BlockMaterialMapping.createNamespacedNbtMap(ids.getItemNbtEntries()));
        }

        /** Setup may run while a different pack still owns the global terrain and tile entity caches. */
        public int selectedBlockId(IBlockState state, BlockPos pos, IBlockAccess world) {
            Block block = state.getBlock();
            int metadata = block.getMetaFromState(state);
            var nbt = blocks.blockNbtMap();
            if (nbt.hasConditions(block) && block.hasTileEntity(state)) {
                TileEntity tile = world.getTileEntity(pos);
                if (tile != null) {
                    int id = readBlockNbt(nbt, block, metadata, tile);
                    if (id != -1) return id;
                }
            }
            Int2IntMap entries = blocks.blockMetaMap().get(block);
            if (entries == null) return -1;
            int resolved = BlockMaterialMapping.resolveShaderMetadata(state, pos, world, metadata, blocks.snowyBlocks().contains(block));
            return BlockMaterialMapping.resolveId(entries, resolved);
        }
    }

    @Getter
    private boolean reloadRequired;
    private Materials materials;
	private Reference2ObjectMap<Block, Int2IntMap> blockMetaMatches;
	private NbtConditionalIdMap<Block> blockNbtMap;
	private Map<Block, BlockRenderLayer> blockTypeIds;
    @Setter
    private Object2IntFunction<NamespacedId> entityIds;
    @Setter
    private NbtConditionalIdMap<NamespacedId> entityNbtMap;
    @Setter
    private Object2IntFunction<NamespacedId> itemIds;
    @Setter
    private NbtConditionalIdMap<NamespacedId> itemNbtMap;
	@Getter
    private float ambientOcclusionLevel;
	private boolean disableDirectionalShading;
	private boolean useSeparateAo;
	private boolean useExtendedVertexFormat;
	private boolean writeStainedGlassDepth;
	@Setter
	private boolean hasSnowyEntries;
	@Getter
	private ReferenceSet<Block> snowyBlocks = new ReferenceOpenHashSet<>();

	public BlockRenderingSettings() {
		reloadRequired = false;
		blockMetaMatches = null;
		blockNbtMap = null;
		blockTypeIds = null;
		ambientOcclusionLevel = 1.0F;
		disableDirectionalShading = false;
		useSeparateAo = false;
		useExtendedVertexFormat = false;
		hasSnowyEntries = false;
	}

    /** Precompilation and failed constructors must leave the active world's rules intact. */
    public Materials materialsFor(IdMap ids) {
        return materials != null && materials.ids() == ids ? materials : new Materials(ids);
    }

    public void setMaterials(@Nullable Materials next) {
        if (materials == next) return;
        materials = next;
        setBlockMetaMatches(next == null ? null : next.blocks().blockMetaMap());
        setBlockNbtMap(next == null ? null : next.blocks().blockNbtMap());
        setSnowyBlocks(next == null ? null : next.blocks().snowyBlocks());
        setBlockTypeIds(next == null ? null : next.layers());
        setEntityIds(next == null ? null : next.ids().getEntityIdMap());
        setEntityNbtMap(next == null ? null : next.entities());
        setItemIds(next == null ? null : next.ids().getItemIdMap());
        setItemNbtMap(next == null ? null : next.items());
        ItemMaterialHelper.clearCache();
    }

	public void clearReloadRequired() {
		reloadRequired = false;
	}

	/** Marks renderer resources for recreation when an external shader layout changes. */
	public void requestRendererReload() {
		this.reloadRequired = true;
	}

	public void reloadRendererIfRequired() {
		if (isReloadRequired()) {
			if (Minecraft.getMinecraft().renderGlobal != null) {
				Minecraft.getMinecraft().renderGlobal.loadRenderers();
			}
			clearReloadRequired();
		}
	}

    @Nullable
	public Reference2ObjectMap<Block, Int2IntMap> getBlockMetaMatches() {
		return blockMetaMatches;
	}

	@Nullable
	public Map<Block, BlockRenderLayer> getBlockTypeIds() {
		return blockTypeIds;
	}

	@Nullable
	public NbtConditionalIdMap<Block> getBlockNbtMap() {
		return blockNbtMap;
	}

	public int getBlockStateId(Block block, int metadata) {
		if (blockMetaMatches != null) {
			Int2IntMap intMap = blockMetaMatches.get(block);
			if (intMap != null) {
				return BlockMaterialMapping.resolveId(intMap, metadata);
			}
		}

		return -1;
	}

	public int resolveBlockNbtId(Block block, int metadata, @Nullable TileEntity tileEntity) {
		if (blockNbtMap == null || tileEntity == null || !blockNbtMap.hasConditions(block)) {
			return -1;
		}

		BlockPos pos = tileEntity.getPos();
		long packedPos = packBlockPos(pos.getX(), pos.getY(), pos.getZ());
		long currentTick = tileEntity.getWorld() != null ? tileEntity.getWorld().getTotalWorldTime() : 0L;
		int cachedId = getCachedTeNbtId(packedPos, block, metadata, tileEntity, currentTick);
		if (cachedId != CACHE_MISS) {
			return cachedId;
		}

		int resolvedId = readBlockNbt(blockNbtMap, block, metadata, tileEntity);
		cacheTeNbtId(packedPos, block, metadata, tileEntity, resolvedId, currentTick);
		return resolvedId;
	}

	private static int readBlockNbt(NbtConditionalIdMap<Block> rules, Block block, int metadata, TileEntity tile) {
		NBTTagCompound nbt = new NBTTagCompound();
		tile.writeToNBT(nbt);
		return rules.resolve(block, nbt, metadata);
	}

	public boolean hasSnowyEntries() {
		return hasSnowyEntries;
	}

	@Nullable
	public Object2IntFunction<NamespacedId> getEntityIds() {
		return entityIds;
	}

	@Nullable
	public NbtConditionalIdMap<NamespacedId> getEntityNbtMap() {
		return entityNbtMap;
	}

	@Nullable
	public Object2IntFunction<NamespacedId> getItemIds() {
		return itemIds;
	}

	@Nullable
	public NbtConditionalIdMap<NamespacedId> getItemNbtMap() {
		return itemNbtMap;
	}

	public void setBlockMetaMatches(Reference2ObjectMap<Block, Int2IntMap> blockMetaIds) {
		this.reloadRequired = true;
		this.blockMetaMatches = blockMetaIds;
	}

	public void setBlockNbtMap(@Nullable NbtConditionalIdMap<Block> blockNbtMap) {
		this.reloadRequired = true;
		this.blockNbtMap = blockNbtMap;
		clearTeNbtCache();
	}

	public void setSnowyBlocks(@Nullable ReferenceSet<Block> snowyBlocks) {
		this.snowyBlocks = snowyBlocks != null ? snowyBlocks : new ReferenceOpenHashSet<>();
		this.hasSnowyEntries = !this.snowyBlocks.isEmpty();
	}

	public void setBlockTypeIds(Map<Block, BlockRenderLayer> blockTypeIds) {
		if (this.blockTypeIds != null && this.blockTypeIds.equals(blockTypeIds)) {
			return;
		}

		this.reloadRequired = true;
		this.blockTypeIds = blockTypeIds;
	}

    public void setAmbientOcclusionLevel(float ambientOcclusionLevel) {
		if (ambientOcclusionLevel == this.ambientOcclusionLevel) {
			return;
		}

		this.reloadRequired = true;
		this.ambientOcclusionLevel = ambientOcclusionLevel;
	}

	public boolean shouldDisableDirectionalShading() {
		return disableDirectionalShading;
	}

	public void setDisableDirectionalShading(boolean disableDirectionalShading) {
		if (disableDirectionalShading == this.disableDirectionalShading) {
			return;
		}

		this.reloadRequired = true;
		this.disableDirectionalShading = disableDirectionalShading;
	}

	public boolean shouldUseSeparateAo() {
		return useSeparateAo;
	}

	public void setUseSeparateAo(boolean useSeparateAo) {
		if (useSeparateAo == this.useSeparateAo) {
			return;
		}

		this.reloadRequired = true;
		this.useSeparateAo = useSeparateAo;
	}

	public boolean shouldUseExtendedVertexFormat() {
		return useExtendedVertexFormat;
	}

	public void setUseExtendedVertexFormat(boolean useExtendedVertexFormat) {
		if (useExtendedVertexFormat == this.useExtendedVertexFormat) {
			return;
		}

		this.reloadRequired = true;
		this.useExtendedVertexFormat = useExtendedVertexFormat;
	}

	/** Returns whether the active terrain program defers stained-glass blending to the composite. */
	public boolean shouldWriteStainedGlassDepth() {
		return this.writeStainedGlassDepth;
	}

	/** Marks the chunk meshes for rebuilding when the glass depth policy changes. */
	public void setWriteStainedGlassDepth(boolean writeStainedGlassDepth) {
		if (this.writeStainedGlassDepth != writeStainedGlassDepth) {
			this.writeStainedGlassDepth = writeStainedGlassDepth;
			this.reloadRequired = true;
		}
	}

	public static long packBlockPos(int x, int y, int z) {
		return ((long) x & 0x3FFFFFFL) << 38 | ((long) y & 0xFFFL) << 26 | ((long) z & 0x3FFFFFFL);
	}

	public static void clearTeNbtCache() {
		synchronized (TE_NBT_CACHE_LOCK) {
			TE_NBT_ID_CACHE.clear();
		}
	}

	private static int getCachedTeNbtId(long packedPos, Block block, int metadata, TileEntity tileEntity, long currentTick) {
		synchronized (TE_NBT_CACHE_LOCK) {
            TeNbtIdCacheEntry entry = TE_NBT_ID_CACHE.getAndMoveToLast(packedPos);
			if (entry == null) {
				return CACHE_MISS;
			}

			if (entry.tileEntity().get() != tileEntity || entry.block() != block || entry.metadata() != metadata
				|| currentTick < entry.tick() || currentTick - entry.tick() >= NBT_CACHE_INTERVAL_TICKS) {
				TE_NBT_ID_CACHE.remove(packedPos);
				return CACHE_MISS;
			}

			return entry.shaderId();
		}
	}

	private static void cacheTeNbtId(long packedPos, Block block, int metadata, TileEntity tileEntity, int shaderId, long currentTick) {
		TeNbtIdCacheEntry entry = new TeNbtIdCacheEntry(new WeakReference<>(tileEntity), block, metadata, shaderId, currentTick);
		synchronized (TE_NBT_CACHE_LOCK) {
            TE_NBT_ID_CACHE.putAndMoveToLast(packedPos, entry);
            if (TE_NBT_ID_CACHE.size() > TE_NBT_CACHE_MAX) {
                TE_NBT_ID_CACHE.removeFirst();
            }
		}
	}
}
