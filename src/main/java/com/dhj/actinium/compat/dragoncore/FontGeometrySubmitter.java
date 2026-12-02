package com.dhj.actinium.compat.dragoncore;

import java.nio.ByteBuffer;

/** Submits one contiguous run before its reusable vertex storage is overwritten. */
@FunctionalInterface
public interface FontGeometrySubmitter {
    /** Consumes the borrowed POSITION_TEX storage synchronously, without retaining it or reentering capture. */
    void submit(ByteBuffer vertices, int vertexCount, int texture, boolean textureEnabled,
                float red, float green, float blue, float alpha);
}
