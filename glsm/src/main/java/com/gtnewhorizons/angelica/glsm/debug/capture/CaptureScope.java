package com.gtnewhorizons.angelica.glsm.debug.capture;

/** Restores the previous operation or task attribution on the thread that opened this scope. */
public interface CaptureScope extends AutoCloseable {
    /** Reports whether optional evidence may be collected inside the scope. */
    boolean selected();

    /** Ends once in reverse nesting order, including when rendering exits exceptionally. */
    @Override void close();

    /** Reuses one disabled scope so ordinary rendering allocates no capture objects. */
    CaptureScope INACTIVE = new CaptureScope() {
        @Override public boolean selected() { return false; }
        @Override public void close() {}
    };
}
