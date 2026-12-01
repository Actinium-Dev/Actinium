package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.tileentity.TileEntityBeacon;

import java.util.List;

/** Provides a primitive beacon-beam call for the shader render condition. */
public interface BeaconRendererAccess {
    /** Invokes the renderer's beam body without a boxed operation callback. */
    void actinium$renderBeacon(double x, double y, double z, double partialTicks, double textureScale,
                               List<TileEntityBeacon.BeamSegment> segments, double worldTime);
}
