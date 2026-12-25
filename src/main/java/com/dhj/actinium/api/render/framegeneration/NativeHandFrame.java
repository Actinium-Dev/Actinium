package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;

import java.util.Objects;

/**
 * Native first-person geometry drawn after world reconstruction. The R8 coverage mask selects the
 * hand pixels, including stationary ones. R32F depth is the original window depth before GUI drawing.
 * The three textures are read-only and borrowed during generate().
 */
public record NativeHandFrame(MotionVectorFrame motionVectors, int depthTexture) {
    public NativeHandFrame {
        Objects.requireNonNull(motionVectors, "motionVectors");
        if (motionVectors.coverage() != Coverage.DYNAMIC_OBJECTS) {
            throw new IllegalArgumentException("Hand motion requires a separate coverage mask");
        }
        if (depthTexture <= 0 || depthTexture == motionVectors.texture()
            || depthTexture == motionVectors.coverageMaskTexture()) {
            throw new IllegalArgumentException("Hand depth requires a separate texture");
        }
    }
}
