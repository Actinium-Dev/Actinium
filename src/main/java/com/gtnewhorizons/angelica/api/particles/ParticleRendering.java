package com.gtnewhorizons.angelica.api.particles;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.client.particle.Particle;

import java.util.Arrays;
import java.util.Objects;

/** Particle billboard scaling and shader pack draws outside the particle manager. */
public final class ParticleRendering {
    private static volatile RenderScale[] sources = new RenderScale[0];
    private static final ObjectArrayList<DrawScope> draws = new ObjectArrayList<>();

    private record DrawScope(PassOverride pass, boolean savedMaterial) {}

    private ParticleRendering() {}

    /** Supplies a per-particle multiplier on the render thread. */
    @FunctionalInterface
    public interface RenderScale {
        /** Return one for unrelated particles, zero to hide a particle, or a positive finite factor. */
        float of(Particle particle);
    }

    /** Registers a source once by identity. Registration and removal are safe on any thread. */
    public static synchronized void addRenderScale(RenderScale source) {
        Objects.requireNonNull(source, "source");
        final RenderScale[] current = sources;
        for (RenderScale existing : current) {
            if (existing == source) return;
        }
        final RenderScale[] next = Arrays.copyOf(current, current.length + 1);
        next[current.length] = source;
        sources = next;
    }

    /** A draw already evaluating its snapshot may still call the removed source. */
    public static synchronized void removeRenderScale(RenderScale source) {
        final RenderScale[] current = sources;
        for (int i = 0; i < current.length; i++) {
            if (current[i] != source) continue;
            final RenderScale[] next = new RenderScale[current.length - 1];
            System.arraycopy(current, 0, next, 0, i);
            System.arraycopy(current, i + 1, next, i, next.length - i);
            sources = next;
            return;
        }
    }

    /** Returns whether any mod supplies particle sizes. */
    public static boolean hasRenderScales() {
        return sources.length != 0;
    }

    /**
     * Draws an external particle queue in the requested shader phase on the render thread.
     * The callback owns its begin/draw pairs and GL state. Adjacent compatible fixed-function
     * quad draws may merge. The callback also runs when batching is unavailable.
     */
    public static void renderBatch(boolean translucent, Runnable draw) {
        requireRenderThread();
        ParticleRunSplitter.renderBatch(translucent, Objects.requireNonNull(draw, "draw"));
    }

    /**
     * Returns the product for one draw. Actinium scales the billboard axes supplied to custom
     * renderers. Geometry independent of those axes can use this method for its own dimensions.
     * @throws IllegalStateException for a negative or non-finite factor or a non-finite result
     */
    public static float renderScale(Particle particle) {
        double product = 1;
        for (RenderScale source : sources) {
            final float factor = source.of(particle);
            if (factor < 0 || !Float.isFinite(factor)) {
                throw new IllegalStateException("Invalid particle scale " + factor + " from " + source);
            }
            product *= factor;
        }
        final float scale = (float) product;
        if (!Float.isFinite(scale)) {
            throw new IllegalStateException("Particle scale product exceeds float range: " + product);
        }
        return scale;
    }

    /**
     * Enters the pack's opaque particle phase on the render thread. The caller owns the buffer
     * and must submit it before calling {@link #endParticleDraw} in a finally block.
     * Without a shader pack only nesting is tracked.
     */
    public static int beginParticleDraw() {
        requireRenderThread();
        return beginParticleDraw(Iris.enabled && IrisApiV0Impl.INSTANCE.isShaderPackInUse());
    }

    static int beginParticleDraw(boolean shaderPackInUse) {
        final PassOverride pass = shaderPackInUse
            ? PassOverride.of(null, Boolean.FALSE, WorldRenderingPhase.PARTICLES) : null;
        final boolean savedMaterial = pass != null && ParticleIds.push();
        boolean applied = false;
        try {
            if (pass != null) {
                pass.apply();
                applied = true;
                if (savedMaterial) ParticleIds.bind(0);
            }
        } catch (RuntimeException | Error failure) {
            try {
                if (applied) pass.clear();
            } finally {
                ParticleIds.pop(savedMaterial);
            }
            throw failure;
        }
        draws.add(new DrawScope(pass, savedMaterial));
        return draws.size() - 1;
    }

    /** Restores the enclosing draw. Tokens must be closed innermost first on the render thread. */
    public static void endParticleDraw(int token) {
        requireRenderThread();
        if (token < 0 || token != draws.size() - 1) {
            throw new IllegalStateException("Expected the innermost particle draw, got token " + token);
        }
        final DrawScope scope = draws.pop();
        if (scope.pass() != null) {
            try {
                scope.pass().clear();
            } finally {
                ParticleIds.pop(scope.savedMaterial());
            }
        }
    }

    private static void requireRenderThread() {
        if (!ClientRenderThread.isCurrent()) {
            throw new IllegalStateException("Particle draws require the client render thread");
        }
    }
}
