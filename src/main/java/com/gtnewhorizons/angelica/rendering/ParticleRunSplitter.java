package com.gtnewhorizons.angelica.rendering;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.mixinterface.features.iris.IndependentParticleDraw;
import com.dhj.actinium.render.particle.ParticleDraw;
import com.dhj.actinium.render.particle.ParticleViewportCulling;
import com.dhj.actinium.resourcepack.sky.FireworkDraw;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleCloud;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.particle.ParticleSpell;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;

/** Splits shared runs when a particle needs a different shader program or its own buffer. */
public final class ParticleRunSplitter {

    private static boolean runTranslucent;
    private static boolean runOpen;
    private static boolean nestedBatcherActive;
    private static int nestedDrawMode;
    private static VertexFormat nestedVertexFormat;
    private static Boolean previousDeclaration;
    private static Particle independentDrawOwner;

    private ParticleRunSplitter() {}

    /** Owns the shader phase even when a scale source or particle renderer throws. */
    public static void renderPass(boolean lit, Runnable draw) {
        final int token = ParticleRendering.beginParticleDraw();
        try {
            if (lit) DeferredDrawBatcher.enter();
            else beginParticles();
            try {
                draw.run();
                DeferredDrawBatcher.exitAndFlush();
            } catch (RuntimeException | Error failure) {
                try {
                    if (!lit) ParticleInstancer.discardLayer();
                    DeferredDrawBatcher.discard();
                    discardBuffer(Tessellator.getInstance().getBuffer());
                    if (!lit) {
                        // Vanilla skips its depth, blend and alpha epilogue on a failed draw.
                        GLSMDepthStencilAlpha.glDepthMask(true);
                        GLSMBlend.disableBlend();
                        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1F);
                    }
                } catch (RuntimeException | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            } finally {
                if (!lit) endParticles();
            }
        } finally {
            ParticleRendering.endParticleDraw(token);
        }
    }

    /** External queues may nest in a shared run or a self-drawing particle callback. */
    public static void renderBatch(boolean translucent, Runnable draw) {
        final boolean reopen = beforeNestedDraw();
        final boolean resume = DeferredDrawBatcher.isActive();
        try {
            if (resume) DeferredDrawBatcher.exitAndFlush();
            final int token = ParticleRendering.beginParticleDraw();
            try {
                final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(translucent);
                try {
                    DeferredDrawBatcher.enter();
                    draw.run();
                    DeferredDrawBatcher.exitAndFlush();
                } catch (RuntimeException | Error failure) {
                    DeferredDrawBatcher.discard();
                    if (reopen) discardBuffer(Tessellator.getInstance().getBuffer());
                    throw failure;
                } finally {
                    GbufferPrograms.endTranslucencyDeclaration(previous);
                }
            } finally {
                ParticleRendering.endParticleDraw(token);
            }
        } finally {
            if (resume) DeferredDrawBatcher.enter();
            afterNestedDraw(reopen);
        }
    }

    private static void discardBuffer(BufferBuilder buffer) {
        if (buffer instanceof BufferBuilderExtension extension && extension.actinium$isDrawing()) {
            extension.actinium$discard();
        }
    }

    /** Culls and submits a particle while preserving the owning run's draw boundary. */
    public static void renderParticle(Particle particle, Viewport viewport, BufferBuilder buffer, Entity entity,
                                      float partialTicks, float rotationX, float rotationZ,
                                      float rotationYZ, float rotationXY, float rotationXZ, ParticleDraw draw) {
        final boolean capture = ReplayCapture.needsParticleCallbacks();
        if (!capture && !ParticleViewportCulling.isVisible(particle, viewport)) return;
        final boolean fireworkBlend = FireworkDraw.applies(particle);
        if (particle instanceof IndependentParticleDraw || fireworkBlend) {
            renderIndependent(particle, buffer, entity, partialTicks,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ, fireworkBlend, draw);
            return;
        }
        splitIfNeeded(particle, buffer);
        if (capture) {
            // The instancer normally owns the scale lookup, including zero-scale suppression.
            final float scale = ParticleRendering.renderScale(particle);
            if (scale == 0) return;
            bindRunParticleIds(buffer, particle);
            draw.render(particle, buffer, entity, partialTicks, rotationX * scale, rotationZ * scale,
                rotationYZ * scale, rotationXY * scale, rotationXZ * scale);
        } else if (!ParticleInstancer.renderParticle(particle, buffer, entity, partialTicks,
            rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ)) {
            draw.render(particle, buffer, entity, partialTicks,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);
        }
    }

