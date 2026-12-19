package com.gtnewhorizons.angelica.api.particles;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.mixinterface.features.iris.IndependentParticleDraw;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering.RenderScale;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleRenderingTest {
    private final Thread previousOwner = ClientRenderThread.get();
    private final Probe particle = new Probe();

    @BeforeEach
    void bindOwner() {
        ClientRenderThread.bind(Thread.currentThread());
    }

    @AfterEach
    void restoreOwner() {
        ClientRenderThread.bind(previousOwner);
    }

    @Test
    void registrationUsesIdentityAndAStableSnapshot() {
        final RenderScale half = p -> 0.5F;
        final RenderScale twice = p -> {
            assertSame(particle, p);
            ParticleRendering.removeRenderScale(half);
            return 2;
        };
        try {
            ParticleRendering.addRenderScale(twice);
            ParticleRendering.addRenderScale(twice);
            CompletableFuture.runAsync(() -> ParticleRendering.addRenderScale(half)).join();
            assertTrue(ParticleRendering.hasRenderScales());
            assertEquals(1, ParticleRendering.renderScale(particle));
            assertEquals(2, ParticleRendering.renderScale(particle));
        } finally {
            ParticleRendering.removeRenderScale(twice);
            ParticleRendering.removeRenderScale(half);
        }
        assertFalse(ParticleRendering.hasRenderScales());
        assertEquals(1, ParticleRendering.renderScale(particle));
    }

    @Test
    void rejectsInvalidFactorsEvenAfterZeroAndRejectsOverflow() {
        final RenderScale zero = p -> 0;
        ParticleRendering.addRenderScale(zero);
        try {
            assertEquals(0, ParticleRendering.renderScale(particle));
            for (float value : new float[]{-1, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
                final RenderScale invalid = p -> value;
                ParticleRendering.addRenderScale(invalid);
                try {
                    assertThrows(IllegalStateException.class, () -> ParticleRendering.renderScale(particle));
                } finally {
                    ParticleRendering.removeRenderScale(invalid);
                }
            }
        } finally {
            ParticleRendering.removeRenderScale(zero);
        }

        final RenderScale large = p -> Float.MAX_VALUE;
        final RenderScale twice = p -> 2;
        ParticleRendering.addRenderScale(large);
        ParticleRendering.addRenderScale(twice);
        try {
            assertThrows(IllegalStateException.class, () -> ParticleRendering.renderScale(particle));
        } finally {
            ParticleRendering.removeRenderScale(twice);
            ParticleRendering.removeRenderScale(large);
        }
    }

    @Test
    void sharedIndependentAndLitRenderersReceiveScaledAxesOnce() {
        final IndependentProbe independent = new IndependentProbe();
        final BufferBuilder buffer = new BufferBuilder(256);
        final RenderScale scale = p -> 2;
        ParticleRendering.addRenderScale(scale);
        try {
            ParticleRunSplitter.renderParticle(particle, null, buffer, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
            ParticleRunSplitter.renderLitParticle(particle, null, buffer, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
            ParticleRunSplitter.renderParticle(independent, null, buffer, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
            assertEquals(2, particle.calls);
            assertEquals(1, independent.calls);
        } finally {
            ParticleRendering.removeRenderScale(scale);
        }
    }

    @Test
    void captureForwardsScaledAxesOnceAndHonorsHiddenParticles() {
        final RenderScale scale = p -> p == particle ? 2 : 0;
        final Probe hidden = new Probe();
        ParticleRendering.addRenderScale(scale);
        try {
            ReplayCapture.renderWorld(true, 0, 0.5F, 0, args -> {
                ParticleRunSplitter.renderParticle(particle, null, null, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
                ParticleRunSplitter.renderParticle(hidden, null, null, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
                return null;
            });
            assertEquals(1, particle.calls);
            assertEquals(0, hidden.calls);
        } finally {
            ParticleRendering.removeRenderScale(scale);
        }
    }

    @Test
    void zeroSkipsGeometryAndSourceFailuresLeaveTheEnclosingDeclarationIntact() {
        final RenderScale zero = p -> 0;
        final IllegalArgumentException failure = new IllegalArgumentException("scale");
        final RenderScale broken = p -> { throw failure; };
        final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(Boolean.TRUE);
        ParticleRendering.addRenderScale(zero);
        try {
            ParticleRunSplitter.renderParticle(particle, null, null, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
            ParticleRunSplitter.renderLitParticle(particle, null, null, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle);
            assertEquals(0, particle.calls);
            ParticleRendering.addRenderScale(broken);
            assertSame(failure, assertThrows(IllegalArgumentException.class, () ->
                ParticleRunSplitter.renderLitParticle(particle, null, null, null, 0.5F, 1, 2, 3, 4, 5, Particle::renderParticle)));
            assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
        } finally {
            ParticleRendering.removeRenderScale(zero);
            ParticleRendering.removeRenderScale(broken);
            GbufferPrograms.endTranslucencyDeclaration(previous);
        }
    }

    @Test
    void nestedDrawsRestoreOverridesAndTranslucencyOnExceptionalExit() {
        final PassOverride caller = PassOverride.of(SpecialCondition.GLINT, Boolean.TRUE, WorldRenderingPhase.BLOCK_ENTITIES);
        caller.apply();
        try {
            final int outer = ParticleRendering.beginParticleDraw(true);
            try {
                assertEquals(WorldRenderingPhase.PARTICLES, GbufferPrograms.getOverridePhase());
                assertNull(GbufferPrograms.getSpecialCondition());
                assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
                GbufferPrograms.setTranslucencyDeclaration(Boolean.TRUE);
                final IllegalArgumentException failure = new IllegalArgumentException("particle");
                assertSame(failure, assertThrows(IllegalArgumentException.class, () -> {
                    final int inner = ParticleRendering.beginParticleDraw(true);
                    try {
                        assertThrows(IllegalStateException.class, () -> ParticleRendering.endParticleDraw(outer));
                        assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
                        throw failure;
                    } finally {
                        ParticleRendering.endParticleDraw(inner);
                    }
                }));
                assertEquals(WorldRenderingPhase.PARTICLES, GbufferPrograms.getOverridePhase());
                assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
            } finally {
                ParticleRendering.endParticleDraw(outer);
            }
            assertSame(caller, PassOverride.capture());
            assertThrows(IllegalStateException.class, () -> ParticleRendering.endParticleDraw(outer));
            assertThrows(IllegalStateException.class, () -> ParticleRendering.endParticleDraw(-1));
        } finally {
            caller.clear();
        }
    }

    @Test
    void withoutAPackOnlyTheRenderOwnerCanOpenOrCloseDraws() {
        final PassOverride before = PassOverride.capture();
        final int outer = ParticleRendering.beginParticleDraw();
        try {
            CompletableFuture.runAsync(() -> {
                assertThrows(IllegalStateException.class, ParticleRendering::beginParticleDraw);
                assertThrows(IllegalStateException.class, () -> ParticleRendering.endParticleDraw(outer));
            }).join();
            assertSame(before, PassOverride.capture());
        } finally {
            ParticleRendering.endParticleDraw(outer);
        }
    }

    private static class Probe extends Particle {
        int calls;

        Probe() {
            super(null, 0, 0, 0);
        }

        @Override
        public void renderParticle(BufferBuilder buffer, Entity entity, float ticks, float x, float xz,
                                   float z, float yz, float xy) {
            assertEquals(0.5F, ticks);
            assertEquals(2, x);
            assertEquals(4, xz);
            assertEquals(6, z);
            assertEquals(8, yz);
            assertEquals(10, xy);
            calls++;
        }
    }

    private static final class IndependentProbe extends Probe implements IndependentParticleDraw {}
}
