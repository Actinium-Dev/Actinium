package com.dhj.actinium.render.terrain.fog;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.MobEffects;

public final class LavaFog {
    private LavaFog() {
    }

    public static void apply(Entity viewEntity) {
        if (!ActiniumRuntime.options().quality.modernLavaFog && !IrisApi.getInstance().isShaderPackInUse()) {
            return;
        }

        final boolean fireResistant = viewEntity instanceof EntityLivingBase living
            && living.isPotionActive(MobEffects.FIRE_RESISTANCE);
        GLSMFog.setTemporaryLinearRange(fireResistant ? 0.0F : 0.25F, fireResistant ? 5.0F : 1.0F);
    }
}