    /** Looks up ordinary particle IDs only when the matching program consumes them. */
    public static void bindRunParticleIds(BufferBuilder run, Particle particle) {
        if (ParticleIds.programReadsMaterial()) bindRunParticleIds(run, ParticleIds.of(particle));
    }

    /** Submits existing vertices before changing the attribute shared by an ordinary draw. */
    public static void bindRunParticleIds(BufferBuilder run, int ids) {
        if (ParticleIds.isBound(ids)) return;
        final boolean reopen = run.getVertexCount() != 0 && beforeNestedDraw();
        try {
            ParticleIds.bind(ids);
        } finally {
            afterNestedDraw(reopen);
        }
    }

    /** Culls a self-drawing lit particle without starting a shared buffer run. */
    public static void renderLitParticle(Particle particle, Viewport viewport, BufferBuilder buffer, Entity entity,
                                         float partialTicks, float rotationX, float rotationZ,
                                         float rotationYZ, float rotationXY, float rotationXZ, ParticleDraw draw) {
        if (ReplayCapture.needsParticleCallbacks() || ParticleViewportCulling.isVisible(particle, viewport)) {
            renderWithTranslucency(particle, buffer, entity, partialTicks,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ, draw);
        }
    }

    /** The declaration influences later entity draws and must be restored after the pass. */
    public static void beginParticles() {
        runTranslucent = false;
        previousDeclaration = GbufferPrograms.beginTranslucencyDeclaration(Boolean.FALSE);
    }

    public static void endParticles() {
        runOpen = false;
        runTranslucent = false;
        final Boolean previous = previousDeclaration;
        previousDeclaration = null;
        GbufferPrograms.endTranslucencyDeclaration(previous);
    }

    /** Keep self-drawing particles immediate when ReplayMod needs each draw in submission order. */
    public static void beginBatching(boolean deferDraws) {
        if (ReplayCapture.needsParticleCallbacks()) return;
        ParticleInstancer.beginLayer();
        if (deferDraws) DeferredDrawBatcher.enter();
    }

    /** Starts a run that is not translucent, matching the pipeline's own default. */
    public static void beginRun() {
        runOpen = true;
        runTranslucent = false;
        GbufferPrograms.setTranslucencyDeclaration(Boolean.FALSE);
    }

    /**
     * Flushes the open particle run before another renderer uses the shared builder.
     * Returns whether the caller must reopen it with {@link #afterNestedDraw(boolean)}.
     */
    public static boolean beforeNestedDraw() {
        if (!runOpen) return false;
        final BufferBuilder run = Tessellator.getInstance().getBuffer();
        if (run instanceof BufferBuilderExtension extension && !extension.actinium$isDrawing()) return false;
        ParticleInstancer.endLayer();
        nestedDrawMode = run.getDrawMode();
        nestedVertexFormat = run.getVertexFormat();
        nestedBatcherActive = DeferredDrawBatcher.isActive();
        if (nestedBatcherActive) DeferredDrawBatcher.exitAndFlush();
        Tessellator.getInstance().draw();
        runOpen = false;
        return true;
    }

    /** Reopens the run flushed by {@link #beforeNestedDraw} with its original format. */
    public static void afterNestedDraw(boolean reopen) {
        if (!reopen) return;
        final BufferBuilder run = Tessellator.getInstance().getBuffer();
        run.begin(nestedDrawMode, nestedVertexFormat);
        runOpen = true;
        beginBatching(nestedBatcherActive);
    }

    /** Selects the particle program without taking ownership of the renderer's buffer. */
    public static void renderWithTranslucency(Particle particle, BufferBuilder buffer, Entity entity,
                                              float partialTicks, float rotationX, float rotationZ,
                                              float rotationYZ, float rotationXY, float rotationXZ, ParticleDraw draw) {
        final float scale = ParticleRendering.renderScale(particle);
        if (scale == 0) return;
        final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(isTranslucent(particle));
        final boolean savedMaterial = ParticleIds.push();
        try {
            if (savedMaterial) ParticleIds.bind(ParticleIds.of(particle));
            draw.render(particle, buffer, entity, partialTicks, rotationX * scale, rotationZ * scale,
                rotationYZ * scale, rotationXY * scale, rotationXZ * scale);
        } finally {
            try {
                ParticleIds.pop(savedMaterial);
            } finally {
                GbufferPrograms.endTranslucencyDeclaration(previous);
            }
        }
    }

