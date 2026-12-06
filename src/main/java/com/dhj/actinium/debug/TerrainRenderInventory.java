package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.glsm.debug.RenderInventories;
import com.gtnewhorizons.angelica.glsm.debug.TerrainInventory;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.Map;
import java.util.Objects;

/** Copies block identities from meshing and main-view draw callbacks into the diagnostic history. */
public final class TerrainRenderInventory {
    private final TerrainInventory history;
    private final ReferenceOpenHashSet<TerrainRenderPass> sampledPasses = new ReferenceOpenHashSet<>();
    private @Nullable ChunkRenderListIterable sampledLists;

    public TerrainRenderInventory() {
        this(RenderInventories.factory().createTerrain());
    }

    public TerrainRenderInventory(TerrainInventory history) {
        this.history = Objects.requireNonNull(history);
    }

    TerrainInventory history() {
        return this.history;
    }

    /** Carries block positions through the build and deferred capture until the mesh is installed. */
    public static final class SectionData extends MinecraftBuiltRenderSectionData<TextureAtlasSprite, TileEntity> {
        private Map<ResourceLocation, BitSet> buildingBlocks = new Object2ObjectOpenHashMap<>();
        private Map<String, BitSet> blocks = Map.of();
        private boolean sampledForDraw;

        /** Records a block ID at its local position, regardless of how many layers it used. */
        public void record(Block block, BlockPos pos) {
            ResourceLocation id = Objects.requireNonNull(block.getRegistryName(), "Meshed block has no registry ID");
            int index = ((pos.getY() & 15) << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
            this.buildingBlocks.computeIfAbsent(id, ignored -> new BitSet()).set(index);
        }

        /** Freezes the recorded positions before the build result is published. */
        public void finish(boolean hasMesh) {
            if (hasMesh) {
                Map<String, BitSet> snapshot = new Object2ObjectOpenHashMap<>();
                this.buildingBlocks.forEach((id, positions) -> snapshot.put(id.toString(), positions));
                this.blocks = Map.copyOf(snapshot);
            } else {
                this.blocks = Map.of();
            }
            this.buildingBlocks = Map.of();
        }
    }

    /** Adds the installed mesh to the session history. */
    public void recordInstalled(RenderSection section, SectionData data) {
        if (data.blocks.isEmpty()) {
            return;
        }
        this.history.recordInstalled(section.positionAsLong(), data.blocks);

        // An unchanged list can now reference a newly installed mesh at this coordinate.
        this.sampledPasses.clear();
    }

    /** Adds the positions from each installed mesh the first time it enters a main-view draw list. */
    public void recordDrawCandidates(ChunkRenderListIterable renderLists, TerrainRenderPass pass) {
        if (this.sampledLists != renderLists) {
            this.sampledLists = renderLists;
            this.sampledPasses.clear();
        }
        if (!this.sampledPasses.add(pass)) {
            return;
        }

        for (var lists = renderLists.iterator(); lists.hasNext();) {
            var list = lists.next();
            var region = list.getRegion();
            var storage = region.getStorage(pass);
            var indices = list.sectionsWithGeometryIterator();
            if (storage == null || indices == null) {
                continue;
            }
            while (indices.hasNext()) {
                int index = indices.nextByteAsInt();
                RenderSection section = region.getSection(index);
                if (section == null || storage.getSliceMask(index) == 0) {
                    continue;
                }
                if (section.getBuiltContext() instanceof SectionData data && !data.sampledForDraw && !data.blocks.isEmpty()) {
                    data.sampledForDraw = true;
                    this.history.recordDrawCandidate(section.positionAsLong(), data.blocks);
                }
            }
        }
    }

    /** Returns a complete snapshot of the session counts. Call on the render thread. */
    public String export() {
        return this.history.export();
    }

    /** Returns the render-thread revision of the recorded section counts. */
    public long revision() {
        return this.history.revision();
    }
}
