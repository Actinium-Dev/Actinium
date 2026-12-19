package com.dhj.actinium.api.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;

import java.util.Objects;

/**
 * A completed world image and borrowed output target for the world callbacks.
 * Camera and hand data are available to temporal sessions when captured. Frame generation also requests these captures.
 */
public record WorldRenderFrame(WorldRenderTarget source, WorldRenderTarget output, OpenGlFrame openGl,
                               CameraMatrices camera, HandMatrices hands, ProjectionJitter appliedJitter,
                               TemporalInputs temporalInputs) {
    /** Preserves the original binary constructor for callers that do not supply temporal inputs. */
    public WorldRenderFrame(WorldRenderTarget source, WorldRenderTarget output, OpenGlFrame openGl,
                            CameraMatrices camera, HandMatrices hands, ProjectionJitter appliedJitter) {
        this(source, output, openGl, camera, hands, appliedJitter, TemporalInputs.EMPTY);
    }

    public WorldRenderFrame {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(openGl, "openGl");
        Objects.requireNonNull(appliedJitter, "appliedJitter");
        Objects.requireNonNull(temporalInputs, "temporalInputs");
    }
}
