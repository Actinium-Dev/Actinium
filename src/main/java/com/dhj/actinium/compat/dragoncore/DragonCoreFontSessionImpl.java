package com.dhj.actinium.compat.dragoncore;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Preserves parser nesting while buffering only complete native glyph primitives. */
public final class DragonCoreFontSessionImpl implements DragonCoreFontSession {
    private static final Logger LOGGER = LogManager.getLogger("Actinium");
    private static final int TRIANGLE_STRIP = 5;
    private final OrderedFontGeometry geometry;
    private final BooleanSupplier captureAllowed;
    private final FontGeometryStateReader stateReader;
    private final float[] strip = new float[20];
    private Object[] renderers = new Object[4];
    private boolean[] eligibility = new boolean[4];
    private int[] suspensions = new int[4];
    private boolean[] parentGlyphs = new boolean[4];
    private int depth;
    private int suspended;
    private boolean glyphEligible;
    private boolean primitive;
    private boolean coordinateSet;
    private int vertexCount;
    private float u;
    private float v;

    public DragonCoreFontSessionImpl(OrderedFontGeometry geometry, BooleanSupplier captureAllowed,
                                    FontGeometryStateReader stateReader) {
        this.geometry = Objects.requireNonNull(geometry);
        this.captureAllowed = Objects.requireNonNull(captureAllowed);
        this.stateReader = Objects.requireNonNull(stateReader);
    }

    @Override
    public void enter(Object renderer, boolean eligible) {
        rejectOpenPrimitive("nested parser");
        geometry.drain();
        if (depth == renderers.length) {
            int size = depth * 2;
            renderers = Arrays.copyOf(renderers, size);
            eligibility = Arrays.copyOf(eligibility, size);
            suspensions = Arrays.copyOf(suspensions, size);
            parentGlyphs = Arrays.copyOf(parentGlyphs, size);
        }
        renderers[depth] = Objects.requireNonNull(renderer);
        eligibility[depth] = eligible;
        suspensions[depth] = suspended;
        parentGlyphs[depth] = glyphEligible;
        depth++;
        glyphEligible = false;
    }

    @Override
    public void leave() {
        if (depth == 0) throw failure("Parser scope closed without an active scope");
        try {
            rejectOpenPrimitive("parser return");
        } finally {
            try {
                geometry.drain();
            } finally {
                depth--;
                renderers[depth] = null;
                suspended = suspensions[depth];
                glyphEligible = parentGlyphs[depth];
            }
        }
    }

    @Override
    public boolean hasScope() {
        return depth != 0;
    }

    @Override
    public boolean isActive(Object renderer) {
        return depth != 0 && renderers[depth - 1] == renderer && eligibility[depth - 1]
            && suspended == 0 && !geometry.isSubmitting();
    }

    @Override
    public void enterGlyph(Object renderer, boolean eligible) {
        rejectOpenPrimitive("glyph entry");
        glyphEligible = isActive(renderer) && eligible;
        if (!glyphEligible) geometry.drain();
    }

    @Override
    public void leaveGlyph() {
        try {
            rejectOpenPrimitive("glyph return");
        } finally {
            glyphEligible = false;
        }
    }

    @Override
    public void suspend() {
        rejectOpenPrimitive("external call");
        geometry.drain();
        suspended++;
    }

    @Override
    public void resume() {
        if (suspended == 0) throw failure("Font capture resumed without a matching suspension");
        suspended--;
    }

    @Override
    public boolean beginPrimitive(Object renderer, int mode) {
        rejectOpenPrimitive("glBegin");
        if (!isActive(renderer) || !glyphEligible || mode != TRIANGLE_STRIP || !captureAllowed.getAsBoolean()) {
            geometry.drain();
            return false;
        }
        stateReader.select(geometry);
        primitive = true;
        coordinateSet = false;
        vertexCount = 0;
        return true;
    }

    @Override
    public boolean texCoord(float u, float v) {
        if (!primitive) return false;
        if (coordinateSet) throw failure("Captured glyph supplied two texture coordinates before a vertex");
        this.u = u;
        this.v = v;
        coordinateSet = true;
        return true;
    }

    @Override
    public boolean vertex(float x, float y, float z) {
        if (!primitive) return false;
        if (!coordinateSet || vertexCount == 4) throw failure("Captured glyph has an invalid POSITION_TEX vertex sequence");
        int offset = vertexCount++ * 5;
        strip[offset] = x;
        strip[offset + 1] = y;
        strip[offset + 2] = z;
        strip[offset + 3] = u;
        strip[offset + 4] = v;
        coordinateSet = false;
        return true;
    }

    @Override
    public boolean endPrimitive() {
        if (!primitive) return false;
        primitive = false;
        if (vertexCount != 4 || coordinateSet) throw failure("Captured glyph must finish with exactly four POSITION_TEX vertices");
        geometry.glyph(strip);
        return true;
    }

    @Override
    public boolean icon(Object renderer, float x, float y, float u, float v, float width, float height,
                        float textureWidth, float textureHeight) {
        rejectOpenPrimitive("icon draw");
        if (!isActive(renderer) || !captureAllowed.getAsBoolean()) {
            geometry.drain();
            return false;
        }
        stateReader.select(geometry);
        geometry.icon(x, y, u, v, width, height, textureWidth, textureHeight);
        return true;
    }

    private void rejectOpenPrimitive(String boundary) {
        if (!primitive) return;
        primitive = false;
        throw failure("Captured glyph primitive was incomplete before " + boundary);
    }

    private static IllegalStateException failure(String message) {
        LOGGER.error("DragonCore font geometry capture failed: {}", message);
        return new IllegalStateException(message);
    }
}
