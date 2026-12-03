package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.recording.AccumulatedDraw;
import com.gtnewhorizons.angelica.glsm.recording.CommandBuffer;
import com.gtnewhorizons.angelica.glsm.recording.CommandBufferProcessor;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.List;

/**
 * Builds final command buffers from raw command buffers and compiled VBO data.
 * Bridges the gap between VBO compilation (glsm types) and buffer processing (recording types).
 */
public final class CommandBufferBuilder {

    private CommandBufferBuilder() {}

    /**
     * Build commands with transform collapsing optimization.
     * Accumulates MODELVIEW transforms and emits MultMatrix at barriers (draws, CallList).
     * Uses mergedRanges where consecutive same-transform draws are combined.
     */
    public static void buildFromRawBuffer(
            CommandBuffer rawBuffer,
            List<AccumulatedDraw> accumulatedDraws,
            CommandBuffer finalBuffer) {

        final var drawCount = accumulatedDraws.size();
        final Object[] drawArray = accumulatedDraws instanceof ObjectArrayList<AccumulatedDraw> list
            ? list.elements() : null;
        rawBuffer.resetRead();
        int cmdIndex = 0;
        int rangeIndex = 0;

        AccumulatedDraw draw;
        while (rawBuffer.hasRemaining()) {
            CommandBufferProcessor.copyCommand(rawBuffer, finalBuffer);

            while (rangeIndex < drawCount && (draw = (drawArray == null ? accumulatedDraws.get(rangeIndex) : (AccumulatedDraw) drawArray[rangeIndex])).commandIndex == cmdIndex) {
                emitDrawRangeToBuffer(draw, finalBuffer, rangeIndex);
                rangeIndex++;
            }

            cmdIndex++;
        }

        while (rangeIndex < drawCount) {
            emitDrawRangeToBuffer((drawArray == null ? accumulatedDraws.get(rangeIndex) : (AccumulatedDraw) drawArray[rangeIndex]), finalBuffer, rangeIndex);
            rangeIndex++;
        }
    }

    /**
     * Emit a draw range to the output buffer, with transform if needed.
     */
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
