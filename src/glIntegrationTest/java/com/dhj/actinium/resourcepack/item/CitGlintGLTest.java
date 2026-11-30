package com.dhj.actinium.resourcepack.item;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CitGlintGLTest extends GLStateManagerIntegrationFixture {
    private static int previousUnit;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previousUnit = OpenGlHelper.defaultTexUnit;
        OpenGlHelper.defaultTexUnit = GL13.GL_TEXTURE0;
    }

    @AfterAll
    static void restoreTextureUnit() {
        OpenGlHelper.defaultTexUnit = previousUnit;
    }

    @Test
    void appliesLevelToBlendChannelsAndRestoresCurrentColor() {
        var layers = List.of(layer("add", 1, true), layer("dodge", 3, true), layer("replace", 4, true));
        var colors = new ArrayList<List<Float>>();
        var blending = new ArrayList<Boolean>();
        GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.glColor4f(0.25f, 0.5f, 0.75f, 1);
        CitGlint.draw(layers, CitGlint.Settings.DEFAULT, false, ignored -> {}, () -> {
            colors.add(color());
            blending.add(GLStateManager.glIsEnabled(GL11.GL_BLEND));
        });
        assertEquals(List.of(List.of(1f, 1f, 1f, 0.25f), List.of(0.75f, 0.75f, 0.75f, 1f),
            List.of(1f, 1f, 1f, 1f)), colors);
        assertEquals(List.of(true, true, false), blending);
        assertEquals(List.of(0.25f, 0.5f, 0.75f, 1f), color());
    }

    @Test
    void drawsNumericAndAliasedLegacyBlendsAfterModernFallback() {
        var layers = List.of(layer("unknown", 1, false), layer("774 771", 1, true),
            layer("color", 2, true), layer("none", 1, true));
        var factors = new ArrayList<List<Integer>>();
        var colors = new ArrayList<List<Float>>();
        var alphaTests = new ArrayList<Boolean>();
        GLStateManager.enableAlphaTest();
        CitGlint.draw(layers, CitGlint.Settings.DEFAULT, false, ignored -> {}, () -> {
            if (GLStateManager.glIsEnabled(GL11.GL_BLEND)) {
                factors.add(List.of(GLStateManager.glGetInteger(GL14.GL_BLEND_SRC_RGB),
                    GLStateManager.glGetInteger(GL14.GL_BLEND_DST_RGB), GLStateManager.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),
                    GLStateManager.glGetInteger(GL14.GL_BLEND_DST_ALPHA)));
            } else factors.add(List.of());
            colors.add(color());
            alphaTests.add(GLStateManager.glIsEnabled(GL11.GL_ALPHA_TEST));
        });
        assertEquals(List.of(List.of(770, 1, 770, 1), List.of(774, 771, 1, 771),
            List.of(774, 768, 1, 771), List.of()), factors);
        assertEquals(List.of(List.of(1f, 1f, 1f, 1f), List.of(1f / 3, 1f / 3, 1f / 3, 1f),
            List.of(2f / 3, 2f / 3, 2f / 3, 1f), List.of(1f, 1f, 1f, 1f)), colors);
        assertEquals(List.of(false, true, true, true), alphaTests);
    }

    private static CitGlint.Layer layer(String blend, int level, boolean legacy) {
        String root = legacy ? "mcpatcher/cit/" : "optifine/cit/";
        Properties properties = new Properties();
        properties.setProperty("blend", blend);
        var effect = CitGlint.parse(properties, new ResourceLocation(root + "shine.png"), new ResourceLocation(root + "shine.properties"), CitArmorScale.IDENTITY, 16);
        return new CitGlint.Layer(effect, level, legacy);
    }

    @Test
    void scalesOnlyEquipmentBeforeRotatingItsTextureCoordinates() {
        var properties = new Properties();
        properties.setProperty("rotation", "90");
        var effect = CitGlint.parse(properties, new ResourceLocation("mcpatcher/cit/shine.png"),
            new ResourceLocation("mcpatcher/cit/shine.properties"), new CitArmorScale(2, -3), 0);
        var layers = List.of(new CitGlint.Layer(effect, 1, true));
        GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.glMatrixMode(GL11.GL_TEXTURE);
        GLStateManager.glLoadIdentity();
        GLStateManager.glMatrixMode(GL11.GL_MODELVIEW);
        for (boolean equipment : List.of(true, false)) {
            CitGlint.draw(layers, CitGlint.Settings.DEFAULT, equipment, ignored -> {}, () -> {
                var matrix = BufferUtils.createFloatBuffer(16);
                GLSMQueries.glGetFloat(GL11.GL_TEXTURE_MATRIX, matrix);
                assertEquals(equipment ? 2f : 1f, matrix.get(1), 0.00001f);
                assertEquals(equipment ? 3f : -1f, matrix.get(4), 0.00001f);
            });
            var restored = BufferUtils.createFloatBuffer(16);
            GLSMQueries.glGetFloat(GL11.GL_TEXTURE_MATRIX, restored);
            assertEquals(1f, restored.get(0));
            assertEquals(1f, restored.get(5));
        }
    }

    @Test
    void transformsModernItemAndArmorGlintsUsingWidthAndThreeSecondClock() {
        var properties = new Properties();
        properties.setProperty("rotation", "90");
        properties.setProperty("speed", "-2");
        var effect = CitGlint.parse(properties, new ResourceLocation("optifine/cit/shine.png"),
            new ResourceLocation("optifine/cit/shine.properties"), CitArmorScale.IDENTITY, 32);
        var layers = List.of(new CitGlint.Layer(effect, 1, false));
        GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.glMatrixMode(GL11.GL_TEXTURE);
        GLStateManager.glPushMatrix();
        GLStateManager.glLoadIdentity();
        GLStateManager.glTranslatef(0.5f, 0, 0);
        GLStateManager.glMatrixMode(GL11.GL_MODELVIEW);
        long previous = GlintClock.millis();
        try {
            for (long time : List.of(1500L, 4500L)) {
                GlintClock.beginFrame(time);
                for (boolean equipment : List.of(false, true)) {
                    CitGlint.draw(layers, CitGlint.Settings.DEFAULT, equipment, ignored -> {}, () -> {
                        var matrix = BufferUtils.createFloatBuffer(16);
                        GLSMQueries.glGetFloat(GL11.GL_TEXTURE_MATRIX, matrix);
                        assertEquals(equipment ? 4f : 16f, matrix.get(1), 0.00001f);
                        assertEquals(equipment ? -2f : -16f, matrix.get(4), 0.00001f);
                        assertEquals(equipment ? 0.25f : -1.5f, matrix.get(12), 0.00001f);
                        assertEquals(0f, matrix.get(13), 0.00001f);
                    });
                    var restored = BufferUtils.createFloatBuffer(16);
                    GLSMQueries.glGetFloat(GL11.GL_TEXTURE_MATRIX, restored);
                    assertEquals(0.5f, restored.get(12));
                }
            }
        } finally {
            GlintClock.beginFrame(previous);
            GLStateManager.glMatrixMode(GL11.GL_TEXTURE);
            GLStateManager.glPopMatrix();
            GLStateManager.glMatrixMode(GL11.GL_MODELVIEW);
        }
    }

    private static List<Float> color() {
        var rgba = BufferUtils.createFloatBuffer(4);
        GLSMQueries.glGetFloat(GL11.GL_CURRENT_COLOR, rgba);
        return List.of(rgba.get(0), rgba.get(1), rgba.get(2), rgba.get(3));
    }
}
