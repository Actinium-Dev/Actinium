package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputSource;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.opengl.GL30;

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
        if (entry == null || WorldComparison.isAuxiliaryView()) return TemporalInputs.EMPTY;
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            var inputs = Objects.requireNonNull(entry.source.provide(frame), "temporal inputs");
            RenderSize size = frame.source().size();
            MotionVectorFrame vectors = inputs.motionVectors();
            if (vectors != null) {
                if (!vectors.size().equals(size) || WorldTexture.require(vectors.texture(), size, "Motion") != GL30.GL_RG16F) {
                    throw new IllegalArgumentException("Motion must be an input-sized RG16F texture");
                }
                checkMask(vectors.coverageMaskTexture(), size, "Motion coverage");
            }
            if (inputs.exposureTexture() != null) {
                WorldTexture.requireRed(inputs.exposureTexture(), new RenderSize(1, 1), "Exposure");
            }
            checkMask(inputs.reactiveMaskTexture(), size, "Reactive mask");
            checkMask(inputs.transparencyMaskTexture(), size, "Transparency mask");
            return inputs;
        } catch (RuntimeException | Error failure) {
            WorldFrameDispatch.propagateFatal(failure);
            remove(entry);
            LogManager.getLogger("Actinium/WorldRendering").error("Disabled failing temporal input source", failure);
            return TemporalInputs.EMPTY;
        }
    }

    private static void checkMask(Integer texture, RenderSize size, String name) {
        if (texture != null) WorldTexture.requireRed(texture, size, name);
    }

    static synchronized void shutdown() {
        current = null;
        closed = true;
    }
}
