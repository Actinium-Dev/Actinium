package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.DrawCommandList;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlIndexType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Executes a direct multidraw batch as individual glDrawElementsBaseVertex calls. Used for sections
 * with an active animation (each needs its own model offset) and for the INDIVIDUAL multidraw mode.
 */
public final class IndividualDrawEmitter {
    public void executeBatch(CommandList commandList, GlTessellation tessellation, GlPrimitiveType primitiveType,
                             DirectMultiDrawBatch batch) {
        int commandCount = batch.size();
        if (commandCount < 0 || commandCount > batch.capacity()) {
            throw new IllegalStateException("MultiDrawBatch command count exceeds its capacity");
        }
        if (commandCount == 0) {
            return;
        }

        try (DrawCommandList ignored = commandList.beginTessellating(tessellation)) {
            var terrain = batch.terrainCommands();
            var observation = terrain == null ? null : terrain.observation();
            if (observation == null) {
                draw(batch, primitiveType.getId(), 0, commandCount);
            } else {
                observation.direct(batch, (first, count) -> draw(batch, primitiveType.getId(), first, count));
            }
        }
    }

    private static void draw(DirectMultiDrawBatch batch, int mode, int first, int commands) {
        final int type = GlIndexType.UNSIGNED_INT.getFormatId();
        final int pointerSize = LWJGL.getPointerSize();
        int end = first + commands;
        for (int i = first; i < end; i++) {
            final int count = LWJGL.memGetInt(batch.pElementCount + (long) i * Integer.BYTES);
            if (count > 0) {
                LWJGL.glDrawElementsBaseVertex(
                    mode,
                    count,
                    type,
                    LWJGL.memGetAddress(batch.pElementPointer + (long) i * pointerSize),
                    LWJGL.memGetInt(batch.pBaseVertex + (long) i * Integer.BYTES)
                );
            }
        }
    }
}
