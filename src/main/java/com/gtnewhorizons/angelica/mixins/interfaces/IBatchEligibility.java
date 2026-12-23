package com.gtnewhorizons.angelica.mixins.interfaces;

/**
 * Batching verdict for a tile entity special renderer.
 */
public interface IBatchEligibility {

    byte angelica$batchState();

    void angelica$setBatchState(byte state);
}
