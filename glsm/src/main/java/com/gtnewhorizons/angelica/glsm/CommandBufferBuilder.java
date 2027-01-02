package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.recording.AccumulatedDraw;
import com.gtnewhorizons.angelica.glsm.recording.CommandBuffer;
import com.gtnewhorizons.angelica.glsm.recording.CommandBufferProcessor;

import java.util.List;

/**
 * Builds final command buffers from raw command buffers and compiled VBO data.
 * Bridges the gap between VBO compilation (glsm types) and buffer processing (recording types).
 */
public final class CommandBufferBuilder {

    private CommandBufferBuilder() {}

    /** Each draw's command index counts the raw commands that precede it. */
    public static void buildFromRawBuffer(
            CommandBuffer rawBuffer,
            List<AccumulatedDraw> accumulatedDraws,
            CommandBuffer finalBuffer) {

        rawBuffer.resetRead();
        int cmdIndex = 0;
        for (int rangeIndex = 0; rangeIndex < accumulatedDraws.size(); rangeIndex++) {
            final AccumulatedDraw draw = accumulatedDraws.get(rangeIndex);
            while (cmdIndex < draw.commandIndex && rawBuffer.hasRemaining()) {
                CommandBufferProcessor.copyCommand(rawBuffer, finalBuffer);
                cmdIndex++;
            }
            emitDrawRangeToBuffer(draw, finalBuffer, rangeIndex);
        }

        while (rawBuffer.hasRemaining()) {
            CommandBufferProcessor.copyCommand(rawBuffer, finalBuffer);
        }
    }

    private static void emitDrawRangeToBuffer(
            AccumulatedDraw draw,
            CommandBuffer out,
            int vboIdx) {

        if (draw.restoreData != null) {
            out.writeDrawRangeRestore(vboIdx, draw.restoreData);
            return;
        }

        out.writeDrawRange(vboIdx);
    }
}
