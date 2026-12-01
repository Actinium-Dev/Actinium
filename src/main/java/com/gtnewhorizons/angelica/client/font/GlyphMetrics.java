package com.gtnewhorizons.angelica.client.font;

/** Reusable output for one glyph lookup; values are valid after a successful provider read. */
public final class GlyphMetrics {

    /** Left texture coordinate. */
    public float uStart;
    /** Top texture coordinate. */
    public float vStart;
    /** Horizontal cursor advance before renderer scaling. */
    public float xAdvance;
    /** Glyph width before renderer scaling. */
    public float glyphWidth;
    /** Horizontal texture extent. */
    public float uSize;
    /** Vertical texture extent. */
    public float vSize;

    /** Replaces all values so callers can reuse the same output for consecutive glyphs. */
    public void set(float uStart, float vStart, float xAdvance, float glyphWidth, float uSize, float vSize) {
        this.uStart = uStart;
        this.vStart = vStart;
        this.xAdvance = xAdvance;
        this.glyphWidth = glyphWidth;
        this.uSize = uSize;
        this.vSize = vSize;
    }
}
