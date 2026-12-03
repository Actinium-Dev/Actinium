package com.dhj.actinium.compat.batch.pulsar;

import com.dhj.actinium.render.BufferBuilderStreamingDrawer;
import com.dhj.actinium.render.TessellatorDrawRouter;
import com.dhj.actinium.render.VanillaBufferBuilderRenderer;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowTesrDraws;
import com.sumirelabs.pulsar.rgb.RgbDrawContext;
import com.sumirelabs.pulsar.rgb.RgbDrawState;
import com.sumirelabs.pulsar.rgb.RgbDynamicVertices;
import com.sumirelabs.pulsar.rgb.RgbVertexTint;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.BitSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class PulsarStreamUploadGLTest extends GLStateManagerIntegrationFixture {
    @AfterAll
    static void destroyPrograms() {
        ShaderManager.getInstance().destroy();
    }

    @BeforeEach
    void prepare() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        BatchStateGuard.flush = null;
        BatchStateGuard.drawFlush = null;
        ShaderManager.enable();
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        for (int cap : new int[]{GL11.GL_TEXTURE_2D, GL11.GL_LIGHTING, GL11.GL_FOG,
            GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_ALPHA_TEST}) {
            GLSMEnable.glDisable(cap);
        }
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GL11.glClearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    @AfterEach
    void release() {
        GL11.glFinish();
        BufferBuilderStreamingDrawer.endFrame();
        BufferBuilderStreamingDrawer.destroy();
        GL20.glUseProgram(0);
        ShaderManager.getInstance().deactivate();
        ShaderManager.getInstance().invalidateProgram();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preparedRgbVerticesReachDirectAndForgeUploadsWithoutRetinting(boolean forgeBatch) {
        TrackedBuffer buffer = new TrackedBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos(-1, -1, 0).color(200, 160, 120, 255).endVertex();
        buffer.pos(1, -1, 0).color(200, 160, 120, 255).endVertex();
        buffer.pos(1, 1, 0).color(200, 160, 120, 255).endVertex();
        buffer.pos(-1, 1, 0).color(200, 160, 120, 255).endVertex();
        final int colorOffset = buffer.getVertexFormat().getColorOffset();
        final int original = buffer.getByteBuffer().getInt(colorOffset);
        final RgbDrawState state = RgbDrawContext.state();
        final int scope = state.push(this, 0x4080c0, false, false);
        RgbDrawContext.lightmap(true);
        try {
            PulsarVertexLighting.prepare(buffer);
            final int tinted = buffer.getByteBuffer().getInt(colorOffset);
            assertNotEquals(original, tinted);
            PulsarVertexLighting.prepare(buffer);
            assertEquals(tinted, buffer.getByteBuffer().getInt(colorOffset));
            final int[] expected = new int[4];
            for (int channel = 0; channel < expected.length; channel++) {
                expected[channel] = Byte.toUnsignedInt(buffer.getByteBuffer().get(colorOffset + channel));
            }
            final int query = GL15.glGenQueries();
            final long draws = GLSMDraws.drawCalls;
            try {
                GL15.glBeginQuery(GL30.GL_PRIMITIVES_GENERATED, query);
                try {
                    if (forgeBatch) {
                        final BufferBuilder parent = ShadowTesrDraws.beginForgeBatch(buffer);
                        try {
                            TessellatorDrawRouter.draw(buffer, null);
                        } finally {
                            ShadowTesrDraws.endForgeBatch(parent);
                        }
                    } else {
                        buffer.finishDrawing();
                        VanillaBufferBuilderRenderer.drawPrepared(buffer, "Pulsar stream test");
                    }
                } finally {
                    GL15.glEndQuery(GL30.GL_PRIMITIVES_GENERATED);
                }
                assertEquals(2, GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT));
                assertEquals(draws + 1, GLSMDraws.drawCalls);
            } finally {
                GL15.glDeleteQueries(query);
            }
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            for (int channel = 0; channel < expected.length; channel++) {
                assertEquals(expected[channel], Byte.toUnsignedInt(pixel.get(channel)), 2);
            }
            assertEquals(0, buffer.getVertexCount());
            assertFalse(ShadowTesrDraws.isForgeBatch(buffer));
        } finally {
            state.pop(scope);
        }
    }

    private static final class TrackedBuffer extends BufferBuilder implements RgbDynamicVertices {
        private final BitSet processed = new BitSet();

        TrackedBuffer() {
            super(128);
        }

        @Override
        public long pulsar$rgbGeneration() {
            return 1;
        }

        @Override
        public long pulsar$rgbLayout(VertexFormat format) {
            return RgbVertexTint.layout(format);
        }

        @Override
        public boolean pulsar$rgbProcessed(int vertex) {
            return processed.get(vertex);
        }

        @Override
        public void pulsar$markRgb(int from, int to) {
            processed.set(from, to);
        }
    }
}
