package com.dhj.actinium.compat.dragoncore;

/** Accumulates only adjacent equal-state font quads in their native drawing order. */
public interface OrderedFontGeometry {
    /** Selects the state for subsequent quads, submitting the preceding run when it differs. */
    void state(int texture, boolean textureEnabled, float red, float green, float blue, float alpha);

    /** Appends a native glyph strip in TL, BL, TR, BR order and converts it to a quad. */
    void glyph(float[] strip);

    /** Appends DragonCore's float-coordinate icon quad with the original UV arithmetic. */
    void icon(float x, float y, float u, float v, float width, float height, float textureWidth, float textureHeight);

    /** Reports synchronous submission so callbacks cannot append to its borrowed vertex storage. */
    boolean isSubmitting();

    /** Submits the current run before an external operation changes its rendering state. */
    void drain();
}
