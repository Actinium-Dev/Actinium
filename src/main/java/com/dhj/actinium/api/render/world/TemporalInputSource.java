package com.dhj.actinium.api.render.world;

import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.render.world.TemporalInputSources;

/** Supplies external temporal inputs during the world-frame callback. */
@FunctionalInterface
public interface TemporalInputSource {
    /** Installs the single active source. Close the registration before replacing it. */
    static Registration register(TemporalInputSource source) {
        return TemporalInputSources.register(source);
    }

    /** Reads the world without modifying its targets. Keep supplied textures alive through world presentation. */
    TemporalInputs provide(WorldRenderFrame frame);
}
