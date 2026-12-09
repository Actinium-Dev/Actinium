package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.debug.MinecraftRenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;

/** Brackets each world view, including recursive render calls, in the manual capture session. */
@Mixin(EntityRenderer.class)
public abstract class WorldSceneCaptureMixin {
    @WrapMethod(method = "renderWorldPass(IFJ)V")
    private void actinium$captureWorld(int pass, float partialTicks, long deadline, Operation<Void> original) {
        try (CaptureScope ignored = MinecraftRenderCaptures.world(Minecraft.getMinecraft().world, pass)) {
            original.call(pass, partialTicks, deadline);
        }
    }
}
