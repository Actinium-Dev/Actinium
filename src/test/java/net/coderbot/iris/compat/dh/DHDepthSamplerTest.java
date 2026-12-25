package net.coderbot.iris.compat.dh;

import net.coderbot.iris.rendertarget.IRenderTargetExt;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class DHDepthSamplerTest {
    private final IRenderTargetExt framebuffer = mock(IRenderTargetExt.class, withSettings().mockMaker(MockMakers.PROXY));
    private final DHCompatInternal compat = mock(DHCompatInternal.class, withSettings().mockMaker(MockMakers.SUBCLASS));

    @Test
    void samplesMainFramebufferWhenDhHasNoActiveOverride() {
        when(compat.getDepthTarget()).thenReturn(framebuffer);
        when(framebuffer.iris$getDepthTextureId()).thenReturn(11);
        when(compat.getStoredDepthTex()).thenReturn(21);
        when(compat.getDepthTexNoTranslucent()).thenReturn(22);

        assertEquals(11, DHCompat.resolveDepthTexture(null, framebuffer, false));
        assertEquals(11, DHCompat.resolveDepthTexture(null, framebuffer, true));
        assertDepthTextures(11, 11);
    }

    @Test
    void usesEachDhTextureAsItBecomesReadyAndFallsBackAfterResize() {
        compat.shouldOverride = true;
        when(compat.getDepthTarget()).thenReturn(framebuffer);
        when(framebuffer.iris$getDepthTextureId()).thenReturn(11);
        when(framebuffer.iris$getDepthBufferVersion()).thenReturn(1);
        when(compat.getCachedDepthBufferVersion()).thenReturn(1);
        when(compat.getStoredDepthTex()).thenReturn(-1);
        when(compat.getDepthTexNoTranslucent()).thenReturn(0);
        assertDepthTextures(11, 11);

        when(compat.getStoredDepthTex()).thenReturn(21);
        assertDepthTextures(21, 11);

        when(compat.getDepthTexNoTranslucent()).thenReturn(22);
        assertDepthTextures(21, 22);

        when(framebuffer.iris$getDepthTextureId()).thenReturn(12);
        when(framebuffer.iris$getDepthBufferVersion()).thenReturn(2);
        assertDepthTextures(12, 12);

        when(compat.getCachedDepthBufferVersion()).thenReturn(2);
        when(compat.getStoredDepthTex()).thenReturn(23);
        when(compat.getDepthTexNoTranslucent()).thenReturn(0);
        assertDepthTextures(23, 12);

        when(compat.getDepthTexNoTranslucent()).thenReturn(24);
        assertDepthTextures(23, 24);

        IRenderTargetExt replacement = mock(IRenderTargetExt.class, withSettings().mockMaker(MockMakers.PROXY));
        when(replacement.iris$getDepthBufferVersion()).thenReturn(2);
        when(replacement.iris$getDepthTextureId()).thenReturn(13);
        assertEquals(13, DHCompat.resolveDepthTexture(compat, replacement, false));
        assertEquals(13, DHCompat.resolveDepthTexture(compat, replacement, true));
    }

    private void assertDepthTextures(int allGeometry, int opaqueOnly) {
        assertEquals(allGeometry, DHCompat.resolveDepthTexture(compat, framebuffer, false));
        assertEquals(opaqueOnly, DHCompat.resolveDepthTexture(compat, framebuffer, true));
    }
}
