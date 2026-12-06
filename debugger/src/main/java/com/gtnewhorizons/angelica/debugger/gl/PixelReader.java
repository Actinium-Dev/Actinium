package com.gtnewhorizons.angelica.debugger.gl;

/** Opens synchronous probes whose temporary GL state and resources have lexical ownership. */
public interface PixelReader {
    /** Captures bindings; the caller must close the session on the same thread and context. */
    PixelReadSession open();
}
