package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.glsm.debug.RenderInventories;
import com.gtnewhorizons.angelica.glsm.debug.WorldInventory;
import com.dhj.actinium.compat.ichunutil.PortalRenderState;
import com.dhj.actinium.render.GuiGlStateBoundary;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.RenderingState;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.tileentity.TileEntity;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/** Reads game identities during eligible main-view draws and delegates their history to debugger. */
public final class WorldRenderInventory {
    private static @Nullable WorldRenderInventory active;

    private final WorldClient world;
    private final WorldInventory session;

    public WorldRenderInventory(WorldClient world, TerrainRenderInventory terrain, Path gameDirectory) {
        this.world = world;
        this.session = RenderInventories.factory().createWorld(world.getWorldInfo().getWorldName(),
            world.provider.getDimension(), terrain.history(), gameDirectory.resolve("logs").resolve("actinium-render-inventory"));
    }

    /** Makes the current renderer's session available during the outer world pass. */
    public static void beginWorldPass(Minecraft client) {
        if (ActiniumRuntime.options().debug.enableRenderInventory() && client.world != null) {
            var renderer = ActiniumWorldRenderer.instanceNullable();
            if (renderer != null && renderer.isRenderingWorld(client.world)) {
                active = renderer.worldRenderInventory();
            }
        }
    }

    /** Leaves the recording scope and queues a changed snapshot when the writer is available. */
    public static void endWorldPass() {
        var inventory = active;
        active = null;
        if (inventory != null) {
            inventory.session.poll();
        }
    }

    private static @Nullable WorldRenderInventory recording(@Nullable WorldClient world) {
        var inventory = active;
        if (inventory == null || !inventory.session.isRecording() || inventory.world != world
                || PortalRenderState.isRenderingPortal() || RenderWorldRecursionGuard.isNested()
                || ShadowRenderingState.areShadowsCurrentlyBeingRendered()
                || GuiGlStateBoundary.isEntityGuiSurface() || RenderingState.isRenderingGuiItem()) {
            return null;
        }
        return inventory;
    }

    /** Counts a dispatched renderer or mesh provider once per block position. */
    public static void recordBlockEntity(TileEntity tile, TileEntitySpecialRenderer<?> renderer) {
        var inventory = recording(tile.getWorld() instanceof WorldClient world ? world : null);
        if (inventory != null && !inventory.session.hasBlockEntity(tile.getPos().toLong())) {
            inventory.session.recordBlockEntity(tile.getPos().toLong(),
                String.valueOf(tile.getBlockType().getRegistryName()), tile.getClass().getName(), renderer.getClass().getName());
        }
    }

    /** Counts a world entity dispatched to its renderer. */
    public static void recordEntity(Entity entity, Render<?> renderer) {
        var inventory = recording(entity.world instanceof WorldClient world ? world : null);
        if (inventory != null) {
            inventory.addEntity(entity, renderer);
        }
    }

    /** Counts an entity submitted through shadow replay without a main-pass renderer callback. */
    public static void recordReplayedEntity(Entity entity, RenderManager renderManager) {
        var inventory = recording(entity.world instanceof WorldClient world ? world : null);
        if (inventory != null && !inventory.session.hasEntity(entity.getEntityId())) {
            inventory.addEntity(entity, renderManager.getEntityRenderObject(entity));
        }
    }

    private void addEntity(Entity entity, @Nullable Render<?> renderer) {
        if (renderer != null && !this.session.hasEntity(entity.getEntityId())) {
            var id = EntityList.getKey(entity);
            String type = id == null ? entity.getClass().getName() : id.toString();
            this.session.recordEntity(entity.getEntityId(), type, renderer.getClass().getName());
        }
    }

    /** Saves the final snapshot before unloading or rebuilding the renderer. */
    public void close() {
        if (active == this) {
            active = null;
        }
        this.session.close();
    }
}
