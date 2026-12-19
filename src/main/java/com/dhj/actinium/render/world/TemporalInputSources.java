package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.world.TemporalInputSource;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import org.apache.logging.log4j.LogManager;

import java.util.Objects;

/** Resolves optional shader inputs once for both world consumers. */
public final class TemporalInputSources {
    private static volatile TemporalInputSources current;
    private static boolean closed;
    private final TemporalInputSource source;

    private TemporalInputSources(TemporalInputSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    public static synchronized Registration register(TemporalInputSource source) {
        if (closed || current != null) throw new IllegalStateException("Temporal input source unavailable");
        var entry = new TemporalInputSources(source);
        current = entry;
        return () -> remove(entry);
    }

    private static synchronized void remove(TemporalInputSources entry) {
        if (current == entry) current = null;
    }

    static TemporalInputs resolve(WorldRenderFrame frame) {
        var entry = current;
        if (entry == null) return TemporalInputs.EMPTY;
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            var inputs = Objects.requireNonNull(entry.source.provide(frame), "temporal inputs");
            if (inputs.motionVectors() != null && !inputs.motionVectors().size().equals(frame.source().size())) {
                throw new IllegalArgumentException("Motion vectors must match the source resolution");
            }
            return inputs;
        } catch (RuntimeException | Error failure) {
            WorldFrameDispatch.propagateFatal(failure);
            remove(entry);
            LogManager.getLogger("Actinium/WorldRendering").error("Disabled failing temporal input source", failure);
            return TemporalInputs.EMPTY;
        }
    }

    static synchronized void shutdown() {
        current = null;
        closed = true;
    }
}
