package com.gtnewhorizons.angelica.glsm.backend;

/** Presents a shared color texture on a secondary window. */
public interface WindowOutput {

    /** Whether the previous presentation still owns the image. */
    boolean busy();

    /** Queues the source rectangle for the current drawable size. */
    void present(int texture, int width, int height, int windowWidth, int windowHeight);

    /** Returns the effective synchronization mode after applying the request. */
    boolean setVsync(boolean vsync);

    /** Releases the presentation surface and its frame resources. */
    void close();
}
