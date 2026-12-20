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

    /** Returns true on the render thread after HUD capture until a UI is submitted or presentation starts. */
    public static boolean acceptsUi() {
        return WorldRenderFrames.acceptsUi();
    }

    /**
     * Replaces the automatic UI with a native-sized, premultiplied RGBA texture for this real frame.
     * Keep the image unchanged through presentation. Call once while acceptsUi() is true.
     */
    public static void submitUi(int texture) {
        WorldRenderFrames.submitUi(texture);
    }

    /** Deactivates the selected provider at the next world frame boundary. */
    public static void deactivate() {
        WorldRenderFrames.deactivateGeneration();
    }
}
