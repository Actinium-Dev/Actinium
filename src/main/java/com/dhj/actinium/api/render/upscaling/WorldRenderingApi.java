package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.render.world.WorldRenderFrames;

/**
 * Registers and selects the addon that reconstructs the client world image.
 * Registration and selection calls may run on any thread. All provider and session callbacks run on the render thread.
 */
public final class WorldRenderingApi {
    private WorldRenderingApi() {
    }

    /** Registers a provider under a unique, nonblank addon-defined identifier. Duplicate ids are rejected. */
    public static Registration register(String id, WorldRenderProvider provider) {
        return WorldRenderFrames.register(id, provider);
    }

    /**
     * Requests activation of a registered id at the next outer world frame. Capability failures are logged
     * and cancel the request. Request activation again after restoring support.
     */
    public static void activate(String id) {
        WorldRenderFrames.activate(id);
    }

    /** Requests a return to native world drawing at the next outer world frame. */
    public static void deactivate() {
        WorldRenderFrames.deactivate();
    }
}
