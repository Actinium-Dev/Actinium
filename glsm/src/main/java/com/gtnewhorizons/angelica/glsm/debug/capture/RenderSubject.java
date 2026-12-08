package com.gtnewhorizons.angelica.glsm.debug.capture;

import java.util.Map;
import java.util.Objects;

/** Copies object identity without retaining a world, renderer, entity or GPU resource. */
public record RenderSubject(Kind kind, Map<String, String> attributes) {
    public RenderSubject {
        Objects.requireNonNull(kind);
        if (kind == Kind.ANY) throw new IllegalArgumentException("ANY is a filter, not a render subject");
        attributes = Map.copyOf(attributes);
    }

    /** Identifies the rendering object against which capture filters are evaluated. */
    public enum Kind { ANY, FRAME, WORLD, ENTITY, BLOCK_ENTITY, SECTION, PASS, RESOURCE }
}
