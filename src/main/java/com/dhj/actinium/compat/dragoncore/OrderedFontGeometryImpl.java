package com.dhj.actinium.compat.dragoncore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/** Reuses one bounded POSITION_TEX buffer without sorting or retaining draw commands. */
public final class OrderedFontGeometryImpl implements OrderedFontGeometry {
    private static final int FLOATS_PER_VERTEX = 5;
    private static final int QUAD_BYTES = 4 * FLOATS_PER_VERTEX * Float.BYTES;
    private final ByteBuffer vertices;
    private final FontGeometrySubmitter submitter;
    private int texture;
    private boolean textureEnabled;
    private float red;
    private float green;
    private float blue;
    private float alpha;
    private boolean stateSelected;
    private boolean submitting;

    public OrderedFontGeometryImpl(ByteBuffer vertices, FontGeometrySubmitter submitter) {
        if (vertices.capacity() < QUAD_BYTES || vertices.capacity() % QUAD_BYTES != 0) {
            throw new IllegalArgumentException("Font geometry storage must contain whole quads");
        }
        this.vertices = vertices.clear().order(ByteOrder.nativeOrder());
        this.submitter = Objects.requireNonNull(submitter);
    }

    @Override
    public void state(int texture, boolean textureEnabled, float red, float green, float blue, float alpha) {
        rejectSubmissionReentry();
        if (stateSelected && (this.texture != texture || this.textureEnabled != textureEnabled
                || bits(this.red) != bits(red) || bits(this.green) != bits(green)
                || bits(this.blue) != bits(blue) || bits(this.alpha) != bits(alpha))) {
            drain();
        }
        this.texture = texture;
        this.textureEnabled = textureEnabled;
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.alpha = alpha;
        stateSelected = true;
    }

    @Override
    public void glyph(float[] strip) {
        if (strip.length != 4 * FLOATS_PER_VERTEX) {
            throw new IllegalArgumentException("A glyph strip must contain exactly four POSITION_TEX vertices");
        }
        reserveQuad();
        vertex(strip, 0);
        vertex(strip, 1);
        vertex(strip, 3);
        vertex(strip, 2);
    }

    @Override
    public void icon(float x, float y, float u, float v, float width, float height, float textureWidth, float textureHeight) {
        reserveQuad();
        float inverseWidth = 1.0F / textureWidth;
        float inverseHeight = 1.0F / textureHeight;
        vertex(x, y + height, 0, u * inverseWidth, (v + height) * inverseHeight);
        vertex(x + width, y + height, 0, (u + width) * inverseWidth, (v + height) * inverseHeight);
        vertex(x + width, y, 0, (u + width) * inverseWidth, v * inverseHeight);
        vertex(x, y, 0, u * inverseWidth, v * inverseHeight);
    }

    @Override
    public void drain() {
        int byteCount = vertices.position();
        if (byteCount == 0) return;
        ByteBuffer run = vertices.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
        run.flip();
        vertices.clear();
        submitting = true;
        try {
            submitter.submit(run, byteCount / (FLOATS_PER_VERTEX * Float.BYTES), texture, textureEnabled, red, green, blue, alpha);
        } finally {
            submitting = false;
        }
    }

    @Override
    public boolean isSubmitting() {
        return submitting;
    }

    private void rejectSubmissionReentry() {
        if (submitting) throw new IllegalStateException("Font geometry cannot be appended during synchronous submission");
    }

    private void reserveQuad() {
        rejectSubmissionReentry();
        if (!stateSelected) throw new IllegalStateException("Font geometry requires a selected state");
        if (vertices.remaining() < QUAD_BYTES) drain();
    }

    private void vertex(float[] source, int index) {
        int offset = index * FLOATS_PER_VERTEX;
        vertex(source[offset], source[offset + 1], source[offset + 2], source[offset + 3], source[offset + 4]);
    }

    private void vertex(float x, float y, float z, float u, float v) {
        vertices.putFloat(x).putFloat(y).putFloat(z).putFloat(u).putFloat(v);
    }

    private static int bits(float value) {
        return Float.floatToRawIntBits(value);
    }
}
