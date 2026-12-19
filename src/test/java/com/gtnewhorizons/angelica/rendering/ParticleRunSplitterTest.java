package com.gtnewhorizons.angelica.rendering;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.render.particle.ParticleDraw;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleCloud;
import net.minecraft.client.particle.ParticleSpell;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleRunSplitterTest {

    @Test
    void panoramaAndBlendForwardBothParticleCallsOutsideTheMainViewport() {
        Viewport outside = new Viewport((x1, y1, z1, x2, y2, z2) -> false, new Vector3d());
        Particle normal = new PlainParticle();
        Particle lit = new PlainParticle();
        List<Particle> calls = new ArrayList<>();
        Runnable frame = () -> {
            ParticleDraw draw = ParticleDraw.forPass(args -> {
                assertEquals(0.25F, args[3]);
                assertEquals(List.of(1F, 2F, 3F, 4F, 5F), List.of(args[4], args[5], args[6], args[7], args[8]));
                calls.add((Particle) args[0]);
                return null;
            });
            ParticleRunSplitter.renderParticle(normal, outside, null, null, 0.25F, 1, 2, 3, 4, 5, draw);
            ParticleRunSplitter.renderLitParticle(lit, outside, null, null, 0.25F, 1, 2, 3, 4, 5, draw);
        };

        frame.run();
        assertTrue(calls.isEmpty());
        ReplayCapture.renderWorld(true, 0L, 0.25F, 42L, args -> {
            assertTrue(ReplayCapture.needsImmediateTerrain());
            assertFalse(ReplayCapture.exportingBlend());
            assertEquals(0.25F, args[0]);
            assertEquals(42L, args[1]);
            frame.run();
            return null;
        });
        assertEquals(List.of(normal, lit), calls);
        ReplayCapture.setExportingBlend(true);
        try {
            frame.run();
        } finally {
            ReplayCapture.setExportingBlend(false);
        }
        frame.run();
        assertEquals(List.of(normal, lit, normal, lit), calls);
    }

    @Test
    void restoresCaptureModeAfterNestedAndFailedFrames() {
        assertThrows(IllegalStateException.class, () -> ReplayCapture.renderWorld(true, 0, 0, 0, outer -> {
            ReplayCapture.renderWorld(false, 0, 0, 0, inner -> {
                assertTrue(ReplayCapture.needsImmediateTerrain());
                assertFalse(ReplayCapture.needsParticleCallbacks());
                return null;
            });
            assertTrue(ReplayCapture.needsParticleCallbacks());
            throw new IllegalStateException("failed frame");
        }));
        assertFalse(ReplayCapture.needsParticleCallbacks());
        assertFalse(ReplayCapture.needsImmediateTerrain());
    }

    @Test
    void treatsParticlesMarkedByTheirClassAsTranslucent() {
        assertTrue(ParticleRunSplitter.isTranslucent(new CloudProbe()));
        assertTrue(ParticleRunSplitter.isTranslucent(new SpellProbe()));
        assertFalse(ParticleRunSplitter.isTranslucent(new PlainParticle()));
    }

    @Test
    void leavesTheRunAloneWithoutADeferredPipeline() {
        final BufferBuilder run = new BufferBuilder(256);
        run.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
        ParticleRunSplitter.beginParticles();
        ParticleRunSplitter.beginRun();
        try {
            ParticleRunSplitter.splitIfNeeded(new CloudProbe(), run);

            assertFalse(ParticleRunSplitter.currentRunTranslucent(), "there is no particle program to switch to");
            assertEquals(0, run.getVertexCount(), "the run was neither drawn nor restarted");
            assertEquals(GL11.GL_QUADS, run.getDrawMode());
        } finally {
            run.finishDrawing();
            ParticleRunSplitter.endParticles();
        }
    }

    @Test
    void selfDrawingLitParticlesOwnTheSharedBufferAcrossConsecutiveDraws() {
        final BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        final SelfDrawingParticle particle = new SelfDrawingParticle();
        final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(Boolean.TRUE);
        try {
            ParticleRunSplitter.renderWithTranslucency(particle, buffer, null, 0.5F, 1, 1, 0, 0, 0, Particle::renderParticle);
            ParticleRunSplitter.renderWithTranslucency(particle, buffer, null, 0.5F, 1, 1, 0, 0, 0, Particle::renderParticle);

            assertEquals(2, particle.drawCount);
            assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
        } finally {
            GbufferPrograms.endTranslucencyDeclaration(previous);
        }
    }

    @Test
    void restoresTranslucencyWhenTheParticleThrows() {
        final Particle particle = new FailingParticle();
        final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(Boolean.TRUE);
        try {
            assertThrows(IllegalStateException.class, () -> ParticleRunSplitter.renderWithTranslucency(
                particle, null, null, 0.25F, 1, 2, 3, 4, 5, Particle::renderParticle));
            assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
        } finally {
            GbufferPrograms.endTranslucencyDeclaration(previous);
        }
    }

    /** The particle bodies keep their constructors {@code protected}, so the probes widen only those. */
    private static final class CloudProbe extends ParticleCloud {
        CloudProbe() {
            super(null, 4.0D, 5.0D, 6.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    private static final class SpellProbe extends ParticleSpell {
        SpellProbe() {
            super(null, 4.0D, 5.0D, 6.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    /** A particle whose class says nothing about translucency and which has no sprite. */
    private static final class PlainParticle extends Particle {
        PlainParticle() {
            super(null, 4.0D, 5.0D, 6.0D);
        }
    }

    private static final class SelfDrawingParticle extends Particle {
        private int drawCount;

        SelfDrawingParticle() {
            super(null, 0, 0, 0);
        }

        @Override
        public void renderParticle(BufferBuilder buffer, Entity entity, float partialTicks, float rotationX,
                                   float rotationZ, float rotationYZ, float rotationXY, float rotationXZ) {
            assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            Tessellator.getInstance().draw();
            drawCount++;
        }
    }

    private static final class FailingParticle extends Particle {
        FailingParticle() {
            super(null, 0, 0, 0);
        }

        @Override
        public void renderParticle(BufferBuilder buffer, Entity entity, float partialTicks, float rotationX,
                                   float rotationZ, float rotationYZ, float rotationXY, float rotationXZ) {
            assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
            assertEquals(0.25F, partialTicks);
            assertEquals(1, rotationX);
            assertEquals(2, rotationZ);
            assertEquals(3, rotationYZ);
            assertEquals(4, rotationXY);
            assertEquals(5, rotationXZ);
            throw new IllegalStateException("Particle draw failed");
        }
    }
}
