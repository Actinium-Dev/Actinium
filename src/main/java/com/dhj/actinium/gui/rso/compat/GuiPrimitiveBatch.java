package com.dhj.actinium.gui.rso.compat;

import net.minecraft.util.ResourceLocation;

import java.util.Objects;

/** Retains only adjacent GUI quads with identical material and clipping targets. */
final class GuiPrimitiveBatch {
    /** Draws one contiguous range without retaining the reusable array storage. */
    interface Sink {
        /** Consumes the queued coordinates, colors, material and target in submission order. */
        void draw(int pipeline, ResourceLocation texture, int target, boolean scissor,
            int scissorX, int scissorY, int scissorWidth, int scissorHeight,
            float[] quads, int[] colors, int count);
    }

    private static final int CAPACITY = 256;
    private static final int QUAD_FLOATS = 8;
    private final Sink sink;
    private final float[] quads = new float[CAPACITY * QUAD_FLOATS];
    private final int[] colors = new int[CAPACITY];
    private int count;
    private int pipeline, target;
    private boolean scissor;
    private int scissorX, scissorY, scissorWidth, scissorHeight;
    private ResourceLocation texture;

    GuiPrimitiveBatch(Sink sink) {
        this.sink = sink;
    }

    void add(int pipeline, ResourceLocation texture, int target, boolean scissor,
        int scissorX, int scissorY, int scissorWidth, int scissorHeight,
        float x1, float y1, float x2, float y2, float u1, float v1, float u2, float v2, int color) {
        if (count != 0 && (count == CAPACITY || this.pipeline != pipeline || this.target != target
            || !Objects.equals(this.texture, texture) || this.scissor != scissor
            || (scissor && (this.scissorX != scissorX || this.scissorY != scissorY
            || this.scissorWidth != scissorWidth || this.scissorHeight != scissorHeight)))) flush();
        if (count == 0) {
            this.pipeline = pipeline;
            this.texture = texture;
            this.target = target;
            this.scissor = scissor;
            this.scissorX = scissorX;
            this.scissorY = scissorY;
            this.scissorWidth = scissorWidth;
            this.scissorHeight = scissorHeight;
        }
        final int offset = count * QUAD_FLOATS;
        quads[offset] = x1;
        quads[offset + 1] = y1;
        quads[offset + 2] = x2;
        quads[offset + 3] = y2;
        quads[offset + 4] = u1;
        quads[offset + 5] = v1;
        quads[offset + 6] = u2;
        quads[offset + 7] = v2;
        colors[count++] = color;
    }

    void flush() {
        if (count == 0) return;
        final int pending = count;
        count = 0;
        sink.draw(pipeline, texture, target, scissor, scissorX, scissorY, scissorWidth, scissorHeight,
            quads, colors, pending);
    }

    void callback(Runnable action) {
        flush();
        try {
            action.run();
        } finally {
            flush();
        }
    }
}
