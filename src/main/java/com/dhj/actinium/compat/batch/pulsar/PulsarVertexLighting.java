package com.dhj.actinium.compat.batch.pulsar;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.sumirelabs.pulsar.rgb.RgbDrawContext;
import com.sumirelabs.pulsar.rgb.RgbDrawState;
import com.sumirelabs.pulsar.rgb.RgbDynamicVertices;
import com.sumirelabs.pulsar.rgb.RgbVertexTint;
import net.minecraft.client.renderer.BufferBuilder;
import org.lwjgl.opengl.GL20;

/**
 * Loads Pulsar types only after its presence check succeeds.
 */
final class PulsarVertexLighting {
    private PulsarVertexLighting() {
    }

    static boolean active() {
        return requiresVertexTint(RgbDrawContext.state());
    }

    static boolean requiresVertexTint(RgbDrawState state) {
        return state.tint() != 0xffffff && state.tintsVertices(true, false);
    }

    static void prepare(BufferBuilder buffer) {
        if (active() && buffer.getVertexFormat().hasColor()
            && GLStateManager.glGetInteger(GL20.GL_CURRENT_PROGRAM) == 0) {
            apply(buffer, (RgbDynamicVertices) buffer, RgbDrawContext.state());
        }
    }

    static void apply(BufferBuilder buffer, RgbDynamicVertices vertices, RgbDrawState state) {
        RgbVertexTint.apply(buffer, vertices, 0, vertices.pulsar$rgbGeneration(), state);
    }
}
