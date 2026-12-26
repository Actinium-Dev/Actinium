package net.coderbot.iris.shadows;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.DispatchingDirectiveHolder;
import net.coderbot.iris.shaderpack.PackDirectivesFixtures;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class ShadowTerrainSnapshotGLTest extends GLStateManagerIntegrationFixture {
    private static final int SIZE = 16;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
    }

    @ParameterizedTest(name = "forced redraw={0}, pending search={1}, dirty graph={2}")
    @CsvSource({"true,false,false", "false,true,false", "false,false,true"})
    void skipsCopiesUntilTerrainCanBeReused(boolean alwaysRelay, boolean searchPending, boolean graphDirty) {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var targets = new ShadowRenderTargets(pipeline, SIZE, PackDirectivesFixtures.colortex0().getShadowDirectives());
        int previousUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            var live = targets.getDepthSourceFb();
            fill(live, 0, 0.25);
            for (int frame = 0; frame < 2; frame++) {
                // A snapshot copy would consume the deferred material even if it restored the FBOs.
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                DeferredTextureBinding.defer(targets.get(0).getAltTexture());
                assertFalse(targets.updateTerrainSnapshot(alwaysRelay, searchPending, graphDirty));
                assertFalse(targets.isTerrainSnapshotValid());
                assertThrows(IllegalStateException.class, targets::restoreTerrainSnapshot);
                assertBindings(live, live, 0);

                assertTrue(targets.updateTerrainSnapshot(false, false, false));
                assertBindings(live, live, targets.get(0).getAltTexture());
                fill(live, 1, 0.75);
            }
            fill(live, 0, 0.5);
            targets.restoreTerrainSnapshot();
            assertEquals(1, read(live, GL11.GL_RED));
            assertEquals(0.75, read(live, GL11.GL_DEPTH_COMPONENT), 1.0E-4);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            DeferredTextureBinding.consumeNow();
            destroy(targets);
            GLSMTextures.glActiveTexture(previousUnit);
        }
    }

    @Test
    void generatesNearestMipmapsForIntegerShadowColors() {
        var directives = PackDirectivesFixtures.colortex0();
        var holder = new DispatchingDirectiveHolder();
        directives.acceptDirectivesFrom(holder);
        ConstDirectiveParser.findDirectives("""
            const int shadowcolor0Format = R32UI;
            const bool shadowcolor0Mipmap = true;
            """).forEach(holder::processDirective);
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var targets = new ShadowRenderTargets(pipeline, SIZE, directives.getShadowDirectives());
        try {
            targets.getDepthSourceFb().bind();
            GL30.glClearBufferuiv(GL11.GL_COLOR, 0, new int[]{237, 0, 0, 0});
            var alt = targets.createFramebufferWritingToAlt(new int[]{0});
            alt.bindAsReadBuffer();
            targets.getDepthSourceFb().bindAsDrawBuffer();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.get(0).getAltTexture());
            targets.generateMainColorMipmaps();
            assertBindings(alt, targets.getDepthSourceFb(), targets.get(0).getAltTexture());
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.get(0).getMainTexture());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
            var pixels = BufferUtils.createIntBuffer(SIZE * SIZE / 4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(237, pixels.get(0));
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            targets.destroy();
        }
    }

    @Test
    void restoresDistinctColorsAndDepthAcrossMipmapGeneration() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var targets = new ShadowRenderTargets(pipeline, SIZE, PackDirectivesFixtures.colortex0().getShadowDirectives());
        try {
            var first = targets.getDepthSourceFb();
            fill(first, 1, 0.25);
            targets.captureTerrainSnapshot();
            assertTrue(targets.isTerrainSnapshotValid());

            var second = targets.createFramebufferWritingToMain(new int[]{1});
            assertFalse(targets.isTerrainSnapshotValid());
            assertThrows(IllegalStateException.class, targets::restoreTerrainSnapshot);
            for (int frame = 0; frame < 2; frame++) {
                double depth = frame == 0 ? 0.25 : 0.75;
                fill(first, frame, depth);
                fill(second, 1 - frame, depth);
                first.bindAsReadBuffer();
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.get(0).getAltTexture());
                targets.captureTerrainSnapshot();
                assertBindings(first, second, targets.get(0).getAltTexture());
                for (int index = 0; index < 2; index++) {
                    RenderSystem.generateMipmaps(targets.get(index).getMainTexture(), GL11.GL_TEXTURE_2D);
                }
                RenderSystem.generateMipmaps(targets.getDepthTexture().getTextureId(), GL11.GL_TEXTURE_2D);
                fill(first, 1 - frame, 1 - depth);
                fill(second, frame, 1 - depth);
                first.bindAsReadBuffer();
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.get(1).getAltTexture());
                targets.restoreTerrainSnapshot();
                assertBindings(first, second, targets.get(1).getAltTexture());
                assertEquals(frame, read(first, GL11.GL_RED));
                assertEquals(1 - frame, read(second, GL11.GL_RED));
                assertEquals(depth, read(first, GL11.GL_DEPTH_COMPONENT), 1.0E-4);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        } finally {
            destroy(targets);
        }
    }

    private static void destroy(ShadowRenderTargets targets) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
        GLSMBlend.glClearColor(0, 0, 0, 0);
        targets.destroy();
    }

    private static void fill(GlFramebuffer framebuffer, float red, double depth) {
        framebuffer.bind();
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMBlend.glClearColor(red, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static float read(GlFramebuffer framebuffer, int format) {
        framebuffer.bindAsReadBuffer();
        var pixel = BufferUtils.createFloatBuffer(1);
        GL11.glReadPixels(0, 0, 1, 1, format, GL11.GL_FLOAT, pixel);
        return pixel.get(0);
    }

    private static void assertBindings(GlFramebuffer read, GlFramebuffer draw, int texture) {
        assertEquals(read.getId(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        assertEquals(draw.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }
}
