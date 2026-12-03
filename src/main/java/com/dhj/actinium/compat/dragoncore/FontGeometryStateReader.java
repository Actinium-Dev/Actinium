package com.dhj.actinium.compat.dragoncore;

/** Samples the native drawing state immediately before accepting a glyph or icon. */
@FunctionalInterface
public interface FontGeometryStateReader {
    /** Selects the cached texture, enable state and exact floating-point color for this primitive. */
    void select(OrderedFontGeometry geometry);
}
