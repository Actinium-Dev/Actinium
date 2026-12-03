package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.mixinterface.features.iris.BeaconRendererAccess;
import com.gtnewhorizons.angelica.rendering.tesr.TileEntityRenderCalls;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import net.minecraft.tileentity.TileEntityBeacon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

@Mixin(TileEntityBeaconRenderer.class)
public abstract class TileEntityBeaconRendererIrisMixin implements BeaconRendererAccess {
    @Invoker("renderBeacon")
    public abstract void actinium$renderBeacon(double x, double y, double z, double partialTicks, double textureScale,
                                               List<TileEntityBeacon.BeamSegment> segments, double worldTime);

    @Redirect(
        method = "render(Lnet/minecraft/tileentity/TileEntityBeacon;DDDFIF)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/tileentity/TileEntityBeaconRenderer;renderBeacon(DDDDDLjava/util/List;D)V"
        )
    )
    private void actinium$drawVanillaBeaconBeam(
        TileEntityBeaconRenderer renderer,
        double x,
        double y,
        double z,
        double partialTicks,
        double textureScale,
        List<TileEntityBeacon.BeamSegment> beamSegments,
        double totalWorldTime
    ) {
        TileEntityRenderCalls.renderBeacon((BeaconRendererAccess) renderer, x, y, z, partialTicks,
            textureScale, beamSegments, totalWorldTime);
    }
}
