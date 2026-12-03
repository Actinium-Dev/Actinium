package com.gtnewhorizons.angelica.client.font;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FontLayoutRenderingGLTest extends GLStateManagerIntegrationFixture {
    private static final ResourceLocation FONT = new ResourceLocation("test", "font");
    private GlFramebuffer target;
    private int outputTexture;
    private TestFontRenderer font;
    private BatchingFontRenderer batcher;
    private boolean previousCache;

    @BeforeEach
    void setUp() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("FontLayoutRenderingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.01F);
        GLSMRasterizer.disableCull();
        GLSMRasterizer.disableScissorTest();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glOrtho(0, WINDOW_WIDTH, WINDOW_HEIGHT, 0, -1, 1);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        outputTexture = texture(WINDOW_WIDTH, WINDOW_HEIGHT, false);
        target = new GlFramebuffer();
        target.addColorAttachment(0, outputTexture);
        target.drawBuffers(new int[] {0});
        target.readBuffer(0);
        target.bind();
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, RENDER_BACKEND.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));
        int fontTexture = texture(128, 128, true);
        SimpleTexture atlas = new SimpleTexture(FONT) {
            @Override public int getGlTextureId() { return fontTexture; }
        };
        TextureManager textures = new TextureManager(null) {
            @Override public ITextureObject getTexture(ResourceLocation location) { return atlas; }
        };
        font = new TestFontRenderer(textures, fontTexture);
        final int[] widths = new int[256];
        Arrays.fill(widths, 8);
        final int[] palette = new int[32];
        for (int i = 0; i < 16; i++) {
            palette[i] = (i * 17 << 16) | ((15 - i) * 17 << 8) | 0x55;
            palette[i + 16] = (palette[i] & 0xFCFCFC) >> 2;
        }
        batcher = new BatchingFontRenderer(font, widths, font.unicodeWidths, palette, FONT, textures);
        previousCache = ActiniumRuntime.options().performance.enableTextLayoutCache;
        ActiniumRuntime.options().performance.enableTextLayoutCache = false;
        clear();
    }

    @AfterEach
    void tearDown() {
        ActiniumRuntime.options().performance.enableTextLayoutCache = previousCache;
        FontLayoutCache.reload();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        if (target != null) target.destroy();
        GLSMTextures.glDeleteTextures(outputTexture);
        if (font != null) GLSMTextures.glDeleteTextures(font.texture);
    }

    @Test
    void adjacentBatchingKeepsIntersectingGlyphShadowAndUnderlineOrder() {
        drawPair(false);
        final byte[] immediate = pixels();
        clear();
        drawPair(true);

        assertArrayEquals(immediate, pixels());
        assertNotEquals(0, immediate[(WINDOW_HEIGHT - 19) * WINDOW_WIDTH * 4 + 12 * 4 + 2]);
        assertEquals(GL11.GL_NO_ERROR, RENDER_BACKEND.getError());
    }

    @Test
    void cachedFormattingProducesTheSamePixelsAndEndpointsAsTheOriginalWriter() {
        final String text = "A\u00A7c\u00A7lB\u00A7n C\u00A7mD\u00A7oE\u00A7r F";
        final float originalEnd = batcher.drawString(10.25F, 11.75F, 0xC0A0D0F0, true, false, text, 0, text.length());
        final byte[] original = pixels();
        ActiniumRuntime.options().performance.enableTextLayoutCache = true;
        clear();

        assertEquals(originalEnd, batcher.drawString(10.25F, 11.75F, 0xC0A0D0F0, true, false, text, 0, text.length()));
        assertArrayEquals(original, pixels());
        assertTrue(batcher.cachedLayoutBytes() > 0);
        assertEquals(1, batcher.cachedLayoutCount());
        clear();
        assertEquals(originalEnd, batcher.drawString(10.25F, 11.75F, 0xC0A0D0F0, true, false, text, 0, text.length()));
        assertArrayEquals(original, pixels());
        assertEquals(GL11.GL_NO_ERROR, RENDER_BACKEND.getError());
    }

    private void drawPair(boolean batched) {
        if (batched) batcher.beginBatch();
        try {
            batcher.drawString(10, 10, 0xC0FF2222, true, false, "\u00A7n\u00A7lA", 0, 5);
            batcher.drawString(10, 11, 0xC02222FF, true, false, "B", 0, 1);
        } finally {
            if (batched) batcher.endBatch();
        }
    }

    private static int texture(int width, int height, boolean white) {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        final ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        if (white) for (int i = 0; i < pixels.capacity(); i++) pixels.put(i, (byte) 0xFF);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return texture;
    }

    private static void clear() {
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static byte[] pixels() {
        final ByteBuffer pixels = BufferUtils.createByteBuffer(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
        GLSMFramebuffer.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        final byte[] result = new byte[pixels.remaining()];
        pixels.get(result);
        return result;
    }

    private static final class TestFontRenderer extends FontRenderer implements FontRendererAccessor {
        final int texture;
        final byte[] unicodeWidths = new byte[Character.MAX_VALUE + 1];

        TestFontRenderer(TextureManager textures, int texture) {
            super(new GameSettings(), FONT, textures, false);
            this.texture = texture;
        }

        @Override protected void bindTexture(ResourceLocation location) {}

        @Override
        protected IResource getResource(ResourceLocation location) {
            return new IResource() {
                @Override public ResourceLocation getResourceLocation() { return location; }
                @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[65536]); }
                @Override public boolean hasMetadata() { return false; }
                @Override public <T extends IMetadataSection> T getMetadata(String section) { return null; }
                @Override public String getResourcePackName() { return "test-font"; }
                @Override public void close() {}
            };
        }

        @Override public void angelica$bindTexture(ResourceLocation location) { GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture); }
        @Override public int angelica$drawStringBatched(String text, int x, int y, int argb, boolean shadow) { throw new UnsupportedOperationException(); }
        @Override public BatchingFontRenderer angelica$getBatcher() { throw new UnsupportedOperationException(); }
    }
}
