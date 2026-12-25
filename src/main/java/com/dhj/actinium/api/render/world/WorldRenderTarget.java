package com.dhj.actinium.api.render.world;

import java.util.Objects;

/** Active area from the lower-left pixel, texture storage size, and OpenGL color internal format. */
public record WorldRenderTarget(RenderSize size, RenderSize textureSize, int internalFormat) {
    public WorldRenderTarget {
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(textureSize, "textureSize");
        if (size.width() > textureSize.width() || size.height() > textureSize.height()) {
            throw new IllegalArgumentException("Render area exceeds texture storage");
        }
    }
}
