package com.dhj.actinium.mixin.mod.mmce;

import com.dhj.actinium.compat.mmce.MmceShaderPass;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import github.kasuminova.mmce.client.renderer.MachineControllerRenderer;
import hellfirepvp.modularmachinery.common.tiles.base.TileMultiblockMachineController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(value = MachineControllerRenderer.class, remap = false)
public abstract class MixinMachineControllerRenderer {
    // The model argument of the calling render overload is obfuscated in some MMCE builds.
    @WrapWithCondition(
        method = "render",
        at = @At(value = "INVOKE", target = "Lgithub/kasuminova/mmce/client/renderer/MachineControllerRenderer;"
            + "renderWithBuffer(Lhellfirepvp/modularmachinery/common/tiles/base/TileMultiblockMachineController;)V"),
        require = 0,
        allow = 1
    )
    private boolean actinium$queueController(MachineControllerRenderer renderer, TileMultiblockMachineController controller) {
        return MmceShaderPass.shouldQueueController();
    }

    @ModifyExpressionValue(
        method = "renderWithBuffer(Lhellfirepvp/modularmachinery/common/tiles/base/TileMultiblockMachineController;)V",
        at = @At(value = "INVOKE", target = "Lcom/cleanroommc/client/shader/ShaderManager;isOptifineShaderPackLoaded()Z"),
        require = 0,
        allow = 1
    )
    private boolean actinium$drawEmissionInline(boolean optifineShaders) {
        return MmceShaderPass.drawEmissionInline(optifineShaders);
    }
}
