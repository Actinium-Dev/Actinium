package com.gtnewhorizons.angelica.glsm.debug;

/** Receives render stages and accumulated work without depending on Minecraft objects. */
public interface RenderStageDiagnostics {
    /** Reports whether new stage measurements are accepted. */
    boolean isEnabled();
    /** Starts a thread-owned world pass; the returned scope must finish even after disabling diagnostics. */
    long beginWorld(int pass);
    /** Ends the current stage and starts the next stage of the innermost world pass. */
    void nextWorldStage(String stage);
    /** Finishes the matching world scope and restores its enclosing pass. */
    void endWorld(long scope);
    /** Records a continuous render-global interval using its measured start time. */
    void renderGlobal(String stage, int pass, long startNanos);
    /** Records accumulated entity work; nanos may cover several disjoint render calls. */
    void entities(String stage, int pass, long nanos, int checked, int visible, int rendered, int outlined, int multipass);
    /** Records accumulated terrain work across regions; durations have no timeline position. */
    void terrain(String pass, long total, long fill, long tessellation, long uniforms, long draw,
                 int regions, int batches, int commands);
    /** Publishes workload summaries, including a partial window when forced. */
    void poll(boolean force);
}
