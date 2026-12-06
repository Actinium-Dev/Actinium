package com.gtnewhorizons.angelica.debugger.inventory;

import com.gtnewhorizons.angelica.glsm.debug.RenderInventoryFactory;
import com.gtnewhorizons.angelica.glsm.debug.TerrainInventory;
import com.gtnewhorizons.angelica.glsm.debug.WorldInventory;

import java.nio.file.Path;

public final class RenderInventoryFactoryImpl implements RenderInventoryFactory {
    @Override
    public TerrainInventory createTerrain() {
        return new TerrainInventoryImpl();
    }

    @Override
    public WorldInventory createWorld(String worldName, int dimension, TerrainInventory terrain, Path directory) {
        return new WorldInventoryImpl.Builder(worldName, dimension, terrain, directory).build();
    }
}
