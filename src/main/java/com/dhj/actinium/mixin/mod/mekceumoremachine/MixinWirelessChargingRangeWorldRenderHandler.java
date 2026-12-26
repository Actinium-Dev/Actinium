package com.dhj.actinium.mixin.mod.mekceumoremachine;

import com.dhj.actinium.world.TileEntitySnapshots;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Iterator;
import java.util.List;

@Mixin(targets = "mekceumoremachine.client.render.tileentity.machine.WirelessChargingRangeWorldRenderHandler", remap = false)
public abstract class MixinWirelessChargingRangeWorldRenderHandler {
    // Older releases already copy the list and invoke ArrayList.iterator instead.
    @WrapOperation(
        method = "findNearestTarget",
        at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;"),
        require = 0,
        expect = 0,
        allow = 1,
        remap = false
    )
    private Iterator<TileEntity> actinium$iterateTileEntitySnapshot(List<TileEntity> loaded,
                                                                   Operation<Iterator<TileEntity>> original) {
        return original.call(TileEntitySnapshots.snapshot(loaded));
    }
}
