package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.states.BlendState;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayDeque;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BlendModeStorageTest {
    private FakeBlendStateAccess stateAccess;

    @BeforeEach
    void setUp() {
        stateAccess = new FakeBlendStateAccess();
        stateAccess.enabled = true;
        stateAccess.blend.setAll(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        BlendModeStorage.setBlendStateAccessForTesting(stateAccess);
    }

    @AfterEach
    void tearDown() {
        BlendModeStorage.restoreDefaultBlendStateAccessForTesting();
    }

    @Test
    void deferredVanillaBlendDoesNotEscapeGlobalOverride() {
        BlendModeOverride.OFF.apply();
        assertFalse(stateAccess.enabled);

        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        BlendModeStorage.flushDeferredBlend();

        assertFalse(stateAccess.enabled);
        assertEquals(GL11.GL_SRC_ALPHA, stateAccess.blend.getSrcRgb());
        assertTrue(BlendModeStorage.isBlendLocked());
        assertTrue(BlendModeStorage.isHasDeferredChanges());

        BlendModeOverride.restore();

        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_ONE, stateAccess.blend.getSrcRgb());
        assertEquals(GL11.GL_ZERO, stateAccess.blend.getDstRgb());
        assertFalse(BlendModeStorage.isBlendLocked());
        assertFalse(BlendModeStorage.isHasDeferredChanges());
    }

    @Test
    void deferredBlendFlushesNormallyWithoutOverride() {
        stateAccess.enabled = false;
        BlendModeStorage.setBlendStateAccessForTesting(stateAccess);

        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        BlendModeStorage.flushDeferredBlend();

        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_ONE, stateAccess.blend.getSrcRgb());
        assertEquals(GL11.GL_ONE, stateAccess.blend.getDstRgb());
        assertEquals(GL11.GL_SRC_ALPHA, stateAccess.blend.getSrcAlpha());
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, stateAccess.blend.getDstAlpha());
        assertFalse(BlendModeStorage.isHasDeferredChanges());
    }

    @Test
    void consecutiveGlobalOverridePreservesDeferredVanillaState() {
        BlendModeOverride.OFF.apply();
        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);

        BlendState secondOverride = new BlendState(
            GL11.GL_SRC_ALPHA,
            GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_SRC_ALPHA,
            GL11.GL_ONE_MINUS_SRC_ALPHA
        );
        new BlendModeOverride(secondOverride).apply();
        BlendModeStorage.flushDeferredBlend();

        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_SRC_ALPHA, stateAccess.blend.getSrcRgb());
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, stateAccess.blend.getDstRgb());
        assertTrue(BlendModeStorage.isBlendLocked());
        assertTrue(BlendModeStorage.isHasDeferredChanges());

        BlendModeOverride.restore();

        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_ONE, stateAccess.blend.getSrcRgb());
        assertEquals(GL11.GL_ZERO, stateAccess.blend.getDstRgb());
        assertFalse(BlendModeStorage.isBlendLocked());
        assertFalse(BlendModeStorage.isHasDeferredChanges());
    }

    @Test
    void indexedOverrideLetsGlintBlendingReachOtherBuffers() {
        int index = 1;
        BlendState indexedOverride = new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        BlendModeStorage.overrideBufferBlend(index, indexedOverride);
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);

        BlendModeStorage.flushDeferredBlend();

        assertTrue(stateAccess.enabled);
        assertBlend(stateAccess.blend, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        assertTrue(stateAccess.bufferEnabled.get(index));
        assertBlend(stateAccess.bufferBlend.get(index), GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        assertTrue(BlendModeStorage.isBlendLocked());
        assertFalse(BlendModeStorage.isHasDeferredChanges());
    }

    @Test
    void indexedEnableAndDisableOverridesSurviveVanillaChanges() {
        BlendModeStorage.overrideBufferBlend(0, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
        BlendModeStorage.overrideBufferBlend(2, null);

        for (boolean enabled : new boolean[] {false, true}) {
            BlendModeStorage.deferBlendModeToggle(enabled);
            BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
            BlendModeStorage.flushDeferredBlend();

            assertEquals(enabled, stateAccess.enabled);
            assertBlend(stateAccess.blend, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
            assertTrue(stateAccess.bufferEnabled.get(0));
            assertBlend(stateAccess.bufferBlend.get(0), GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            assertFalse(stateAccess.bufferEnabled.get(2));
        }
    }

    @Test
    void globalOverrideStillWinsAlongsideIndexedOverrides() {
        BlendModeOverride.OFF.apply();
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE));
        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);

        BlendModeStorage.flushDeferredBlend();

        assertFalse(stateAccess.enabled);
        assertEquals(GL11.GL_SRC_ALPHA, stateAccess.blend.getSrcRgb());
        assertTrue(stateAccess.bufferEnabled.get(1));
        assertBlend(stateAccess.bufferBlend.get(1), GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        assertTrue(BlendModeStorage.isHasDeferredChanges());

        BlendModeOverride.restore();

        assertTrue(stateAccess.enabled);
        assertBlend(stateAccess.blend, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        assertTrue(stateAccess.bufferEnabled.isEmpty());
        assertTrue(stateAccess.bufferBlend.isEmpty());
    }

    @Test
    void restoredIndexedOverridesDoNotReturnInTheNextPass() {
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        BlendModeStorage.deferBlendModeToggle(false);
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        BlendModeStorage.flushDeferredBlend();
        BlendModeOverride.restore();

        assertFalse(stateAccess.enabled);
        assertBlend(stateAccess.blend, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        assertTrue(stateAccess.bufferEnabled.isEmpty());
        assertTrue(stateAccess.bufferBlend.isEmpty());
        assertFalse(BlendModeStorage.isBlendLocked());
        assertFalse(BlendModeStorage.isHasDeferredChanges());

        BlendModeStorage.overrideBufferBlend(2, null);
        BlendModeStorage.deferBlendModeToggle(true);
        BlendModeStorage.flushDeferredBlend();

        assertTrue(stateAccess.enabled);
        assertFalse(stateAccess.bufferEnabled.containsKey(1));
        assertFalse(stateAccess.bufferBlend.containsKey(1));
        assertFalse(stateAccess.bufferEnabled.get(2));
    }

    @Test
    void failedGlowEntryRestoresThePassAndKeepsTheOriginalError() {
        BlendModeOverride.OFF.apply();
        BlendModeStorage.overrideBufferBlend(1, new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        var scope = new BlendModeStorage.TemporaryBlend();
        var request = new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        var primary = new IllegalStateException("apply");
        var secondary = new IllegalStateException("restore");
        stateAccess.failures.add(primary);
        stateAccess.failures.add(secondary);
        assertSame(primary, assertThrows(IllegalStateException.class, () -> scope.apply(request)));
        assertEquals(1, primary.getSuppressed().length);
        assertSame(secondary, primary.getSuppressed()[0]);
        assertFalse(stateAccess.enabled);
        assertTrue(BlendModeStorage.isBlendLocked());
        assertEquals(GL11.GL_SRC_ALPHA, stateAccess.blend.getSrcRgb());
        assertEquals(GL11.GL_ZERO, stateAccess.bufferBlend.get(1).getSrcRgb());
        scope.apply(request);
        scope.restore();
        assertFalse(stateAccess.enabled);
    }

    @Test
    void failedPassExitStillReleasesTheVanillaLayersAndInvalidatesGlow() {
        BlendModeOverride.OFF.apply();
        var scope = new BlendModeStorage.TemporaryBlend();
        scope.apply(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE));
        BlendModeStorage.deferBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE);
        var failure = new IllegalStateException("pass exit");
        stateAccess.failures.add(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, BlendModeStorage::restoreBlend));
        assertFalse(BlendModeStorage.isBlendLocked());
        assertFalse(BlendModeStorage.isOverrideHeld());
        assertFalse(BlendModeStorage.isHasDeferredChanges());
        BlendModeOverride.OFF.apply();
        scope.restore();
        assertFalse(stateAccess.enabled);
        BlendModeOverride.restore();
        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_SRC_COLOR, stateAccess.blend.getSrcRgb());
    }

    @Test
    void failedNestedExitLeavesTheOuterBlendAndIndexedOverridesActive() {
        BlendModeOverride.OFF.apply();
        BlendModeStorage.overrideBufferBlend(1, null);
        var outer = new BlendModeStorage.TemporaryBlend();
        var inner = new BlendModeStorage.TemporaryBlend();
        outer.apply(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE));
        inner.apply(new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO));
        var failure = new IllegalStateException("inner exit");
        stateAccess.failures.add(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, inner::restore));
        assertTrue(BlendModeStorage.isBlendLocked());
        assertTrue(stateAccess.enabled);
        assertEquals(GL11.GL_ONE, stateAccess.blend.getSrcRgb());
        assertTrue(stateAccess.bufferEnabled.containsKey(1));
        assertFalse(stateAccess.bufferEnabled.get(1));
        outer.restore();
        assertFalse(stateAccess.enabled);
    }

    private static void assertBlend(BlendState state, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        assertEquals(srcRgb, state.getSrcRgb());
        assertEquals(dstRgb, state.getDstRgb());
        assertEquals(srcAlpha, state.getSrcAlpha());
        assertEquals(dstAlpha, state.getDstAlpha());
    }

    private static final class FakeBlendStateAccess implements BlendModeStorage.BlendStateAccess {
        private boolean enabled;
        private final Queue<RuntimeException> failures = new ArrayDeque<>();
        private final BlendState blend = new BlendState();
        private final Int2BooleanMap bufferEnabled = new Int2BooleanOpenHashMap();
        private final Int2ObjectMap<BlendState> bufferBlend = new Int2ObjectOpenHashMap<>();

        @Override
        public boolean isBlendEnabled() {
            return enabled;
        }

        @Override
        public void copyBlendState(BlendState destination) {
            destination.set(blend);
        }

        @Override
        public void setBlendEnabled(boolean enabled) {
            this.enabled = enabled;
            bufferEnabled.clear();
        }

        @Override
        public void setBlendFunction(BlendState state) {
            blend.set(state);
            bufferBlend.clear();
            if (!failures.isEmpty()) throw failures.remove();
        }

        @Override
        public void setBufferBlendEnabled(int index, boolean enabled) {
            bufferEnabled.put(index, enabled);
        }

        @Override
        public void setBufferBlendFunction(int index, BlendState state) {
            BlendState copy = new BlendState();
            copy.set(state);
            bufferBlend.put(index, copy);
        }
    }
}