    /** Runs a particle that owns its draw, with its own translucency and the shared builder idle. */
    public static void renderIndependent(Particle particle, BufferBuilder buffer, Entity entity,
                                         float partialTicks, float rotationX, float rotationZ,
                                         float rotationYZ, float rotationXY, float rotationXZ, ParticleDraw draw) {
        renderIndependent(particle, buffer, entity, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ,
            FireworkDraw.applies(particle), draw);
    }

    private static void renderIndependent(Particle particle, BufferBuilder buffer, Entity entity,
                                          float partialTicks, float rotationX, float rotationZ,
                                          float rotationYZ, float rotationXY, float rotationXZ, boolean fireworkBlend, ParticleDraw draw) {
        final float scale = ParticleRendering.renderScale(particle);
        if (scale == 0) return;
        final int mode = buffer.getDrawMode();
        final VertexFormat format = buffer.getVertexFormat();
        final boolean reopen = beforeNestedDraw();
        final Particle previousOwner = independentDrawOwner;
        if (reopen) independentDrawOwner = particle;
        try {
            final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(isTranslucent(particle));
            final boolean savedMaterial = ParticleIds.push();
            try {
                if (savedMaterial) ParticleIds.bind(ParticleIds.of(particle));
                if (fireworkBlend) {
                    FireworkDraw.render(particle, buffer, mode, format, entity, partialTicks, rotationX * scale,
                        rotationZ * scale, rotationYZ * scale, rotationXY * scale, rotationXZ * scale, draw);
                } else {
                    final int stateMask = particle instanceof IndependentParticleDraw independent
                        ? independent.actinium$independentDrawStateMask() : 0;
                    if (stateMask != 0) GLStateManager.pushState(stateMask);
                    try {
                        draw.render(particle, buffer, entity, partialTicks, rotationX * scale, rotationZ * scale,
                            rotationYZ * scale, rotationXY * scale, rotationXZ * scale);
                    } finally {
                        if (stateMask != 0) GLStateManager.popState();
                    }
                }
            } finally {
                try {
                    ParticleIds.pop(savedMaterial);
                } finally {
                    GbufferPrograms.endTranslucencyDeclaration(previous);
                }
            }
        } catch (RuntimeException | Error failure) {
            if (reopen) discardBuffer(buffer);
            throw failure;
        } finally {
            independentDrawOwner = previousOwner;
            afterNestedDraw(reopen);
        }
    }

    /** Returns whether this particle's enclosing run is already suspended by the splitter. */
    public static boolean ownsIndependentBoundary(Object particle) {
        return independentDrawOwner != null && independentDrawOwner == particle;
    }

    /** Flushes both batches before switching between the opaque and translucent programs. */
    public static void splitIfNeeded(Particle particle, BufferBuilder run) {
        if (!deferredPipelineActive()) return;

        final boolean translucent = isTranslucent(particle);
        if (translucent == runTranslucent) return;

        ParticleInstancer.endLayer();
        final boolean batcherWasActive = DeferredDrawBatcher.isActive();
        if (batcherWasActive) DeferredDrawBatcher.exitAndFlush();
        Tessellator.getInstance().draw();

        runTranslucent = translucent;
        GbufferPrograms.setTranslucencyDeclaration(translucent);

        run.begin(run.getDrawMode(), run.getVertexFormat());
        beginBatching(batcherWasActive);
    }

    private static boolean deferredPipelineActive() {
        return Iris.enabled && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline;
    }

    public static boolean currentRunTranslucent() {
        return runTranslucent;
    }

    /**
     * @param particle particle to classify
     * @return whether the particle belongs to the translucent particle program
     */
    public static boolean isTranslucent(Particle particle) {
        final TextureAtlasSprite texture = particle.particleTexture;
        if (texture != null) {
            return SpriteTransparencyLevel.Holder.getTransparencyLevel(texture) == SpriteTransparencyLevel.TRANSLUCENT;
        }

        return particle instanceof ParticleFirework.Spark
            || particle instanceof ParticleFirework.Overlay
            || particle instanceof ParticleFirework.Starter
            || particle instanceof ParticleSpell
            || particle instanceof ParticleCloud;
    }
}
