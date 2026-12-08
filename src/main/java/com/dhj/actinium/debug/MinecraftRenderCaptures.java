package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.tileentity.TileEntity;

/** Copies game identities at renderer entry after the optional DEBUG receiver accepts a session. */
public final class MinecraftRenderCaptures {
    private MinecraftRenderCaptures() {}

    /** Gives nested world renders separate views while preserving the caller's operation. */
    public static CaptureScope world(WorldClient world, int pass) {
        if (!RenderCaptures.isActive() || world == null) return CaptureScope.INACTIVE;
        return RenderCaptures.open(new RenderSubject(RenderSubject.Kind.WORLD, Map.of(
            "dimension", Integer.toString(world.provider.getDimension()),
            "name", world.getWorldInfo().getWorldName())), "world_" + pass, context(), true);
    }

    /** Copies entity identity; a missing renderer denotes a replay attempt without a captured renderer. */
    public static CaptureScope entity(Entity entity, Object renderer, String stage) {
        if (!RenderCaptures.isActive()) return CaptureScope.INACTIVE;
        var key = EntityList.getKey(entity);
        Map<String, String> fields = new LinkedHashMap<>(Map.of(
            "id", Integer.toString(entity.getEntityId()),
            "type", key == null ? entity.getClass().getName() : key.toString(),
            "class", entity.getClass().getName(),
            "dimension", Integer.toString(entity.dimension),
            "x", Double.toString(entity.posX),
            "y", Double.toString(entity.posY),
            "z", Double.toString(entity.posZ)));
        if (renderer != null) fields.put("renderer", renderer.getClass().getName());
        if (entity instanceof EntityItem droppedItem) {
            var stack = droppedItem.getItem();
            fields.put("itemCount", Integer.toString(stack.getCount()));
            if (!stack.isEmpty()) {
                fields.put("itemClass", stack.getItem().getClass().getName());
                var item = stack.getItem().getRegistryName();
                if (item != null) fields.put("item", item.toString());
            }
        }
        return RenderCaptures.open(new RenderSubject(RenderSubject.Kind.ENTITY, fields), stage, context(), false);
    }

    /** Copies block position and registration; GUI-only tiles retain an unknown dimension. */
    public static CaptureScope blockEntity(TileEntity tile, Object renderer, String stage) {
        if (!RenderCaptures.isActive()) return CaptureScope.INACTIVE;
        var key = TileEntity.getKey(tile.getClass());
        var position = tile.getPos();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("x", Integer.toString(position.getX()));
        fields.put("y", Integer.toString(position.getY()));
        fields.put("z", Integer.toString(position.getZ()));
        fields.put("type", key == null ? tile.getClass().getName() : key.toString());
        fields.put("class", tile.getClass().getName());
        fields.put("renderer", renderer.getClass().getName());
        if (tile.hasWorld()) {
            var block = tile.getBlockType().getRegistryName();
            if (block != null) fields.put("block", block.toString());
            fields.put("dimension", Integer.toString(tile.getWorld().provider.getDimension()));
        }
        return RenderCaptures.open(new RenderSubject(RenderSubject.Kind.BLOCK_ENTITY, fields), stage, context(), false);
    }

    private static long context() {
        return BackendManager.RENDER_BACKEND.hasContextOnThread()
            ? RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken()) : 0;
    }
}
