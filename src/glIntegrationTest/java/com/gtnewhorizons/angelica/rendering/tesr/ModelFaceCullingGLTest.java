package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEXTURE_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ModelFaceCullingGLTest extends GLStateManagerIntegrationFixture {
    private final List<TemplateBuffer> retired = new ArrayList<>();
    private final ModelFaceCulling culling = new ModelFaceCulling(retired::add);
    private int texture;
    private int previousTexture;
    private int pbo;

    @BeforeEach
    void setUp() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelFaceCullingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
        texture = transparentTexture();
        previousTexture = transparentTexture();
    }

    @AfterEach
    void tearDown() {
        culling.clear();
        pack(PixelStoreState.DEFAULT);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        if (pbo != 0) GLSMBuffers.glDeleteBuffers(pbo);
        GLSMTextures.glDeleteTextures(texture);
        GLSMTextures.glDeleteTextures(previousTexture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    @Test
    void coldReadbackRestoresEveryPackParameterPboAndTextureBinding() {
        final PixelStoreState pack = new PixelStoreState(8, 23, 2, 3, 31, 4, true, true);
        pack(pack);
        pbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo);
        GLSMBuffers.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, 4096L, GL15.GL_STREAM_READ);
        final TemplateBuffer source = face();

        final ModelFaceCulling.Selection selection = culling.select(source, texture, true);

        assertNotSame(source, selection.template());
        assertEquals(1, selection.culledFaces());
        assertEquals(1, culling.readbackCount());
        assertSame(selection, culling.select(source, texture, true));
        assertEquals(1, culling.readbackCount());
        assertEquals(pack, GLStateManager.ctx().pixelPackState);
        assertEquals(previousTexture, GLSMTextures.getBoundTextureForServerState());
        assertEquals(previousTexture, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(GL13.GL_TEXTURE2, GLSMQueries.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
        assertEquals(GL13.GL_TEXTURE2, RENDER_BACKEND.getInteger(GL13.GL_ACTIVE_TEXTURE));
        assertEquals(pbo, GLSMQueries.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
        assertEquals(pbo, RENDER_BACKEND.getInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
        assertEquals(pack.alignment(), RENDER_BACKEND.getInteger(GL11.GL_PACK_ALIGNMENT));
        assertEquals(pack.rowLength(), RENDER_BACKEND.getInteger(GL11.GL_PACK_ROW_LENGTH));
        assertEquals(pack.skipRows(), RENDER_BACKEND.getInteger(GL11.GL_PACK_SKIP_ROWS));
        assertEquals(pack.skipPixels(), RENDER_BACKEND.getInteger(GL11.GL_PACK_SKIP_PIXELS));
        assertEquals(pack.imageHeight(), RENDER_BACKEND.getInteger(GL12.GL_PACK_IMAGE_HEIGHT));
        assertEquals(pack.skipImages(), RENDER_BACKEND.getInteger(GL12.GL_PACK_SKIP_IMAGES));
        assertEquals(1, RENDER_BACKEND.getInteger(GL11.GL_PACK_SWAP_BYTES));
        assertEquals(1, RENDER_BACKEND.getInteger(GL11.GL_PACK_LSB_FIRST));
        assertEquals(GL11.GL_NO_ERROR, RENDER_BACKEND.getError());
    }

    @Test
    void trackedUploadsAndFilterChangesRestoreTheSourceGeometry() {
        final TemplateBuffer source = face();
        final TemplateBuffer transparent = culling.select(source, texture, true).template();
        assertNotSame(source, transparent);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        final ByteBuffer opaque = BufferUtils.createByteBuffer(4);
        opaque.put(3, (byte) 0xFF);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 5, 5, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, opaque);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);

        assertSame(source, culling.select(source, texture, true).template());
        assertEquals(List.of(transparent), retired);
        assertEquals(2, culling.readbackCount());
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);

        assertSame(source, culling.select(source, texture, true).template());
        assertEquals(2, culling.readbackCount());
        assertEquals(0, culling.cachedBytes());
        assertEquals(GL11.GL_NO_ERROR, RENDER_BACKEND.getError());
    }

    private static int transparentTexture() {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 16, 16, 0, GL11.GL_RGBA,
            GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(16 * 16 * 4));
        return texture;
    }

    private static void pack(PixelStoreState pack) {
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, pack.alignment());
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, pack.rowLength());
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, pack.skipRows());
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, pack.skipPixels());
        GLSMTextures.glPixelStorei(GL12.GL_PACK_IMAGE_HEIGHT, pack.imageHeight());
        GLSMTextures.glPixelStorei(GL12.GL_PACK_SKIP_IMAGES, pack.skipImages());
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, pack.swapBytes() ? 1 : 0);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_LSB_FIRST, pack.lsbFirst() ? 1 : 0);
    }

    private static TemplateBuffer face() {
        final int[] data = new int[4 * VERTEX_SIZE];
        for (int vertex = 0; vertex < 4; vertex++) {
            final int offset = vertex * VERTEX_SIZE + TEXTURE_INDEX;
            data[offset] = Float.floatToRawIntBits(vertex == 0 || vertex == 3 ? 0.25F : 0.5F);
            data[offset + 1] = Float.floatToRawIntBits(vertex < 2 ? 0.25F : 0.5F);
        }
        return new TemplateBuffer(data, 4, GL11.GL_QUADS);
    }
}
