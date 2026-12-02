package com.dhj.actinium.resourcepack.sky;

import com.dhj.actinium.resourcepack.ctm.BetterGlass.Blend;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

record SkyBlend(Blend factors, boolean fadeAlpha, boolean legacy) {
    static SkyBlend parse(String value, boolean legacy) {
        value = value.trim().toLowerCase(Locale.ROOT);
        Blend factors = Blend.parse(value);
        boolean legacySyntax = value.equals("color") || value.equals("none") || !value.matches("[a-z]+");
        return new SkyBlend(factors, !factors.colorBased() || value.equals("multiply"), legacy || legacySyntax);
    }

    void apply(float brightness) {
        if (!factors.enabled()) {
            GLStateManager.disableBlend();
            GLStateManager.enableAlphaTest();
            if (legacy) GLStateManager.glAlphaFunc(GL11.GL_GREATER, 0.01F);
        } else {
            GLStateManager.disableAlphaTest();
            GLStateManager.enableBlend();
            if (legacy) {
                GLStateManager.glBlendFuncSeparate(factors.source(), factors.destination(), GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            } else {
                GLStateManager.glBlendFunc(factors.source(), factors.destination());
            }
        }
        float rgb = factors.colorBased() ? brightness : 1;
        GLStateManager.glColor4f(rgb, rgb, rgb, fadeAlpha ? brightness : 1);
    }
}
