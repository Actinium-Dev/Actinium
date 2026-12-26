package com.gtnewhorizons.angelica.rendering;

import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.WorldRenderingPhase;

public final class ParticleItemPickupRenderer {

    private ParticleItemPickupRenderer() {}

    /** The picked-up item needs the entity program inside the particle override. */
    public static void render(Runnable entityDraw, boolean shaderPackInUse) {
        final boolean reopen = ParticleRunSplitter.beforeNestedDraw();
        final boolean resume = DeferredDrawBatcher.isActive();
        try {
            if (resume) DeferredDrawBatcher.exitAndFlush();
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
            if (resume) DeferredDrawBatcher.enter();
            ParticleRunSplitter.afterNestedDraw(reopen);
        }
    }
}
