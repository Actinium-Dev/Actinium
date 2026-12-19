package com.gtnewhorizons.angelica.rendering;

import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.WorldRenderingPhase;

public final class ParticleItemPickupRenderer {

    private ParticleItemPickupRenderer() {}

    /** The picked-up item needs the entity program inside the particle override. */
    public static void render(Runnable entityDraw, boolean shaderPackInUse) {
        final boolean reopen = ParticleRunSplitter.beforeNestedDraw();
        try {
            if (!shaderPackInUse) {
                entityDraw.run();
                return;
            }
            final PassOverride entities = PassOverride.of(null, null, WorldRenderingPhase.ENTITIES);
            entities.apply();
            try {
                GbufferPrograms.setBlockEntityDefaults();
                entityDraw.run();
            } finally {
                entities.clear();
            }
        } finally {
            ParticleRunSplitter.afterNestedDraw(reopen);
        }
    }
}
