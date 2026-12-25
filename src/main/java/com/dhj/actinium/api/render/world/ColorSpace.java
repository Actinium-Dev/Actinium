package com.dhj.actinium.api.render.world;

/** Describes the transfer function of color data supplied with temporal inputs. */
public enum ColorSpace {
    /** The renderer did not declare a transfer function. */
    UNKNOWN,
    /** Color values are already linear with respect to light intensity. */
    LINEAR,
    /** Color values use the standard sRGB transfer function. */
    SRGB
}
