package com.dhj.actinium.mixin.mod.avaritia;

import com.dhj.actinium.compat.avaritia.CosmicOverlay;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "morph.avaritia.client.render.entity.ModelArmorInfinity$Overlay", remap = false)
public abstract class MixinArmorOverlay {
    @WrapMethod(method = {"render(Lnet/minecraft/entity/Entity;FFFFFF)V", "func_78088_a(Lnet/minecraft/entity/Entity;FFFFFF)V"})
    private void actinium$drawMask(Entity entity, float limb, float stride, float age, float yaw,
                                    float pitch, float scale, Operation<Void> draw) {
        CosmicOverlay.draw(AccessorShaderHelper.actinium$getCosmicShader(), false,
            () -> draw.call(entity, limb, stride, age, yaw, pitch, scale));
    }
}
