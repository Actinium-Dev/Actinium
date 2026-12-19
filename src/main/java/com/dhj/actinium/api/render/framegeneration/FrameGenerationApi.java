package com.dhj.actinium.api.render.framegeneration;

import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.render.world.WorldRenderFrames;

import java.util.Objects;

/** Public entry points for registering and selecting a frame generation provider. */
public final class FrameGenerationApi {
    private FrameGenerationApi() {
    }

    /** Registers a provider and returns the handle that owns the registration. */
    public static Registration register(String id, FrameGenerationProvider provider) {
        return WorldRenderFrames.registerGeneration(id, Objects.requireNonNull(provider, "provider"));
    }

    /** Activates a registered provider at the next world frame boundary. */
    public static void activate(String id) {
        WorldRenderFrames.activateGeneration(id);
    }

    /** Deactivates the selected provider at the next world frame boundary. */
    public static void deactivate() {
        WorldRenderFrames.deactivateGeneration();
    }
}