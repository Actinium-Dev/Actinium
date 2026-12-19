package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.world.RenderSize;

import java.util.Objects;

/** A generated texture and the size at which it must be displayed. */
public record GeneratedFrame(int texture, RenderSize size) {
    public GeneratedFrame {
        if (texture <= 0) throw new IllegalArgumentException("Generated texture id must be positive");
        Objects.requireNonNull(size, "size");
    }
}