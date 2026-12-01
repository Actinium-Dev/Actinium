package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;

import java.nio.ByteBuffer;

/** Owns backend resources for cubes that share one submitted part pose. */
public interface GpuCubeInstances {
    /** Selects the vertex program input layout produced by this backend. */
    Instancing instancing();

    /** Indicates that deferred local model poses can be evaluated before shared-cube drawing. */
    default boolean supportsLocalPoses() { return false; }

    /** Limits one compact reservation to the backend's actual transient input storage. */
    default int inputCapacityBytes() { return Integer.MAX_VALUE; }

    /** Reports contiguous input bytes available before a prepare would replace the current storage generation. */
    default int availableInputBytes() { return inputCapacityBytes(); }

    /** Includes backend-specific padding between part records and cube references. */
    default int inputBytes(int parts, int cubes) {
        return Math.addExact(Math.multiplyExact(parts, GpuCubeLayout.PART_STRIDE),
            Math.multiplyExact(cubes, GpuCubeLayout.REFERENCE_STRIDE));
    }

    /** Limits references when an implementation also owns an expanded output buffer. */
    default int maxCubes() { return Integer.MAX_VALUE; }

    /** Reports output records available before the next output generation is required. */
    default int availableCubes() { return maxCubes(); }

    /** Checks a prepared token without interpreting its backend-specific representation. */
    default boolean canReplay(long token, int preparedEpoch, int preparedBuffer) {
        return preparedEpoch == epoch() && preparedBuffer == bufferId();
    }

    /** Marks all previously prepared ranges as consumed by encoded draws before another storage generation starts. */
    default void finishDraws() {}

    /** Counts bytes copied through explicit upload operations, excluding mapped CPU writes. */
    default long copiedBytes() { return 0; }

    /** Registers immutable cube geometry and texture coordinates, returning its first descriptor index. */
    int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h);

    /** Retires an unreferenced geometry/region range after this frame's prepared draws finish. */
    void retire(CubeParams[] cubes, Object regionKey);

    /** Writes compact input directly into one backend reservation, returning its redraw token. */
    long prepare(int partCount, int cubeCount, GpuCubeInputWriter writer);

    /** Consumes borrowed compact input buffers and returns a token available for this frame's redraws. */
    long prepare(ByteBuffer parts, int partCount, ByteBuffer references, int cubeCount);

    /** Binds a prepared range after the caller has selected the unit-cube VAO. */
    void bind(long token);

    /** Restores storage bindings changed by the matching bind. */
    void unbind();

    /** Changes whenever a previously prepared token is no longer available. */
    int epoch();

    /** Identifies the current instance input buffer for redraw validity checks. */
    int bufferId();

    /** Reports resources owned by this implementation for the existing memory statistics. */
    long allocatedBytes();

    /** Discards retired geometry after all tokens in the current frame have been consumed. */
    void invalidateDescriptors();

    /** Advances transient storage after all draws in the caller's frame have been encoded. */
    void endFrame();

    /** Releases all static and transient resources. */
    void destroy();
}
