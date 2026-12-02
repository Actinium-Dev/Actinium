package com.dhj.actinium.mixin.mod.dragoncore;

import com.dhj.actinium.render.GuiGlStateBoundary;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Marks DragonCore GUI entity previews so Iris preserves the surrounding GUI pass. */
@Pseudo
@Mixin(targets = "eos.moe.dragoncore.xn", remap = false)
public abstract class MixinDragonCoreEntityPreview {
    @WrapMethod(method = "drawEntityOnScreen(IIIDDLnet/minecraft/entity/EntityLivingBase;)V")
    private void actinium$renderEntityPreview(
        int x,
        int y,
        int scale,
        double mouseX,
        double mouseY,
        EntityLivingBase entity,
        Operation<Void> original
    ) {
        GuiGlStateBoundary.EntitySurfaceState surface = GuiGlStateBoundary.beginEntitySurface();
        try {
            original.call(x, y, scale, mouseX, mouseY, entity);
        } finally {
            surface.restore();
        }
    }
}
