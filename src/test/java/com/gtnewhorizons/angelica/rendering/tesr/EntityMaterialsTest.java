package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial.AlphaBlend;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityMaterialsTest {
    @Test
    void entityStreamKeepsOnlyFullyRepresentableLayouts() {
        assertTrue(EntityMaterials.supportsVertexFormat(DefaultVertexFormats.POSITION_TEX));
        assertTrue(EntityMaterials.supportsVertexFormat(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL));
        final VertexFormat custom = new VertexFormat(DefaultVertexFormats.POSITION_TEX_LMAP_COLOR);
        assertTrue(EntityMaterials.supportsVertexFormat(custom));
        custom.addElement(new VertexFormatElement(2, VertexFormatElement.EnumType.FLOAT,
            VertexFormatElement.EnumUsage.UV, 2));
        assertFalse(EntityMaterials.supportsVertexFormat(custom));
        assertFalse(EntityMaterials.supportsVertexFormat(DefaultVertexFormats.ITEM));
        assertFalse(EntityMaterials.supportsVertexFormat(DefaultVertexFormats.BLOCK));
        assertFalse(EntityMaterials.supportsVertexFormat(DefaultVertexFormats.POSITION_COLOR));
    }

    @Test
    void vertexNormalsRequireOrthogonalAxesWithMatchingScale() {
        final Matrix4f rotated = new Matrix4f().translation(0.7f, -0.5f, 4).rotateXYZ(-0.2f, 1.65f, -0.4f);
        assertTrue(EntityMaterials.supportsTransform(rotated, false));
        final Matrix4f scaled = new Matrix4f(rotated).scale(-0.3f, 0.3f, 0.3f);
        assertTrue(EntityMaterials.supportsTransform(scaled, true));
        assertFalse(EntityMaterials.supportsTransform(scaled, false));
        assertFalse(EntityMaterials.supportsTransform(new Matrix4f(rotated).scale(1, 0.2f, 1), true));
        assertFalse(EntityMaterials.supportsTransform(new Matrix4f().m10(0.6f).m11(0.8f), true));
        assertFalse(EntityMaterials.supportsTransform(new Matrix4f().scale(0), true));
        assertFalse(EntityMaterials.supportsTransform(new Matrix4f().perspective(0.9f, 1, 0.1f, 100f), true));
    }

    @ParameterizedTest
    @CsvSource({ "false, false", "false, true", "true, false", "true, true" })
    void texturedModelsRetainIndependentBlendDepthAndAlphaState(boolean blend, boolean depthWrite) {
        assertDrawState(blend, depthWrite, false, GL11.GL_GREATER, 0.5f, 0);
        assertDrawState(blend, depthWrite, true, GL11.GL_ALWAYS, 0.1f, 0);
        for (float cutoff : new float[] { 0.1f, 0.5f, 1f / 255f }) {
            assertDrawState(blend, depthWrite, true, GL11.GL_GREATER, cutoff, cutoff);
        }
    }

    private static void assertDrawState(boolean blend, boolean depthWrite, boolean alphaTest, int function,
                                        float reference, float expectedCutoff) {
        final BlendState active = blend ? translucent(GL11.GL_ONE, GL11.GL_ZERO) : null;
        final TesrMaterial material = EntityMaterials.fromState(true, false, active, alphaTest, function, reference,
            GL11.GL_LEQUAL, depthWrite);
        assertNotNull(material);
        final DrawState draw = DrawState.forMaterial(material, DrawState.DISABLED, true, true, 0, 0);
        assertEquals(blend ? DrawState.TRANSLUCENT : DrawState.OPAQUE, draw.getBlend());
        assertEquals(depthWrite, draw.isDepthWrite());
        assertEquals(expectedCutoff, draw.getAlphaCutoff());
    }

    private static BlendState translucent(int srcAlpha, int dstAlpha) {
        return new BlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, srcAlpha, dstAlpha);
    }

    private static Stream<Arguments> translucentBlends() {
        return Stream.of(
            Arguments.of(AlphaBlend.MATCH_RGB, translucent(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)),
            Arguments.of(AlphaBlend.REPLACE, translucent(GL11.GL_ONE, GL11.GL_ZERO)),
            Arguments.of(AlphaBlend.SOURCE_OVER, translucent(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA)));
    }

    @ParameterizedTest
    @MethodSource("translucentBlends")
    void modelsAndOverlaysPreserveAlphaFactorsWithAndWithoutDepthWrites(AlphaBlend expected, BlendState blend) {
        for (boolean depthWrite : new boolean[] { false, true }) {
            final TesrMaterial model = EntityMaterials.fromState(true, false, blend, true, GL11.GL_GREATER, 0.1f,
                GL11.GL_LEQUAL, depthWrite);
            assertNotNull(model);
            assertEquals(expected, model.alphaBlend());
            assertEquals(!depthWrite, model.isNoDepthWrite());
            assertFalse(EntityMaterials.isOverlay(model));

            final TesrMaterial overlay = EntityMaterials.fromState(false, false, blend, false, GL11.GL_GREATER, 0.1f,
                GL11.GL_EQUAL, depthWrite);
            assertNotNull(overlay);
            assertTrue(EntityMaterials.isOverlay(overlay));
            assertTrue(overlay.isDepthEqual());
            assertEquals(expected, overlay.alphaBlend());
            assertEquals(!depthWrite, overlay.isNoDepthWrite());
            assertSame(overlay, EntityMaterials.fromState(false, false, blend, true, GL11.GL_ALWAYS, 0.1f,
                GL11.GL_EQUAL, depthWrite));
            assertNull(EntityMaterials.fromState(false, false, blend, true, GL11.GL_GREATER, 0.1f,
                GL11.GL_EQUAL, depthWrite));
        }
    }

    @ParameterizedTest
    @MethodSource("translucentBlends")
    void itemsPreserveAlphaFactorsAndAtlasFiltering(AlphaBlend expected, BlendState blend) {
        for (boolean unfiltered : new boolean[] { false, true }) {
            final TesrMaterial item = EntityMaterials.itemFromState(unfiltered, blend, true, GL11.GL_GREATER, 0.1f,
                GL11.GL_LEQUAL, true);
            assertNotNull(item);
            assertEquals(expected, item.alphaBlend());
            assertEquals(unfiltered, item.isUnfilteredAtlas());
        }
    }

    @Test
    void overlayRecognitionExcludesCustomDepthEqualMaterials() {
        final TesrMaterial decal = TesrMaterial.builder().depthEqual().stream().translucent().unlit().build();
        assertFalse(EntityMaterials.isOverlay(decal));
    }

    @Test
    void unsupportedBlendFactorsAndEquationsRequireImmediateDrawing() {
        final BlendState subtract = translucent(GL11.GL_ONE, GL11.GL_ZERO);
        subtract.setEquationAlpha(GL14.GL_FUNC_SUBTRACT);
        for (BlendState blend : new BlendState[] { translucent(GL11.GL_ZERO, GL11.GL_ONE), subtract }) {
            assertNull(EntityMaterials.fromState(true, false, blend, true, GL11.GL_GREATER, 0.1f, GL11.GL_LEQUAL, true));
            assertNull(EntityMaterials.fromState(false, false, blend, false, GL11.GL_ALWAYS, 0, GL11.GL_EQUAL, false));
            assertNull(EntityMaterials.itemFromState(true, blend, true, GL11.GL_GREATER, 0.1f, GL11.GL_LEQUAL, true));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void unsupportedAlphaTestsStayOnTheImmediatePath(boolean depthWrite) {
        final BlendState blend = translucent(GL11.GL_ONE, GL11.GL_ZERO);
        assertNull(EntityMaterials.fromState(true, false, blend, true, GL11.GL_LESS, 0.1f, GL11.GL_LEQUAL, depthWrite));
        assertNull(EntityMaterials.fromState(true, false, blend, true, GL11.GL_GREATER, 0f, GL11.GL_LEQUAL, depthWrite));
        assertNull(EntityMaterials.fromState(true, false, blend, true, GL11.GL_GREATER, 0.35f, GL11.GL_LEQUAL, depthWrite));
    }
}
