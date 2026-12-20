package com.gtnewhorizons.angelica.rendering.particles;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.render.TessellatorDrawRouter;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.DrawCallObserver;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.entity.Entity;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleSubmissionGLTest extends GLStateManagerIntegrationFixture {
    private final BufferBuilder buffer = new ParticleTestBuffer();
    private final List<Submission> draws = new ArrayList<>();
    private DrawCallObserver previous;

    private record Submission(int texture, boolean depth, int srcAlpha, float x) {}

    @BeforeEach
    void setup() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        installDefaultGlsmConfig();
        ShaderManager.enable();
        GLSMLighting.disableLighting();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMBlend.enableBlend();
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMMatrices.setModelViewMatrix(new Matrix4f());
        previous = GLSMHooks.drawCallObserver;
        GLSMHooks.drawCallObserver = flags -> draws.add(new Submission(GLStateManager.getBoundTextureForServerState(),
            GLStateManager.getDepthTest().isEnabled(), GLStateManager.getBlendState().getSrcAlpha(),
            GLSMMatrices.getModelViewMatrix().m30()));
    }

    @AfterEach
    void restore() {
        GLSMHooks.drawCallObserver = previous;
        DeferredDrawBatcher.discard();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void litCallbacksCanReopenTheirOwnBuilderAndMergeOnlyAdjacentDraws() {
        final int first = GLSMTextures.glGenTextures();
        final int second = GLSMTextures.glGenTextures();
        final Particle particle = new Particle(null, 0, 0, 0) {
            @Override
            public void renderParticle(BufferBuilder b, Entity viewer, float tick, float x, float xz,
                                       float z, float yz, float xy) {
                submit(b);
            }
        };
        try {
            ParticleRunSplitter.renderPass(true, () -> {
                for (int texture : new int[]{first, first, second, first}) {
                    GLStateManager.bindTexture(texture);
                    ParticleRunSplitter.renderLitParticle(particle, null, buffer, null, 0.5F,
                        1, 1, 0, 0, 0, Particle::renderParticle);
                    assertTrue(DeferredDrawBatcher.hasPendingDraws());
                }
            });
            assertEquals(List.of(first, second, first), draws.stream().map(Submission::texture).toList());
            assertFalse(DeferredDrawBatcher.isActive());
            assertNull(BatchStateGuard.liveDraw);
        } finally {
            GLSMTextures.glDeleteTextures(first);
            GLSMTextures.glDeleteTextures(second);
        }
    }

    @Test
    void mergesSeparatelyConstructedExplosionLayoutsAndKeepsTheNextFormatSeparate() {
        ParticleRunSplitter.renderPass(true, () -> {
            for (int pass = 0; pass < 2; pass++) {
                final VertexFormat layout = new VertexFormat(DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP)
                    .addElement(DefaultVertexFormats.NORMAL_3B).addElement(DefaultVertexFormats.PADDING_1B);
                buffer.begin(GL11.GL_QUADS, layout);
                for (int i = 0; i < 4; i++) {
                    buffer.pos(i / 2, i % 2, 0).tex(0, 0).color(255, 255, 255, 128)
                        .lightmap(240, 16).normal(0, 1, 0).endVertex();
                }
                assertTrue(TessellatorDrawRouter.draw(buffer, null));
            }
            assertTrue(draws.isEmpty());
            submit(buffer);
            assertEquals(1, draws.size());
        });
        assertEquals(2, draws.size());
    }

    @Test
    void separatesDepthAlphaAndMatrixChangesAndOrdersImmediateGeometry() {
        final int texture = GLStateManager.getBoundTextureForServerState();
        ParticleRendering.renderBatch(true, () -> {
            assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
            submit(buffer);
            submit(new ParticleTestBuffer());
            GLSMDepthStencilAlpha.disableDepthTest();
            submit(buffer);
            GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
            submit(buffer);
            GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(3, 0, 0));
            submit(buffer);
            buffer.begin(GL11.GL_TRIANGLE_STRIP, DefaultVertexFormats.POSITION_TEX_COLOR);
            writeVertices(buffer);
            assertTrue(TessellatorDrawRouter.draw(buffer, null));
            assertEquals(5, draws.size());
            submit(buffer);
        });
        final Submission translated = new Submission(texture, false, GL11.GL_ZERO, 3);
        assertEquals(List.of(new Submission(texture, true, GL11.GL_ONE, 0),
            new Submission(texture, false, GL11.GL_ONE, 0), new Submission(texture, false, GL11.GL_ZERO, 0),
            translated, translated, translated), draws);
        assertFalse(GLStateManager.getDepthTest().isEnabled());
    }

    @Test
    void failedNestedQueueDiscardsItsGeometryAndRestoresTheEnclosingQueue() {
        final IllegalStateException failure = new IllegalStateException("particle queue failed");
        final Boolean initial = GbufferPrograms.getDeclaredTranslucency();
        ParticleRendering.renderBatch(true, () -> {
            submit(buffer);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> ParticleRendering.renderBatch(false, () -> {
                assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
                submit(buffer);
                throw failure;
            })));
            assertEquals(1, draws.size());
            assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
            submit(buffer);
        });
        assertEquals(2, draws.size());
        assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
        assertFalse(DeferredDrawBatcher.isActive());
    }

    @Test
    void replayCaptureExecutesTheWholeQueueWithImmediateDraws() {
        ReplayCapture.renderWorld(true, 0L, 0.5F, 0, args -> {
            ParticleRendering.renderBatch(false, () -> {
                submit(buffer);
                submit(buffer);
                assertEquals(2, draws.size());
            });
            return null;
        });
    }

    private static void submit(BufferBuilder b) {
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        writeVertices(b);
        assertTrue(TessellatorDrawRouter.draw(b, null));
        assertEquals(0, b.getVertexCount());
    }

    private static void writeVertices(BufferBuilder b) {
        for (int i = 0; i < 4; i++) {
            b.pos(i / 2, i % 2, 0).tex(0, 0).color(255, 255, 255, 128).endVertex();
        }
    }
}
