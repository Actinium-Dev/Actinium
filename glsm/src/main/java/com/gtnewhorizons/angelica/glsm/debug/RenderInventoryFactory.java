package com.gtnewhorizons.angelica.glsm.debug;

import java.nio.file.Path;

/** Creates independent inventory sessions from copied game metadata. */
public interface RenderInventoryFactory {
    /** Starts terrain history for one renderer lifetime. */
    TerrainInventory createTerrain();

    /** Starts the world report in the supplied output directory. */
    WorldInventory createWorld(String worldName, int dimension, TerrainInventory terrain, Path directory);
}
