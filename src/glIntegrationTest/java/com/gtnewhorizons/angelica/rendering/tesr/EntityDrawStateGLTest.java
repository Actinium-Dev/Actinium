package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaBooleanLayer;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaStateLayer;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import com.gtnewhorizons.angelica.glsm.states.DepthState;
import com.gtnewhorizons.angelica.glsm.states.ISettableState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityDrawStateGLTest extends GLStateManagerIntegrationFixture {
    private GLContextState ctx;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("EntityDrawStateGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        ctx = GLStateManager.ctx();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        GLSMBlend.disableBlend();
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0);
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(false);
    }

    @AfterEach
    void removeOverrides() {
        ctx.alphaTest.setVanillaLayer(null);
        ctx.alphaState.setVanillaLayer(null);
        ctx.blendMode.setVanillaLayer(null);
        ctx.blendState.setVanillaLayer(null);
        ctx.colorMask.setVanillaLayer(null);
        ctx.depthState.setVanillaLayer(null);
        GLStateManager.cancelExitCapture();
    }

    @Test
    void materialUsesDeferredVanillaAlphaBlendColorAndDepthValues() {
        final AlphaState alpha = new AlphaState();
        alpha.setFunction(GL11.GL_GREATER);
        alpha.setReference(0.1f);
        ctx.alphaTest.setVanillaLayer(new EnabledLayer());
        ctx.alphaState.setVanillaLayer(new ValueLayer<>(alpha));
        ctx.blendMode.setVanillaLayer(new EnabledLayer());
        ctx.blendState.setVanillaLayer(new ValueLayer<>(new BlendState(
            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO)));
        final DepthState depth = new DepthState();
        ctx.depthState.setVanillaLayer(new ValueLayer<>(depth));
        final ColorMask mask = new ColorMask();
        ctx.colorMask.setVanillaLayer(new ValueLayer<>(mask));

        assertSame(EntityMaterials.TRANSLUCENT_DEPTH_WRITE, EntityMaterials.fromCurrentState(ctx, true));
        assertSame(EntityMaterials.DROPPED_ITEM_TRANSLUCENT, EntityMaterials.itemFromCurrentState(ctx, true));
        depth.setMaskEnabled(false);
        assertSame(EntityMaterials.TRANSLUCENT, EntityMaterials.fromCurrentState(ctx, true));
        assertNull(EntityMaterials.itemFromCurrentState(ctx, true));
        depth.setMaskEnabled(true);
        mask.setAll(false, false, false, false);
        assertSame(EntityMaterials.DEPTH_ONLY_CUTOUT, EntityMaterials.fromCurrentState(ctx, true));
        assertFalse(ctx.alphaTest.isEnabled());
        assertFalse(ctx.blendMode.isEnabled());
        assertFalse(ctx.depthState.isMaskEnabled());
        assertEquals(GL11.GL_ONE, ctx.blendState.getSrcRgb());
    }

    @Test
    void glintAndEmissiveLayersOnlyBatchWhenBothBlendChannelsCanBeReplayed() {
        GLSMBlend.enableBlend();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
        GLSMDepthStencilAlpha.enableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertNull(EntityMaterials.fromCurrentState(ctx, false));
        GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
        final TesrMaterial glint = EntityMaterials.fromCurrentState(ctx, false);
        assertSame(EntityMaterials.GLINT, glint);
        GLSMBlend.defaultBlendFunc();
        DrawState.forMaterial(glint, DrawState.DISABLED, false, false, 0, 0).apply();
        assertEquals(GL11.GL_SRC_COLOR, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));

        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        assertNull(EntityMaterials.fromCurrentState(ctx, true));
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        assertSame(EntityMaterials.ADDITIVE_NO_DEPTH_WRITE, EntityMaterials.fromCurrentState(ctx, true));
    }

    @Test
    void glintLayersInheritAlphaTestFromTheBaseModel() {
        GLSMBlend.enableBlend();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
        GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
        final TesrMaterial untested = EntityMaterials.fromCurrentState(ctx, false);
        assertNotNull(untested);
        assertFalse(EntityMaterials.canSkipVanillaGlint(ctx));
        GLSMDepthStencilAlpha.enableAlphaTest();
        assertSame(untested, EntityMaterials.fromCurrentState(ctx, false));
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_NEVER, 0);
        assertNull(EntityMaterials.fromCurrentState(ctx, false));
        assertFalse(EntityMaterials.canSkipVanillaGlint(ctx));

        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        final TesrMaterial armor = EntityMaterials.fromCurrentState(ctx, false);
        assertSame(EntityMaterials.GLINT, armor);
        assertTrue(EntityMaterials.canSkipVanillaGlint(ctx));
        for (TesrMaterial glint : new TesrMaterial[] { armor, EntityMaterials.ITEM_GLINT }) {
            DrawState.forMaterial(untested, DrawState.DISABLED, false, false, 0, 0).apply();
            assertFalse(ctx.alphaTest.isEnabled());
            DrawState.forMaterial(glint, DrawState.DISABLED, false, false, 0, 0).apply();
            assertTrue(ctx.alphaTest.isEnabled());
            assertEquals(GL11.GL_GREATER, ctx.alphaState.getFunction());
            assertEquals(0.1f, ctx.alphaState.getReference());
        }
    }

    @Test
    void translucentLayersRestoreSeparateAlphaFactorsAcrossDraws() {
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.enableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GLSMBlend.enableBlend();
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        final TesrMaterial sharedFactors = EntityMaterials.fromCurrentState(ctx, true);
        GLSMBlend.defaultBlendFunc();
        final TesrMaterial replaceAlpha = EntityMaterials.fromCurrentState(ctx, true);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        final TesrMaterial accumulateAlpha = EntityMaterials.fromCurrentState(ctx, true);

        assertAppliedAlpha(sharedFactors, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertAppliedAlpha(replaceAlpha, GL11.GL_ONE, GL11.GL_ZERO);
        assertAppliedAlpha(accumulateAlpha, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertAppliedAlpha(sharedFactors, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    private static void assertAppliedAlpha(TesrMaterial material, int source, int destination) {
        assertNotNull(material);
        DrawState.forMaterial(material, DrawState.DISABLED, false, false, 0, 0).apply();
        assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(source, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(destination, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
    }

    @Test
    void incompatibleDepthAndChannelMasksKeepModelsAndItemsOnTheImmediatePath() {
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.enableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        assertSame(EntityMaterials.CUTOUT, EntityMaterials.fromCurrentState(ctx, true));
        assertSame(EntityMaterials.DROPPED_ITEM_CUTOUT, EntityMaterials.itemFromCurrentState(ctx, true));

        GLSMDepthStencilAlpha.disableDepthTest();
        assertNull(EntityMaterials.fromCurrentState(ctx, true));
        assertNull(EntityMaterials.itemFromCurrentState(ctx, true));
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        assertNull(EntityMaterials.fromCurrentState(ctx, true));
        assertNull(EntityMaterials.itemFromCurrentState(ctx, true));
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMBlend.glColorMask(true, true, true, false);
        assertNull(EntityMaterials.fromCurrentState(ctx, true));
        assertNull(EntityMaterials.itemFromCurrentState(ctx, true));
        GLSMBlend.glColorMask(false, false, false, false);
        assertSame(EntityMaterials.DEPTH_ONLY_CUTOUT, EntityMaterials.fromCurrentState(ctx, true));
        assertNull(EntityMaterials.itemFromCurrentState(ctx, true));
    }

    @Test
    void layerLightmapChangesReachShaderSelectionAndRestoreWithTheBatch() {
        GLStateManager.setTexture2DEnabled(DrawState.LIGHTMAP_UNIT, false);
        final boolean[] lightmap = {false};
        GLSMHooks.TEXTURE_UNIT_STATE.addListener(event -> {
            if (event.unit == DrawState.LIGHTMAP_UNIT) lightmap[0] = event.enabled;
        });

        final int depth = GLStateManager.pushState(StateSet.BATCH);
        try {
            DrawState.forMaterial(EntityMaterials.CUTOUT, DrawState.DISABLED, false, true, 0, 0).apply();
            assertTrue(DrawState.liveLightmap(ctx));
            assertTrue(lightmap[0]);
        } finally {
            GLStateManager.popStateTo(depth);
        }
        assertFalse(DrawState.liveLightmap(ctx));
        assertFalse(lightmap[0]);
    }

    @Test
    void liveInputsTrackCullWindingLightingAndLightmapChanges() {
        GLSMRasterizer.enableCull();
        GLSMRasterizer.glCullFace(GL11.GL_FRONT);
        GLSMRasterizer.glFrontFace(GL11.GL_CW);
        GLSMLighting.enableLighting();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);

        assertEquals(DrawState.CULL_FRONT | DrawState.FRONT_FACE_CLOCKWISE, DrawState.liveCull(ctx));
        assertTrue(DrawState.liveLit(ctx, EntityMaterials.SOLID));
        assertFalse(DrawState.liveLit(ctx, EntityMaterials.GLINT));
        assertTrue(DrawState.liveLightmap(ctx));
        GLSMRasterizer.disableCull();
        GLSMLighting.disableLighting();
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        assertEquals(DrawState.DISABLED, DrawState.liveCull(ctx));
        assertFalse(DrawState.liveLit(ctx, EntityMaterials.SOLID));
        assertFalse(DrawState.liveLightmap(ctx));
    }

    private static final class EnabledLayer implements VanillaBooleanLayer {
        private boolean value = true;

        @Override public boolean isOverrideHeld() { return true; }
        @Override public boolean getVanilla() { return value; }
        @Override public void setVanilla(boolean enabled) { value = enabled; }
    }

    private record ValueLayer<T extends ISettableState<T>>(T value) implements VanillaStateLayer<T> {
        @Override public boolean isOverrideHeld() { return true; }
        @Override public void readVanilla(T into) { into.set(value); }
        @Override public void writeVanilla(T from) { value.set(from); }
    }
}
