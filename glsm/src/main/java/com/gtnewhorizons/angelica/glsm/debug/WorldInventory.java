package com.gtnewhorizons.angelica.glsm.debug;

/** Records copied world identities and asynchronously exports cumulative render counts. */
public interface WorldInventory extends AutoCloseable {
    /** Stops host-side metadata extraction after close or a report failure. */
    boolean isRecording();

    /** Avoids repeated renderer lookups for an entity already recorded in this session. */
    boolean hasEntity(int id);

    /** Avoids rebuilding type names for a block position already counted. */
    boolean hasBlockEntity(long position);

    /** Counts an entity once by its world entity ID. */
    void recordEntity(int id, String type, String renderer);

    /** Counts a block entity once by its world block position. */
    void recordBlockEntity(long position, String block, String type, String renderer);

    /** Submits a changed snapshot when the interval and writer availability permit it. */
    void poll();

    /** Waits for pending work and writes any final changes before releasing the session. */
    @Override
    void close();
}
