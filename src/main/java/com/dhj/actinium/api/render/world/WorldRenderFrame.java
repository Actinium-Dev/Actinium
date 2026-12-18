package com.dhj.actinium.api.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;

import java.util.Objects;

/**
 * A completed world image and borrowed output target for the upscale callback.
 * Camera and hand data are available to temporal sessions when captured. Spatial sessions receive null.
 */
public record WorldRenderFrame(WorldRenderTarget source, WorldRenderTarget output, OpenGlFrame openGl,
                               CameraMatrices camera, HandMatrices hands, ProjectionJitter appliedJitter) {
    public WorldRenderFrame {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(openGl, "openGl");
        Objects.requireNonNull(appliedJitter, "appliedJitter");
    }
}
