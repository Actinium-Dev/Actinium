package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FBOClearTrackerTest {
    private final ContextState state = new ContextState();

    @AfterEach
    void releaseState() {
        MemoryUtilities.nmemFree(state.vboBindingsAddr);
        state.eboBinding.free();
        state.cachedViewport.free();
        state.cachedScissor.free();
        state.cachedBlendColor.free();
        state.fragSamplerBindings.free();
        state.vertSamplerBindings.free();
    }

    @Test
    void handleChangesKeepTheLatestClearForEachAspectAndInvalidateSamplerLookup() {
        FBOClearTracker.recordPendingColorClear(state, 1L, 1, 0, 0, 1);
        FBOClearTracker.recordPendingColorClear(state, 1L, 0, 1, 0, 1);
        FBOClearTracker.recordPendingDepthClear(state, 2L, 0.25f);
        FBOClearTracker.recordPendingStencilClear(state, 2L, 19);
        FBOClearTracker.snapshotFlushGenerations(state);

        FBOClearTracker.movePendingClears(state, 1L, 3L);
        assertNotEquals(state.lastFlushedPendingMutationGen, state.pendingMutationGen);
        assertFalse(state.pendingColorTextures.contains(1L));
        assertTrue(state.pendingColorTextures.contains(3L));
        assertArrayEquals(new float[] {0, 1, 0, 1}, state.pendingColorValues.get(3L));
        FBOClearTracker.movePendingClears(state, 2L, 4L);
        assertFalse(state.pendingDepthTextures.contains(2L));
        assertFalse(state.pendingStencilTextures.contains(2L));
        assertTrue(state.pendingDepthTextures.contains(4L));
        assertTrue(state.pendingStencilTextures.contains(4L));
        assertEquals(0.25f, state.pendingDepthValues.get(4L));
        assertEquals(19, state.pendingStencilValues.get(4L));
    }

    @Test
    void onlyACompleteBaseLevelWriteSupersedesTheClear() {
        var tracker = new FBOClearTracker(null, null, null);
        var texture = new ResourceManager.TextureMeta(GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, 0, 4, 2, 1, 2, 0);
        FBOClearTracker.recordPendingColorClear(state, 1L, 0, 1, 0, 1);
        assertFalse(tracker.discardPendingClearIfFullyCovered(state, 1L, 0, 0, 1, 2, 1, texture, false));
        assertFalse(tracker.discardPendingClearIfFullyCovered(state, 1L, 1, 0, 0, 3, 2, texture, false));
        assertTrue(tracker.discardPendingClearIfFullyCovered(state, 1L, 0, 0, 0, 4, 2, texture, false));
        assertFalse(FBOClearTracker.hasPendingClears(state));
    }
}
