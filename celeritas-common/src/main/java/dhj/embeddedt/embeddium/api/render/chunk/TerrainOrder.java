package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.ChunkUpdateType;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.jetbrains.annotations.Nullable;

/** An immutable ordering snapshot for one selection. Ranking must be nonblocking and side-effect free. */
@FunctionalInterface
public interface TerrainOrder {
    /** The point at which the renderer takes a fresh snapshot of client priorities. */
    enum Stage {
        /** Before visibility truncates the initial build list. */
        VISIBLE,
        /** Before allocating snapshots within the collector's existing budget. */
        SUBMIT,
        /** A worker or blocking collector ranks only the leading group of like jobs in native order. */
        CLAIM,
        /** A queued mesh needs main-thread capture or competes for retained capture capacity. */
        DEFERRED,
        /** The render thread orders completed results before transferring them. */
        UPLOAD
    }

    /**
     * Smaller ranks run first. VISIBLE accepts signed int ranks and uses the lattice index to break ties.
     * Work is absent before admission. Priority and sequence are the native key and stable tie breaker.
     * The search thread and workers may only read immutable or safely published client state here.
     * Concurrent selectors may start ranking the same job. A rank already in progress may overlap its completion.
     */
    long rank(RenderSection section, ChunkUpdateType type, @Nullable TerrainWork work, long priority, long sequence);

    /** Reports an actual, valid claim by the executor or the render-thread capture queue. */
    default void claimed(TerrainWork work) {
    }
}
