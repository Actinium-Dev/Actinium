package com.gtnewhorizons.angelica.glsm.debug;

import java.util.BitSet;
import java.util.Map;

/** Accumulates unique block positions across installed and submitted terrain meshes. */
public interface TerrainInventory {
    /** Copies local positions from an installed mesh and retains earlier mesh contents. */
    void recordInstalled(long section, Map<String, BitSet> blocks);

    /** Copies positions from a mesh submitted as a main-view draw candidate. */
    void recordDrawCandidate(long section, Map<String, BitSet> blocks);

    /** Returns the revision used to detect changes since the last report. */
    long revision();

    /** Formats a complete terrain snapshot for the world report. */
    String export();
}
