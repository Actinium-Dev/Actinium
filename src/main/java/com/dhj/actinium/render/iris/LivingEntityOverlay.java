package com.dhj.actinium.render.iris;

import net.coderbot.iris.debug.ShaderRegressionDebug;
import net.coderbot.iris.samplers.EntityOverlayTexture;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.entity.RenderCreeper;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.util.math.MathHelper;

/** Supplies the vanilla overlay texel alongside the color selected by the entity renderer. */
public final class LivingEntityOverlay {
    private LivingEntityOverlay() {}

    public static void capture(RenderLivingBase<?> renderer, EntityLivingBase entity, float partialTicks,
                               int multiplier, boolean combineTextures) {
        float swelling = renderer.getClass() == RenderCreeper.class && entity instanceof EntityCreeper creeper
            ? creeper.getCreeperFlashIntensity(partialTicks) : 0.0F;
        apply(multiplier, combineTextures, entity.hurtTime, entity.deathTime, swelling);
        var color = CapturedRenderingState.INSTANCE.getCurrentEntityColor();
        ShaderRegressionDebug.logEntityColor("setBrightness-overlay", entity, color.x, color.y, color.z, color.w);
    }

    static void apply(int multiplier, boolean combineTextures, int hurtTime, int deathTime, float swelling) {
        var state = CapturedRenderingState.INSTANCE;
        int alpha = multiplier >>> 24;
        boolean red = (hurtTime > 0 || deathTime > 0) && (combineTextures || alpha != 0);
        int u = (int) (swelling * 10.0F) % 2 == 0 ? 0 : (int) (MathHelper.clamp(swelling, 0.5F, 1.0F) * 15.0F);
        if (red) {
            state.setEntityOverlay(1, 0, 0, EntityOverlayTexture.opacity(u, true), (3 << 4) | u);
        } else if (u != 0) {
            state.setEntityOverlay(1, 1, 1, EntityOverlayTexture.opacity(u, false), (10 << 4) | u);
        } else if (alpha != 0) {
            state.setCurrentEntityColor(((multiplier >>> 16) & 255) / 255.0F, ((multiplier >>> 8) & 255) / 255.0F,
                (multiplier & 255) / 255.0F, alpha / 255.0F);
        } else {
            clear();
        }
    }

    public static void clear() {
        CapturedRenderingState.INSTANCE.setCurrentEntityColor(0, 0, 0, 0);
    }
}
