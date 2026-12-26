package com.dhj.actinium.world;

import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.List;

public final class TileEntitySnapshots {
    private TileEntitySnapshots() {
    }

    public static List<TileEntity> snapshot(List<TileEntity> loaded) {
        // ArrayList copies through toArray(), avoiding the live list's iterator.
        return new ArrayList<>(loaded);
    }
}
