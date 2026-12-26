package com.gtnewhorizons.angelica.rendering.particles;

import com.dhj.actinium.render.TessellatorDrawRouter;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering.RenderScale;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleQuadMesh;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.DrawCallObserver;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.rendering.ParticleItemPickupRenderer;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.tesr.InstanceRing;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.TesrInstancingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleInstancingGLTest extends GLStateManagerIntegrationFixture {

    private static final float HALF = 0.35F;
    private static final int COLOR = 0x80402010;
    private static final int LIGHT = 0x00F000A0;

    private static final float ROT_X = 0.36F;
    private static final float ROT_XZ = 0.21F;
    private static final float ROT_Z = 0.48F;
    private static final float ROT_YZ = 0.13F;
    private static final float ROT_XY = 0.27F;

    private final ParticleParams decoded = new ParticleParams();
    private DrawCallObserver previousObserver;

    @BeforeEach
    void bindContext() {
        WindowBackends.useSdl();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        installDefaultGlsmConfig();
        ShaderManager.enable();
        ParticleInstancer.clear();
        TesrBatchRenderer.INSTANCE.instanceRing().delete();
        previousObserver = GLSMHooks.drawCallObserver;
    }

    @AfterEach
    void restore() {
        GLSMHooks.drawCallObserver = previousObserver;
        ParticleInstancer.clear();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "the particle draw path must leave no GL error");
    }

    @Test
    void uploadsTheInstanceLayoutAndDrawsTheRunOnce() {
        final IntList observedFlags = new IntArrayList();
        GLSMHooks.drawCallObserver = observedFlags::add;

        final long capturedBefore = ParticleInstancer.getCaptured();
        final long drawsBefore = ParticleInstancer.getDraws();
        final BufferBuilder run = beginRun();
        ParticleInstancer.beginLayer();
        final float[] centers = {4.0F, -2.0F, 9.0F};
        for (float x : centers) {
            assertTrue(ParticleInstancer.renderParticle(new CaptureParticle(x), run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        }
        assertTrue(observedFlags.isEmpty(), "ordinary particles stay queued until the end of the layer");
        ParticleInstancer.endLayer();
        assertEquals(0, run.getVertexCount(), "decoded quads must not also reach the layer's final draw");
        assertTrue(TessellatorDrawRouter.draw(run, null));

        assertEquals(capturedBefore + centers.length, ParticleInstancer.getCaptured());
        assertEquals(drawsBefore + 1, ParticleInstancer.getDraws());

        final ByteBuffer instance = readBackInstances(centers.length);
        for (int i = 0; i < centers.length; i++) {
            assertEquals(centers[i], instance.getFloat(i * ParticleInstancedAttribs.STRIDE + ParticleInstancedAttribs.OFFSET_CENTER_HALF), 1.0e-5F);
        }
        assertEquals(5.0F, instance.getFloat(ParticleInstancedAttribs.OFFSET_CENTER_HALF + 4));
        assertEquals(6.0F, instance.getFloat(ParticleInstancedAttribs.OFFSET_CENTER_HALF + 8));
        assertEquals(HALF, instance.getFloat(ParticleInstancedAttribs.OFFSET_CENTER_HALF + 12), 1.0e-5F);
        assertEquals(0.75F, instance.getFloat(ParticleInstancedAttribs.OFFSET_UV), 1.0e-5F);
        assertEquals(0.5F, instance.getFloat(ParticleInstancedAttribs.OFFSET_UV + 4), 1.0e-5F);
        assertEquals(0.25F, instance.getFloat(ParticleInstancedAttribs.OFFSET_UV + 8), 1.0e-5F);
        assertEquals(0.125F, instance.getFloat(ParticleInstancedAttribs.OFFSET_UV + 12), 1.0e-5F);
        assertEquals(COLOR, instance.getInt(ParticleInstancedAttribs.OFFSET_COLOR));
        assertEquals(LIGHT & 0xFFFF, instance.getFloat(ParticleInstancedAttribs.OFFSET_LIGHTMAP));
        assertEquals((LIGHT >>> 16) & 0xFFFF, instance.getFloat(ParticleInstancedAttribs.OFFSET_LIGHTMAP + 4));

        assertEquals(1, observedFlags.size(), "the batch submits exactly one draw");
        final int flags = observedFlags.getInt(0);
        assertTrue((flags & VertexFlags.TEXTURE_BIT) != 0, "the particle program samples the bound texture");
        assertTrue((flags & VertexFlags.COLOR_BIT) != 0, "the particle program takes its colour from the instance");
        assertTrue((flags & VertexFlags.BRIGHTNESS_BIT) != 0, "the particle program takes its lightmap from the instance");
    }

    @Test
    void directAndCapturedInstancesMatchOrdinaryVerticesWithDifferentScalesInOneRun() {
        final Particle direct = new Particle(null, 4, 5, 6) {
            @Override
            public int getBrightnessForRender(float partialTick) {
                return LIGHT;
            }
        };
        final Particle captured = new CaptureParticle();
        final Particle[] particles = {direct, captured};
        final int[] evaluations = {0};
        final RenderScale scale = p -> {
            evaluations[0]++;
            return p == direct ? 2 : 0.5F;
        };
        final BufferBuilder ordinary = beginRun();
        final BufferBuilder instanced = beginRun();
        final long directBefore = ParticleInstancer.getDirect();
        final long capturedBefore = ParticleInstancer.getCaptured();
        ParticleRendering.addRenderScale(scale);
        try {
            for (Particle particle : particles) {
                ParticleRunSplitter.renderParticle(particle, null, ordinary, null, 0.5F,
                    ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, Particle::renderParticle);
            }
            ParticleInstancer.beginLayer();
            try {
                for (Particle particle : particles) {
                    ParticleRunSplitter.renderParticle(particle, null, instanced, null, 0.5F,
                        ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, Particle::renderParticle);
                }
            } finally {
                ParticleInstancer.endLayer();
            }
        } finally {
            ParticleRendering.removeRenderScale(scale);
        }

        assertEquals(4, evaluations[0]);
        assertEquals(directBefore + 1, ParticleInstancer.getDirect());
        assertEquals(capturedBefore + 1, ParticleInstancer.getCaptured());
        assertEquals(0, instanced.getVertexCount());
        final ByteBuffer instances = readBackInstances(particles.length);
        for (int i = 0; i < particles.length; i++) {
            assertTrue(ParticleQuadDecoder.decode(ordinary.getByteBuffer(), i * ParticleQuadMesh.VERTEX_COUNT,
                ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, decoded));
            final int offset = i * ParticleInstancedAttribs.STRIDE + ParticleInstancedAttribs.OFFSET_CENTER_HALF;
            assertEquals(decoded.half, instances.getFloat(offset + 12), 1.0e-5F);
            assertEquals(decoded.centerX, instances.getFloat(offset), 1.0e-5F);
        }
        assertEquals(HALF * 0.5F, decoded.half, 1.0e-5F);
    }

    @Test
    void bindFailureRestoresTheOrdinaryPass() {
        verifyFailedVariant(true);
    }

    @Test
    void drawFailureRestoresTheOrdinaryPass() {
        verifyFailedVariant(false);
    }

    private void verifyFailedVariant(boolean failOnBind) {
        final IllegalStateException failure = new IllegalStateException(failOnBind ? "bind" : "draw");
        final IllegalStateException cleanup = new IllegalStateException("rebind");
        final var pipeline = new TesrInstancingPipeline() {
            Instancing active = Instancing.NONE;

            @Override
            public void rebindCurrentPass() {
                if (active == Instancing.NONE) return;
                active = Instancing.NONE;
                if (!failOnBind) throw cleanup;
            }

            @Override
            public boolean hasInstancedVariant(Instancing kind) {
                return kind == Instancing.PARTICLE;
            }

            @Override
            public void bindInstancedVariant(Instancing kind) {
                active = kind;
                if (failOnBind) throw failure;
            }
        };
        GLSMHooks.drawCallObserver = flags -> {
            assertEquals(Instancing.PARTICLE, pipeline.active);
            throw failure;
        };
        final Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(Boolean.FALSE);
        try {
            final BufferBuilder run = beginRun();
            ParticleInstancer.beginLayer(pipeline);
            assertTrue(ParticleInstancer.renderParticle(new CaptureParticle(), run, null, 0.5F,
                ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
            assertSame(failure, assertThrows(IllegalStateException.class, ParticleInstancer::endLayer));
            assertEquals(Instancing.NONE, pipeline.active);
            if (!failOnBind) assertArrayEquals(new Throwable[]{cleanup}, failure.getSuppressed());
        } finally {
            GbufferPrograms.endTranslucencyDeclaration(previous);
        }
    }

    @Test
    void failedScaleDiscardsTheActiveRunAndRestoresTheCaller() {
        final IllegalArgumentException failure = new IllegalArgumentException("scale");
        final Particle failing = new CaptureParticle();
        final RenderScale broken = particle -> {
            if (particle == failing) throw failure;
            return 1;
        };
        final long drawsBefore = ParticleInstancer.getDraws();
        final long capturedBefore = ParticleInstancer.getCaptured();
        final PassOverride caller = PassOverride.of(null, Boolean.TRUE, WorldRenderingPhase.TERRAIN_SOLID);
        caller.apply();
        try {
            final BufferBuilder run = beginRun();
            ParticleRendering.addRenderScale(broken);
            try {
                assertSame(failure, assertThrows(IllegalArgumentException.class, () ->
                    ParticleRunSplitter.renderPass(false, () -> {
                        ParticleRunSplitter.beginRun();
                        ParticleInstancer.beginLayer();
                        DeferredDrawBatcher.enter();
                        ParticleRunSplitter.renderParticle(new CaptureParticle(), null, run, null, 0.5F,
                            ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, Particle::renderParticle);
                        ParticleRunSplitter.renderParticle(failing, null, run, null, 0.5F,
                            ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, Particle::renderParticle);
                    })));
            } finally {
                ParticleRendering.removeRenderScale(broken);
            }
            assertEquals(capturedBefore + 1, ParticleInstancer.getCaptured());
            ParticleInstancer.endLayer();
            assertEquals(drawsBefore, ParticleInstancer.getDraws());
            assertSame(caller, PassOverride.capture());
            assertFalse(DeferredDrawBatcher.isActive());
            assertFalse(ParticleRunSplitter.beforeNestedDraw());
            assertFalse(ParticleInstancer.renderParticle(new CaptureParticle(), run, null, 0.5F,
                ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        } finally {
            caller.clear();
        }
    }

    @Test
    void failedPickupRestoresTheParticleProgram() {
        final PassOverride particles = PassOverride.of(null, Boolean.FALSE, WorldRenderingPhase.PARTICLES);
        particles.apply();
        try {
            final IllegalArgumentException failure = new IllegalArgumentException("pickup");
            assertSame(failure, assertThrows(IllegalArgumentException.class, () ->
                ParticleItemPickupRenderer.render(() -> {
                    assertEquals(WorldRenderingPhase.ENTITIES, GbufferPrograms.getOverridePhase());
                    throw failure;
                }, true)));
            assertSame(particles, PassOverride.capture());
        } finally {
            particles.clear();
        }
    }

    @Test
    void aLaterBillboardCannotOvertakeAnUndecodableQuad() {
        final BufferBuilder run = beginRun();
        final Particle gradient = new CaptureParticle() {
            @Override
            public void renderParticle(BufferBuilder buffer, Entity entity, float ticks, float x, float xz,
                                       float z, float yz, float xy) {
                super.renderParticle(buffer, entity, ticks, x, xz, z, yz, xy);
                buffer.putColorRGB_F(1.0F, 0.0F, 0.0F, 1);
            }
        };
        ParticleInstancer.beginLayer();
        assertTrue(ParticleInstancer.renderParticle(gradient, run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        assertEquals(4, run.getVertexCount());
        final long before = ParticleInstancer.getDraws();
        assertTrue(ParticleInstancer.renderParticle(new CaptureParticle(-2.0F), run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        ParticleInstancer.endLayer();

        assertEquals(before, ParticleInstancer.getDraws());
        assertEquals(8, run.getVertexCount());
        final ParticleParams tail = new ParticleParams();
        assertTrue(ParticleQuadDecoder.decode(run.getByteBuffer(), 4, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, tail));
        assertEquals(-2.0F, tail.centerX, 1.0e-5F);
        assertTrue(TessellatorDrawRouter.draw(run, null));
    }

    @Test
    void terrainMetadataAddedByTheParticleKeepsItsQuadInTheRun() {
        final ParticleTestBuffer run = beginRun();
        final IntList submissions = new IntArrayList();
        GLSMHooks.drawCallObserver = flags -> submissions.add(run.getVertexCount());
        final Particle particle = new CaptureParticle() {
            @Override
            public void renderParticle(BufferBuilder buffer, Entity entity, float ticks, float x, float xz,
                                       float z, float yz, float xy) {
                super.renderParticle(buffer, entity, ticks, x, xz, z, yz, xy);
                run.markTerrainMetadata();
            }
        };
        ParticleInstancer.beginLayer();
        assertTrue(ParticleInstancer.renderParticle(particle, run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        ParticleInstancer.endLayer();
        assertTrue(submissions.isEmpty(), "the tagged quad must not produce an instance draw");
        assertTrue(TessellatorDrawRouter.draw(run, null));
        assertEquals(new IntArrayList(new int[]{4}), submissions, "the run submits all four tagged vertices together");
    }

    @Test
    void groupsParticlesByTheStateTheyLeaveBehind() {
        GLSMEnable.glEnable(GL11.GL_BLEND);
        final long drawsBefore = ParticleInstancer.getDraws();
        final BufferBuilder run = beginRun();
        ParticleInstancer.beginLayer();
        assertTrue(ParticleInstancer.renderParticle(new CaptureParticle(), run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        assertTrue(ParticleInstancer.renderParticle(new BlendDisablingParticle(), run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        ParticleInstancer.endLayer();

        assertEquals(drawsBefore + 2, ParticleInstancer.getDraws(),
            "the state is sampled after the particle ran, so a particle that changed blend starts its own group");
    }

    @Test
    void leavesTheParticleToTheCallerWhenNoFixedFunctionProgramExists() {
        ShaderManager.disable();
        final long drawsBefore = ParticleInstancer.getDraws();
        final BufferBuilder run = beginRun();
        ParticleInstancer.beginLayer();

        assertFalse(ParticleInstancer.renderParticle(new CaptureParticle(), run, null, 0.5F, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY));
        ParticleInstancer.endLayer();

        assertEquals(drawsBefore, ParticleInstancer.getDraws(), "without a fixed function program the run keeps its vertices");
        assertEquals(0, run.getVertexCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void replayingOneGroupIntoTheRunReproducesTheQuad(int previousInstances) {
        final ParticleRenderState state = new ParticleRenderState();
        final int start = previousInstances * ParticleInstancedAttribs.STRIDE;
        final int end = start + ParticleInstancedAttribs.STRIDE;
        final ByteBuffer list = MeshBuffer.ensureCapacity(null, end, true);
        list.limit(end);
        list.position(start);
        ParticleInstancedAttribs.writeInstance(memAddress(list), 4.0F, 5.0F, 6.0F, HALF, 0.75F, 0.5F, 0.25F, 0.125F, COLOR, LIGHT);

        final BufferBuilder run = beginRun();
        ParticleInstancer.replayGroupAsVertices(state, list, 1, run, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY);

        assertEquals(4, run.getVertexCount());
        assertTrue(ParticleQuadDecoder.decode(run.getByteBuffer(), 0, ROT_X, ROT_XZ, ROT_Z, ROT_YZ, ROT_XY, decoded),
            "the replayed vertices are the quad the decoder recognises");
        assertEquals(4.0F, decoded.centerX, 1.0e-5F);
        assertEquals(5.0F, decoded.centerY, 1.0e-5F);
        assertEquals(6.0F, decoded.centerZ, 1.0e-5F);
        assertEquals(HALF, decoded.half, 1.0e-5F);
        assertEquals(0.75F, decoded.u0, 1.0e-5F);
        assertEquals(0.125F, decoded.v1, 1.0e-5F);
        assertEquals(COLOR, decoded.colorABGR);
        assertEquals(LIGHT, decoded.brightness);
    }

    @Test
    void samplesAndRestoresTheRunState() {
        final ParticleRenderState state = new ParticleRenderState();
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMDepthStencilAlpha.glDepthMask(false);

        state.sample();

        GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMEnable.glDisable(GL11.GL_BLEND);

        state.apply();

        assertTrue(GLSMBlend.isEffectiveBlendEnabled(), "the sampled blend enable is restored");
        assertFalse(GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled(), "the sampled depth mask is restored");
        assertEquals(GLSMTextures.getBoundTextureForServerState(), state.texture);
    }

    private static ParticleTestBuffer beginRun() {
        final ParticleTestBuffer run = new ParticleTestBuffer();
        run.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
        return run;
    }

    private static ByteBuffer readBackInstances(int count) {
        final InstanceRing ring = TesrBatchRenderer.INSTANCE.instanceRing();
        final ByteBuffer data = BufferUtils.createByteBuffer(count * ParticleInstancedAttribs.STRIDE);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring.bufferId());
        GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, data);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return data;
    }

    private static class CaptureParticle extends Particle {

        CaptureParticle() {
            this(4.0F);
        }

        CaptureParticle(float x) {
            super(null, x, 5.0D, 6.0D);
        }

        @Override
        public int getBrightnessForRender(float partialTick) {
            return LIGHT;
        }

        @Override
        public void renderParticle(BufferBuilder buffer, Entity entityIn, float partialTicks, float rotationX, float rotationZ, float rotationYZ, float rotationXY, float rotationXZ) {
            for (int corner = 0; corner < ParticleQuadMesh.VERTEX_COUNT; corner++) {
                final float a = ParticleQuadMesh.cornerA(corner) * HALF;
                final float b = ParticleQuadMesh.cornerB(corner) * HALF;
                buffer.pos(
                        posX + ParticleQuadMesh.offsetX(a, b, rotationX, rotationXY),
                        5.0D + ParticleQuadMesh.offsetY(b, rotationZ),
                        6.0D + ParticleQuadMesh.offsetZ(a, b, rotationYZ, rotationXZ))
                    .tex(a < 0.0F ? 0.75F : 0.25F, b < 0.0F ? 0.5F : 0.125F)
                    .color(0x10, 0x20, 0x40, 0x80)
                    .lightmap((LIGHT >> 16) & 0xFFFF, LIGHT & 0xFFFF)
                    .endVertex();
            }
        }
    }

    private static final class BlendDisablingParticle extends CaptureParticle {
        @Override
        public void renderParticle(BufferBuilder buffer, Entity entityIn, float partialTicks, float rotationX,
                                   float rotationZ, float rotationYZ, float rotationXY, float rotationXZ) {
            super.renderParticle(buffer, entityIn, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);
            GLSMEnable.glDisable(GL11.GL_BLEND);
        }
    }
}
