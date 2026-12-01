package com.dhj.actinium.render.entity;

import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import net.coderbot.iris.compat.rfp2.Rfp2Compat;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;

/** Applies terrain and shadow visibility rules before entity submission. */
public final class EntityVisibility {
    private static final double MAX_ENTITY_CHECK_VOLUME = 16 * 16 * 16 * 15;

    private EntityVisibility() {}

    /** Tests the terrain graph before the glowing and always-visible-name exceptions. */
    public static boolean isVisible(Entity entity, BoxVisibility terrain) {
        final AxisAlignedBB box = entity.getRenderBoundingBox();
        if (box == null) return true;
        final double volume = (box.maxX - box.minX) * (box.maxY - box.minY) * (box.maxZ - box.minZ);
        if (volume <= 0.0D || volume > MAX_ENTITY_CHECK_VOLUME) return true;
        return terrain.isBoxVisible(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
            || entity.isGlowing() || entity.getAlwaysRenderNameTagForRender();
    }

    /** Reuses the current pass state while preserving the viewer and shadow settings. */
    public static boolean isShadowVisible(Entity entity, Entity viewer, Entity player, boolean shadowPass) {
        if (!shadowPass) return true;
        if (Rfp2Compat.isPlayerDummy(entity)) return false;

        final boolean renderEntities = InternalShadowRenderingState.shouldRenderShadowEntities();
        final boolean renderPlayer = InternalShadowRenderingState.shouldRenderShadowPlayer();
        final boolean playerEntity = entity == viewer || player != null && entity.isRidingOrBeingRiddenBy(player);
        return renderEntities ? renderPlayer || !playerEntity : renderPlayer && playerEntity;
    }
}
