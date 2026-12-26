package com.gtnewhorizons.angelica.glsm.states;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.Objects;

@Getter @Setter
public class FogState implements ISettableState<FogState> {
    protected int fogMode = GL11.GL_EXP;
    protected final Vector3d fogColor = new Vector3d(0.0F, 0.0F, 0.0F);
    protected float fogAlpha = 1.0F;
    protected final FloatBuffer fogColorBuffer = FloatBuffer.allocate(4).put(3, fogAlpha);
    protected float density = 1.0F;
    protected float start;
    protected float end = 1.0F;
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Range savedRange;
    private boolean blindnessFog;
    public static final int DISTANCE_EYE_RADIAL = 0;
    public static final int DISTANCE_EYE_PLANE = 1;
    public static final int DISTANCE_EYE_PLANE_ABS = 2;

    /** Fog distance computation mode: one of the DISTANCE_* constants. */
    protected int fogDistanceMode = DISTANCE_EYE_PLANE_ABS;

    public boolean hasTemporaryRange() {
        return savedRange != null;
    }

    public boolean shouldPreserveCloudRange() {
        return blindnessFog || hasTemporaryRange();
    }

    public float getBaseEnd() {
        return savedRange == null ? end : savedRange.end();
    }

    public void setTemporaryLinearRange(float fogStart, float fogEnd) {
        savedRange = new Range(fogMode, start, end);
        fogMode = GL11.GL_LINEAR;
        start = fogStart;
        end = fogEnd;
    }

    public void restoreRange() {
        fogMode = savedRange.mode();
        start = savedRange.start();
        end = savedRange.end();
        savedRange = null;
    }

    private record Range(int mode, float start, float end) {
    }

    @Override
    public FogState set(FogState state) {
        this.fogMode = state.fogMode;
        this.fogColor.set(state.fogColor);
        this.fogAlpha = state.fogAlpha;
        this.fogColorBuffer.put(0, state.fogColorBuffer.get(0));
        this.fogColorBuffer.put(1, state.fogColorBuffer.get(1));
        this.fogColorBuffer.put(2, state.fogColorBuffer.get(2));
        this.fogColorBuffer.put(3, state.fogColorBuffer.get(3));
        this.density = state.density;
        this.start = state.start;
        this.end = state.end;
        this.savedRange = state.savedRange;
        this.blindnessFog = state.blindnessFog;
        this.fogDistanceMode = state.fogDistanceMode;
        return this;
    }
    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof FogState fogState)) return false;
        return fogMode == fogState.fogMode
            && fogDistanceMode == fogState.fogDistanceMode
            && Float.compare(fogState.fogAlpha, fogAlpha) == 0
            && Float.compare(fogState.density, density) == 0
            && Float.compare(fogState.start, start) == 0
            && Float.compare(fogState.end, end) == 0
            && fogColor.equals(fogState.fogColor)
            && Objects.equals(savedRange, fogState.savedRange)
            && blindnessFog == fogState.blindnessFog;
    }

    @Override
    public FogState copy() {
        return new FogState().set(this);
    }
}
