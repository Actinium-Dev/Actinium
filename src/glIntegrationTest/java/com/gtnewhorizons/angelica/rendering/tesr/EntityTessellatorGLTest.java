package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.TessellatorDrawRouter;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.rendering.tesr.TessellatorDrawRouterGLTest.BufferView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.LoadedSimpleTextureFixture;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class EntityTessellatorGLTest extends GLStateManagerIntegrationFixture {
    private static final ResourceLocation TEXTURE = new ResourceLocation("test", "entity.png");
    private static ITextureObject loaded;
    private final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
    private boolean previousBatching;

    @BeforeAll
    static void initializeTextures(@TempDir Path directory) {
        EntityTextureFixture.install(directory, WINDOW_WIDTH, WINDOW_HEIGHT, TEXTURE, () -> loaded);
    }

    @BeforeEach
    void beginPass() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("EntityTessellatorGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
        routeVertexFormats(true);
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        batcher.clear();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMRasterizer.disableCull();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.enableTexture();
        loaded = LoadedSimpleTextureFixture.create(TEXTURE, GLSMTextures.glGenTextures());
        Minecraft.getMinecraft().getTextureManager().bindTexture(TEXTURE);
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4).putInt(-1).flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMBlend.disableBlend();
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
        GLSMCurrentAttribs.glNormal3f(0, 0, 1);
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 48, 224);
        batcher.begin(ModelPartBatcher.Mode.ENTITIES);
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
    }

    @AfterEach
    void endPass() {
        BatchEligibility.reset();
        batcher.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        GLSMTextures.glDeleteTextures(loaded.getGlTextureId());
        loaded = null;
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        routeVertexFormats(false);
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void arrowAndOrbLayoutsMergeWithIndependentPosesLightColorsAndNormals() {
        final long before = GLSMDraws.drawCalls;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.5f, 0, 0));
        final int[] arrow = draw(DefaultVertexFormats.POSITION_TEX);
        assertEquals(GLSMConfig.packedLastBrightness(), arrow[7]);
        assertEquals(127, (byte) (arrow[6] >> 16));
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.5f, 0, 0));
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 240, 16);
        final int[] orb = draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        assertEquals(GLSMConfig.packedLastBrightness(), orb[7]);
        assertEquals(127, (byte) (orb[6] >> 8));
        assertEquals(before, GLSMDraws.drawCalls);
        assertTrue(batcher.hasQueuedGeometry());
        batcher.flush();
        assertEquals(before + 1, GLSMDraws.drawCalls);
        assertPixel(WINDOW_WIDTH / 4, 255, 0, 0);
        assertPixel(3 * WINDOW_WIDTH / 4, 0, 255, 0);
    }

    @Test
    void scaledOrbUsesTheOriginalLightingUnlessTheDrawCompensatesForScale() {
        GLSMLighting.enableLighting();
        GLSMLighting.disableRescaleNormal();
        GLSMEnable.glDisable(GL11.GL_NORMALIZE);
        GLSMMatrices.setModelViewMatrix(new Matrix4f().rotateY(0.7f).scale(0.3f));
        draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        assertFalse(batcher.hasQueuedGeometry());

        GLSMLighting.enableRescaleNormal();
        draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        assertTrue(batcher.hasQueuedGeometry());
        BatchStateGuard.beforeDraw();
        GLSMLighting.disableRescaleNormal();
        GLSMEnable.glEnable(GL11.GL_NORMALIZE);
        draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        assertTrue(batcher.hasQueuedGeometry());
        batcher.flush();
    }

    @Test
    void shortCurrentNormalIsSafeForUnlitArrowFacesOnly() {
        GLSMMatrices.setModelViewMatrix(new Matrix4f().rotateZ(0.5f).scale(0.05625f));
        GLSMCurrentAttribs.glNormal3f(0.05625f, 0, 0);
        GLSMLighting.enableRescaleNormal();
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());
        BatchStateGuard.beforeDraw();

        GLSMLighting.enableLighting();
        draw(DefaultVertexFormats.POSITION_TEX);
        assertFalse(batcher.hasQueuedGeometry());
        GLSMCurrentAttribs.glNormal3f(1, 0, 0);
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());
        batcher.flush();
    }

    @Test
    void translucentAndImmediateBoundariesPreserveSubmissionOrder() {
        draw(DefaultVertexFormats.POSITION_TEX);
        GLSMBlend.enableBlend();
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMCurrentAttribs.glColor4f(0, 0, 1, 0.5f);
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());
        BatchStateGuard.beforeDraw();
        assertFalse(batcher.hasQueuedGeometry());
        assertPixel(WINDOW_WIDTH / 2, 128, 0, 127);
        assertTrue(BatchEligibility.batchingAllowed());

        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
        draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        assertFalse(batcher.hasQueuedGeometry());
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());
        assertPixel(WINDOW_WIDTH / 2, 0, 128, 127);
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));
    }

    @Test
    void textureUploadPreservesThePixelsSampledByEarlierGeometry() {
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.5f, 0, 0));
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());

        final ByteBuffer green = BufferUtils.createByteBuffer(4)
            .put((byte) 0).put((byte) 255).put((byte) 0).put((byte) 255).flip();
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, green);
        assertFalse(batcher.hasQueuedGeometry());

        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.5f, 0, 0));
        draw(DefaultVertexFormats.POSITION_TEX);
        assertTrue(batcher.hasQueuedGeometry());
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        assertFalse(batcher.hasQueuedGeometry());
        assertPixel(WINDOW_WIDTH / 4, 255, 255, 255);
        assertPixel(3 * WINDOW_WIDTH / 4, 0, 255, 0);
    }

    @Test
    void framebufferSwitchDrainsTheOriginalTargetAndChangedLightsStayImmediate() {
        draw(DefaultVertexFormats.POSITION_TEX);
        final int original = GLSMFramebuffer.getDrawFramebuffer();
        final int other = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, other);
            assertFalse(batcher.hasQueuedGeometry());
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, original);
            GLSMFramebuffer.glDeleteFramebuffers(other);
        }
        assertPixel(WINDOW_WIDTH / 2, 255, 0, 0);
        GLSMLighting.enableLighting();
        GLSMLighting.enableLight(0);
        try {
            draw(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
            assertFalse(batcher.hasQueuedGeometry());
        } finally {
            GLSMLighting.disableLight(0);
            GLSMLighting.disableLighting();
        }
    }

    @Test
    void immediateItemDrawUsesTheSourceBufferAndHonorsSharedVertexEdits() {
        final long before = GLSMDraws.drawCalls;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.5f, 0, 0));
        drawImmediateItem(false);
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.5f, 0, 0));
        drawImmediateItem(true);

        assertEquals(before + 2, GLSMDraws.drawCalls);
        assertPixel(WINDOW_WIDTH / 4, 255, 0, 0);
        assertPixel(3 * WINDOW_WIDTH / 4, 0, 255, 0);
    }

    private static void drawImmediateItem(boolean editSharedColors) {
        final BufferBuilder buffer = new BufferBuilder(128);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        for (int i = 0; i < 4; i++) {
            final float x = i == 0 || i == 3 ? -0.25f : 0.25f;
            final float y = i < 2 ? -0.25f : 0.25f;
            buffer.pos(x, y, 0).color(255, 0, 0, 255).tex(0.5, 0.5).normal(0, 0, 1).endVertex();
        }
        final SharedVertexLayout.PackedVertices packed = new SharedVertexLayout.PackedVertices();
        if (editSharedColors) {
            final int[] vertices = packed.borrowed(buffer.getByteBuffer(), buffer.getVertexFormat(), buffer.getVertexCount());
            for (int i = 0; i < buffer.getVertexCount(); i++) {
                vertices[i * SharedVertexLayout.VERTEX_INTS + ModelQuadUtil.COLOR_INDEX] = 0xFF00FF00;
            }
        }
        final BufferView view = new BufferView(buffer) {
            @Override
            public ByteBuffer borrowItemVertexBuffer() {
                return packed.originalItemVertices(buffer.getByteBuffer(), buffer.getVertexFormat(), buffer.getVertexCount());
            }

            @Override
            public int[] getRawBuffer() {
                if (!editSharedColors) return fail("An unedited ITEM draw can upload directly from its source buffer");
                return packed.borrowed(buffer.getByteBuffer(), buffer.getVertexFormat(), buffer.getVertexCount());
            }
        };
        assertTrue(TessellatorDrawRouter.draw(buffer, view));
        assertFalse(view.isDrawing());
        assertEquals(0, buffer.getVertexCount());
    }

    private static int[] draw(VertexFormat format) {
        final BufferBuilder buffer = new BufferBuilder(128);
        buffer.begin(GL11.GL_QUADS, format);
        for (int i = 0; i < 4; i++) {
            final float x = i == 0 || i == 3 ? -0.25f : 0.25f;
            final float y = i < 2 ? -0.25f : 0.25f;
            buffer.pos(x, y, 0).tex(0.5, 0.5);
            if (format == DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL) buffer.color(0, 255, 0, 255).normal(0, 1, 0);
            buffer.endVertex();
        }
        final BufferView view = new BufferView(buffer);
        SharedVertexLayout.pack(buffer.getByteBuffer(), format, buffer.getVertexCount(), view.getRawBuffer());
        assertTrue(TessellatorDrawRouter.draw(buffer, view));
        assertFalse(view.isDrawing());
        assertEquals(0, buffer.getVertexCount());
        return view.getRawBuffer();
    }

    private static void assertPixel(int x, int red, int green, int blue) {
        final ByteBuffer color = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(x, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
        assertEquals(red, Byte.toUnsignedInt(color.get(0)), 2);
        assertEquals(green, Byte.toUnsignedInt(color.get(1)), 2);
        assertEquals(blue, Byte.toUnsignedInt(color.get(2)), 2);
    }
}
