package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.states.BlendState;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMaps;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.mockito.MockMakers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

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
    void deferredBlendDoesNotOverwriteAPassSelectedByBatchFlush() {
        BlendModeStorage.overrideBufferBlend(1, null);
        BlendModeStorage.deferBlendModeToggle(true);
        stateAccess.pendingDraw = () -> {
            BlendModeStorage.restoreBlend();
            BlendModeOverride.OFF.apply();
        };

        BlendModeStorage.flushDeferredBlend();

        assertFalse(stateAccess.enabled);
        assertTrue(BlendModeStorage.isBlendLocked());
        assertTrue(stateAccess.bufferEnabled.isEmpty());
    }

    @Test
    void glowExitPreservesThePassSelectedByBatchFlush() {
        BlendModeStorage.overrideBufferBlend(1, null);
        var glow = new BlendModeStorage.TemporaryBlend();
        glow.apply(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE));
        stateAccess.pendingDraw = () -> {
            BlendModeStorage.restoreBlend();
            BlendModeOverride.OFF.apply();
        };

        glow.restore();

        assertFalse(stateAccess.enabled);
        assertTrue(BlendModeStorage.isBlendLocked());
        assertTrue(stateAccess.bufferEnabled.isEmpty());
    }

    @Test
    void failedBatchFlushOnGlowExitReleasesTheTemporaryBlend() {
        BlendModeStorage.overrideBufferBlend(1, null);
        var glow = new BlendModeStorage.TemporaryBlend();
        glow.apply(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE));
        var failure = new IllegalStateException("batch flush");
        stateAccess.pendingDraw = () -> { throw failure; };

        assertSame(failure, assertThrows(IllegalStateException.class, glow::restore));
        BlendModeStorage.deferBlendModeToggle(false);
        BlendModeStorage.flushDeferredBlend();

        assertFalse(stateAccess.enabled);
        assertFalse(BlendModeStorage.isHasDeferredChanges());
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

    @Test
    void shadowTerrainUsesTheSelectedProgramBlendAndBoundColorAttachments() {
        var properties = ShaderProperties.empty();
        properties.getBlendModeOverrides().put("shadow", new BlendModeOverride(
            new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE)));
        properties.getBlendModeOverrides().put("shadow_water", new BlendModeOverride(
            new BlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO)));
        properties.getBufferBlendOverrides().put("shadow", new ArrayList<>(List.of(
            new BufferBlendInformation(1, null),
            new BufferBlendInformation(2, null))));
        var waterBlend = new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        properties.getBufferBlendOverrides().put("shadow_water", new ArrayList<>(List.of(
            new BufferBlendInformation(0, waterBlend))));

        var terrain = createShadowTerrainPipeline(properties, true);
        for (IrisTerrainPass pass : List.of(IrisTerrainPass.SHADOW, IrisTerrainPass.SHADOW_CUTOUT)) {
            applyTerrainBlend(terrain.getPassInfo(pass));
            assertTrue(stateAccess.enabled);
            assertBlend(stateAccess.blend, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            assertEquals(Int2BooleanMaps.singleton(1, false), stateAccess.bufferEnabled);
            BlendModeOverride.restore();
        }

        applyTerrainBlend(terrain.getPassInfo(IrisTerrainPass.SHADOW_TRANSLUCENT));
        assertTrue(stateAccess.enabled);
        assertBlend(stateAccess.blend, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        assertEquals(Int2BooleanMaps.singleton(0, true), stateAccess.bufferEnabled);
        assertBlend(stateAccess.bufferBlend.get(0), GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        BlendModeOverride.restore();

        var fallback = createShadowTerrainPipeline(properties, false);
        applyTerrainBlend(fallback.getPassInfo(IrisTerrainPass.SHADOW_TRANSLUCENT));
        assertBlend(stateAccess.blend, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        assertEquals(Int2BooleanMaps.singleton(1, false), stateAccess.bufferEnabled);
        BlendModeOverride.restore();
    }

    @Test
    void shadowTerrainWithoutBlendDirectivesDisablesBlending() {
        var terrain = createShadowTerrainPipeline(ShaderProperties.empty(), true);
        for (IrisTerrainPass pass : List.of(IrisTerrainPass.SHADOW, IrisTerrainPass.SHADOW_CUTOUT, IrisTerrainPass.SHADOW_TRANSLUCENT)) {
            applyTerrainBlend(terrain.getPassInfo(pass));
            assertFalse(stateAccess.enabled);
            assertTrue(stateAccess.bufferEnabled.isEmpty());
            BlendModeOverride.restore();
            assertTrue(stateAccess.enabled);
        }
    }

    @Test
    void cutoutBlendOverridesFollowReorderedShadowOutputs() {
        ShaderProperties properties = ShaderProperties.empty();
        properties.getBufferBlendOverrides().put("shadow_cutout", new ArrayList<>(List.of(
            new BufferBlendInformation(1, null))));
        var terrain = createShadowTerrainPipeline(properties, false, true);
        applyTerrainBlend(terrain.getPassInfo(IrisTerrainPass.SHADOW_CUTOUT));
        assertEquals(Int2BooleanMaps.singleton(0, false), stateAccess.bufferEnabled);
        BlendModeOverride.restore();
        applyTerrainBlend(terrain.getPassInfo(IrisTerrainPass.SHADOW));
        assertTrue(stateAccess.bufferEnabled.isEmpty());
        BlendModeOverride.restore();
    }

    private static CeleritasTerrainPipeline createShadowTerrainPipeline(ShaderProperties properties, boolean hasShadowWater) {
        return createShadowTerrainPipeline(properties, hasShadowWater, false);
    }

    private static CeleritasTerrainPipeline createShadowTerrainPipeline(ShaderProperties properties, boolean hasShadowWater,
                                                                       boolean hasShadowCutout) {
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/shadow.vsh" -> "void main() {}";
            case "/shadow.fsh" -> "/* DRAWBUFFERS:01 */\nvoid main() {}";
            case "/shadow_cutout.vsh" -> hasShadowCutout ? "void main() {}" : null;
            case "/shadow_cutout.fsh" -> hasShadowCutout ? "/* DRAWBUFFERS:10 */\nvoid main() {}" : null;
            case "/shadow_water.vsh" -> hasShadowWater ? "void main() {}" : null;
            case "/shadow_water.fsh" -> hasShadowWater ? "/* DRAWBUFFERS:01 */\nvoid main() {}" : null;
            default -> null;
        }, properties, pack);
        return new CeleritasTerrainPipeline(null, null, null, null, null,
            new ProgramFallbackResolver(programs), Map.of(), pass -> null);
    }

    private static void applyTerrainBlend(CeleritasTerrainPipeline.PassInfo pass) {
        pass.blendModeOverride().apply();
        pass.bufferBlendOverrides().forEach(BufferBlendOverride::apply);
    }

    private static void assertBlend(BlendState state, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        assertEquals(srcRgb, state.getSrcRgb());
        assertEquals(dstRgb, state.getDstRgb());
        assertEquals(srcAlpha, state.getSrcAlpha());
        assertEquals(dstAlpha, state.getDstAlpha());
    }

    private static final class FakeBlendStateAccess implements BlendModeStorage.BlendStateAccess {
        private Runnable pendingDraw;
        private boolean enabled;
        private final Queue<RuntimeException> failures = new ArrayDeque<>();
        private final BlendState blend = new BlendState();
        private final Int2BooleanMap bufferEnabled = new Int2BooleanOpenHashMap();
        private final Int2ObjectMap<BlendState> bufferBlend = new Int2ObjectOpenHashMap<>();

        @Override
        public void beforeIndexedBlendChange() {
            Runnable draw = pendingDraw;
            pendingDraw = null;
            if (draw != null) draw.run();
        }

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
