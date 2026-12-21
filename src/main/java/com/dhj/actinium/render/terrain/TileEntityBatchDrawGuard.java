package com.dhj.actinium.render.terrain;

import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;

import java.util.Objects;

/**
 * Protects Forge's shared tile entity batch from a second draw after nested world renderers flush it.
 */
public final class TileEntityBatchDrawGuard {
    private TileEntityBatchDrawGuard() {
    }

    /** Cancel a batch acquired with preDrawBatch without submitting partially built vertices. */
    public static void discard(TileEntityRendererDispatcher dispatcher) {
        dispatcher.drawingBatch = false;
        var buffer = dispatcher.batchBuffer.getBuffer();
        ((BufferBuilderExtension) buffer).actinium$discard();
        buffer.setTranslation(0, 0, 0);
    }

    /**
     * Draws a batch only while its BufferBuilder is still building, preserving failures from a real draw.
     */
    public static boolean drawIfBuilding(boolean building, Runnable draw) {
        Objects.requireNonNull(draw, "draw");
        if (!building) {
            return false;
        }

        draw.run();
        return true;
    }
}
