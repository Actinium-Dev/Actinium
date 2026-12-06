package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.debugger.gl.PixelAccessImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReader;
import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession;
import com.gtnewhorizons.angelica.debugger.gl.GlStateAccessImpl;
import com.gtnewhorizons.angelica.debugger.gl.RenderPixelDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class PixelReaderGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() { installDefaultGlsmConfig(); }

    @Test
    void realColorAndDepthReadsPreserveDriverAndGlsmState() {
        int color = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        int depth = texture(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        int readFramebuffer = GLStateManager.glGenFramebuffers();
        int drawFramebuffer = GLStateManager.glGenFramebuffers();
        int packBuffer = GLStateManager.glGenBuffers();
        try {
            GLStateManager.glBindFramebuffer(GL30.GL_FRAMEBUFFER, readFramebuffer);
            GLStateManager.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
            GLStateManager.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            GLStateManager.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GLStateManager.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLStateManager.glClearColor(.25f, .5f, .75f, 1);
            GLStateManager.glClearDepth(.375);
            GLStateManager.glDepthMask(true);
            GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GLStateManager.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GLStateManager.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + 1, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glDrawBuffers(BufferUtils.createIntBuffer(2).put(new int[]{GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT0 + 1}).flip());
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + 3);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 19);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 3);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 7);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, 1);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            PixelReader reader = new PixelReaderImpl(new PixelAccessImpl(),
                (level, message, failure, args) -> fail(message + " " + level, failure));
            int probeFramebuffer;
            try (PixelReadSession sample = reader.open()) {
                assertArrayEquals(new float[]{.25f, .5f, .75f, 1}, sample.color(sample.texture(color), 1, 1), .005f);
                probeFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                assertTrue(GL30.glIsFramebuffer(probeFramebuffer));
                assertEquals(.375f, sample.depth(sample.texture(depth), 2, 2), .00001f);
                assertArrayEquals(new float[]{.25f, .5f, .75f, 1}, sample.color(sample.texture(color), 3, 3), .005f);
                assertEquals(.375f, sample.currentDepth(2, 2), .00001f);
                assertArrayEquals(new float[]{.25f, .5f, .75f, 1}, sample.currentColor(1, 1), .005f);
            }
            assertFalse(GL30.glIsFramebuffer(probeFramebuffer));
            List<String> messages = new ArrayList<>();
            RenderPixelDiagnostics diagnostics = new RenderPixelDiagnosticsImpl(new GlStateAccessImpl(), reader,
                () -> true, () -> false, () -> new MainFramebuffer(readFramebuffer, color, 4, 4, 4, 4),
                (level, message, failure, args) -> {
                    assertEquals(Level.INFO, level, message);
                    assertNull(failure, message);
                    messages.add(new ParameterizedMessage(message, args).getFormattedMessage());
                }, System::nanoTime);
            GLStateManager.glViewport(0, 0, 4, 4);
            diagnostics.logFramebufferOutputState("output", color, 4, 4, 4, 4, 4, 4, false);
            assertEquals(1, messages.size());
            assertTrue(messages.getFirst().contains("readFb=" + readFramebuffer + " drawFb=" + drawFramebuffer));
            assertTrue(messages.getFirst().contains("uvMax=[1.0,1.0]"));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(readFramebuffer, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(drawFramebuffer, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(readFramebuffer, GLStateManager.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(drawFramebuffer, GLStateManager.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL20.GL_DRAW_BUFFER0));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 1, GL11.glGetInteger(GL20.GL_DRAW_BUFFER1));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL13.GL_TEXTURE0 + 3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(color, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(packBuffer, GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(packBuffer, GLStateManager.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(8, GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT));
            assertEquals(19, GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH));
            assertEquals(3, GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS));
            assertEquals(7, GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS));
            assertEquals(1, GL11.glGetInteger(GL11.GL_PACK_SWAP_BYTES));
        } finally {
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GLStateManager.glDeleteBuffers(packBuffer);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, 0);
            GLStateManager.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLStateManager.glDeleteFramebuffers(readFramebuffer);
            GLStateManager.glDeleteFramebuffers(drawFramebuffer);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(color);
            GLSMTextures.glDeleteTextures(depth);
        }
    }

    private static int texture(int internalFormat, int format, int type) {
        int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, 4, 4, 0, format, type, (ByteBuffer) null);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return texture;
    }
}
