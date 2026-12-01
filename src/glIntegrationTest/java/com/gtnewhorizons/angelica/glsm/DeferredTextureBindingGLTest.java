package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeferredTextureBindingGLTest extends GLStateManagerIntegrationFixture {
    private int red;
    private int green;
    private boolean diagnostics;

    @BeforeEach
    void createMaterials() {
        GLStateManager.applyInitConfig(GLSMInitConfig.builder()
            .directDrawer(TessellatorStreamingDrawer::drawDirect).build());
        routeVertexFormats(true);
        GLStateManager.markSplashComplete("DeferredTextureBindingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        diagnostics = GLSMPerfDebug.isEnabled();
        DeferredTextureBinding.setEntityDiagnosticsEnabled(false);
        GLSMPerfDebugHooks.setConfiguredEnabled(true);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        red = texture(0xFF0000FF);
        green = texture(0xFF00FF00);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, red);
    }

    @AfterEach
    void releaseMaterials() {
        DeferredTextureBinding.consumeNow();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glDeleteTextures(red);
        GLSMTextures.glDeleteTextures(green);
        TessellatorStreamingDrawer.destroy();
        routeVertexFormats(false);
        GLSMPerfDebugHooks.setConfiguredEnabled(diagnostics);
        DeferredTextureBinding.setEntityDiagnosticsEnabled(false);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void repeatedCollectedMaterialsDoNotChangePhysicalBindingsOrMirrors(boolean entityDiagnostics) {
        GLSMPerfDebugHooks.setConfiguredEnabled(!entityDiagnostics);
        DeferredTextureBinding.setEntityDiagnosticsEnabled(entityDiagnostics);
        final long before = DeferredTextureBinding.physicalCount();
        final long replaced = DeferredTextureBinding.replacedCount();
        for (int i = 0; i < 128; i++) DeferredTextureBinding.defer((i & 1) == 0 ? red : green);
        assertEquals(green, DeferredTextureBinding.modelTexture(GLStateManager.ctx()));
        assertEquals(red, GLSMTextures.getBoundTextureForServerState());
        assertEquals(red, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(before, DeferredTextureBinding.physicalCount());
        assertEquals(replaced + 127, DeferredTextureBinding.replacedCount());
        DeferredTextureBinding.consumeNow();
        assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(before + 1, DeferredTextureBinding.physicalCount());
    }

    @Test
    void batchOwnedBindingsKeepThePendingMaterialSeparate() {
        DeferredTextureBinding.defer(green);
        BatchStateGuard.suspend();
        try {
            final int saved = GLSMTextures.getBoundTextureForServerState();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, green);
            assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, saved);
            assertEquals(green, DeferredTextureBinding.modelTexture(GLStateManager.ctx()));
        } finally {
            BatchStateGuard.resume();
        }
        assertEquals(red, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(green, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void anUnboundWorkerCannotConsumeTheDisplayContextsMaterial() {
        DeferredTextureBinding.defer(green);
        final long consumed = DeferredTextureBinding.consumedCount();
        CompletableFuture.runAsync(() -> {
            DeferredTextureBinding.consume();
            DeferredTextureBinding.consumeNow();
        }).join();
        assertEquals(consumed, DeferredTextureBinding.consumedCount());
        assertEquals(green, DeferredTextureBinding.modelTexture(GLStateManager.ctx()));
        assertEquals(red, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        DeferredTextureBinding.consumeNow();
        assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void textureWriteAndParameterChangesApplyToTheLogicalTexture() {
        DeferredTextureBinding.defer(green);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
        assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(GL13.GL_CLAMP_TO_BORDER, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S));
        DeferredTextureBinding.defer(red);
        final ByteBuffer blue = BufferUtils.createByteBuffer(4).putInt(0xFFFF0000);
        blue.flip();
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, blue);
        final ByteBuffer actual = BufferUtils.createByteBuffer(4);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
        assertEquals(0xFFFF0000, actual.getInt(0));
    }

    @Test
    void consumingFromAnotherUnitRestoresTheActiveUnitAndItsBinding() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, red);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        DeferredTextureBinding.defer(green);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        DeferredTextureBinding.consumeNow();
        assertEquals(1, GLSMTextures.getActiveTextureUnit());
        assertEquals(red, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void attributeSnapshotsCaptureAndRestoreTheConsumedMaterial() {
        DeferredTextureBinding.defer(green);
        GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, red);
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
        assertEquals(green, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void anImmediateDrawSamplesTheLastCollectedTexture() {
        ShaderManager.enable();
        try {
            GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.enableTexture();
            GLSMEnable.glDisable(GL11.GL_LIGHTING);
            GLSMEnable.glDisable(GL11.GL_FOG);
            GLSMRasterizer.disableCull();
            GLSMRasterizer.disableScissorTest();
            GLSMDepthStencilAlpha.disableDepthTest();
            GLSMDepthStencilAlpha.disableAlphaTest();
            GLSMBlend.disableBlend();
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            DeferredTextureBinding.defer(green);
            GLSMDraws.glBegin(GL11.GL_QUADS);
            GLSMCurrentAttribs.glTexCoord2f(0, 0);
            GLSMDraws.glVertex2f(-1, -1);
            GLSMDraws.glVertex2f(1, -1);
            GLSMDraws.glVertex2f(1, 1);
            GLSMDraws.glVertex2f(-1, 1);
            GLSMDraws.glEnd();
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GLSMFramebuffer.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(0, pixel.get(0) & 255);
            assertEquals(255, pixel.get(1) & 255);
            assertEquals(0, pixel.get(2) & 255);
        } finally {
            ShaderManager.disable();
        }
    }

    private static int texture(int color) {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4).putInt(color);
        pixel.flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return texture;
    }
}
