package com.dhj.actinium.compat.batch.pulsar;

import com.gtnewhorizon.gtnhlib.compat.Mods;
import net.minecraft.client.renderer.BufferBuilder;

/**
 * Keeps dynamic RGB lighting on the final producer vertices.
 */
public final class PulsarBatchCompatibility {
    private static final boolean PRESENT = Mods.isModPresent("pulsar");

    private PulsarBatchCompatibility() {
    }

    /**
     * Raw mesh producers defer only while a live RGB draw needs vertex tinting.
     */
    public static boolean requiresVertexTint() {
        return PRESENT && PulsarVertexLighting.active();
    }

    /**
     * Resolves dynamic RGB before capture or direct upload bypasses the vanilla uploader.
     */
    public static void prepareVertices(BufferBuilder buffer) {
        if (PRESENT) PulsarVertexLighting.prepare(buffer);
    }
}
