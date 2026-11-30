package com.dhj.actinium.resourcepack.item;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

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
        var texture = new ResourceLocation("mcpatcher/cit/glint.png");
        var add = new CitGlint(texture, 0, CitGlint.Blend.ADD, 0, 0, 1);
        var dodge = new CitGlint(texture, 1, CitGlint.Blend.DODGE, 0, 0, 1);
        var replace = new CitGlint(texture, 2, CitGlint.Blend.REPLACE, 0, 0, 1);
        var layers = List.of(new CitGlint.Layer(add, 1, true), new CitGlint.Layer(dodge, 3, true),
            new CitGlint.Layer(replace, 4, true));
        var colors = new ArrayList<List<Float>>();
        var blending = new ArrayList<Boolean>();
        GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.glColor4f(0.25f, 0.5f, 0.75f, 1);
        CitGlint.draw(layers, CitGlint.Settings.DEFAULT, ignored -> {}, () -> {
            colors.add(color());
            blending.add(GLStateManager.glIsEnabled(GL11.GL_BLEND));
        });
        assertEquals(List.of(List.of(1f, 1f, 1f, 0.25f), List.of(0.75f, 0.75f, 0.75f, 1f),
            List.of(1f, 1f, 1f, 1f)), colors);
        assertEquals(List.of(true, true, false), blending);
        assertEquals(List.of(0.25f, 0.5f, 0.75f, 1f), color());
    }

    private static List<Float> color() {
        var rgba = BufferUtils.createFloatBuffer(4);
        GLSMQueries.glGetFloat(GL11.GL_CURRENT_COLOR, rgba);
        return List.of(rgba.get(0), rgba.get(1), rgba.get(2), rgba.get(3));
    }
}
