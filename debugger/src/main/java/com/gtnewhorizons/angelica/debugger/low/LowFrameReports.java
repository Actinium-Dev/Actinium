package com.gtnewhorizons.angelica.debugger.low;

/** Owns asynchronous report delivery independently of the render thread. */
public interface LowFrameReports extends AutoCloseable {
    /** Returns false on queue overflow; implementations log every rejected report. */
    boolean submit(LowFrameCapture capture);
    /** Waits for accepted exports and releases the writer during normal shutdown. */
    @Override void close();
}
