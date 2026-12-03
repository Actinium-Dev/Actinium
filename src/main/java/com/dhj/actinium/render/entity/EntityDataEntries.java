package com.dhj.actinium.render.entity;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.entity.Entity;
import net.minecraft.network.datasync.EntityDataManager.DataEntry;
import net.minecraft.world.World;

import java.util.Map;

/** Stores synced entity entries by their primitive protocol ID while retaining the vanilla Map field. */
public final class EntityDataEntries {
    private EntityDataEntries() {}

    /** Creates the sole backing map shared by normal and direct metadata reads. */
    public static Map<Integer, DataEntry<?>> create() {
        return new Int2ObjectOpenHashMap<>();
    }

    /** Uses serial client metadata updates only while reading on the registered client thread. */
    public static boolean canReadDirect(Entity owner) {
        if (!ClientRenderThread.isCurrent() || owner == null) return false;
        final World world = owner.world;
        return world != null && world.isRemote;
    }
}
