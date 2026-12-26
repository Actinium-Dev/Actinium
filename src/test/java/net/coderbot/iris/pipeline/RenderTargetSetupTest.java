package net.coderbot.iris.pipeline;

import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.rendertarget.RenderTargets;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class RenderTargetSetupTest {
    private final RenderTargets targets = mock(RenderTargets.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    private final ClearPass main = mock(ClearPass.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    private final ClearPass alt = mock(ClearPass.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    private final ClearPass frame = mock(ClearPass.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    private final Runnable setup = mock(Runnable.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    private final Vector4f fog = new Vector4f(1.0f);

    private void prepare() {
        DeferredWorldRenderingPipeline.clearRenderTargets(targets, List.of(alt, main), List.of(frame), fog, setup);
    }

    @Test
    void fullClearSeedsBothInitialAndResizedTargetsBeforeOrdinaryFrames() {
        when(targets.isFullClearRequired()).thenReturn(true, false, true, false);
        try (var framebuffer = mockStatic(MinecraftFramebufferHelper.class)) {
            var order = inOrder(targets, alt, main, frame, setup);
            for (int i = 0; i < 2; i++) {
                prepare();
                order.verify(alt).execute(fog);
                order.verify(main).execute(fog);
                order.verify(setup).run();
                order.verify(targets).onFullClear();
                prepare();
                order.verify(frame).execute(fog);
            }
            verifyNoMoreInteractions(alt, main, frame, setup);
        }
    }

    @Test
    void failedSetupKeepsTheFullClearPendingForTheNextFrame() {
        when(targets.isFullClearRequired()).thenReturn(true);
        var failure = new IllegalStateException("Setup dispatch failed");
        doThrow(failure).when(setup).run();
        try (var framebuffer = mockStatic(MinecraftFramebufferHelper.class)) {
            assertSame(failure, assertThrows(IllegalStateException.class, this::prepare));
            verify(targets, never()).onFullClear();
        }
    }
}
