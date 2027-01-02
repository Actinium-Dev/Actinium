package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import org.jetbrains.annotations.Nullable;

import java.util.function.IntPredicate;

/**
 * One admission's client state, shared across capture, execution and publication.
 * The renderer owns the task, cancellation token, native buffers and collector completion.
 */
public interface TerrainWork {
    /** Suspend this exact section until its missing input signals {@link TerrainAccess#wake}. */
    TerrainWork WAIT = Decision.WAIT;
    /** Withdraw the current request, for example a sort that no longer has a source mesh. */
    TerrainWork SKIP = Decision.SKIP;
    /** Preserve demand for a later scheduling pass without acquiring a snapshot. */
    TerrainWork DEFER = Decision.DEFER;

    /** Admission decisions that create no work and receive no lifecycle callbacks. */
    enum Decision implements TerrainWork {
        WAIT, SKIP, DEFER
    }

    /** Operations that may require client state on a particular thread. */
    enum Phase {
        /** Creation of the immutable world snapshot on the render thread. */
        SNAPSHOT,
        /** Initial scan and geometry construction. */
        BUILD,
        /** Main-thread rendering of deferred blocks. */
        CAPTURE,
        /** Encoding of deferred geometry on the executor. */
        FINISH,
        /** Standalone transparent index generation. */
        SORT
    }

    /** The single terminal notification for an admitted work item. */
    enum Outcome {
        /** All geometry, indices and section data have been published. */
        PUBLISHED,
        /** The executor or scheduler cancelled the work. */
        CANCELLED,
        /** A newer owner, input or publication invalidated the work. */
        STALE,
        /** Capture, construction, transfer or installation failed. */
        FAILED,
        /** The renderer was destroyed before publication. */
        SHUTDOWN
    }

    /** Recheck captured input ownership. May run on workers, including while ranking queued jobs. */
    default boolean valid() {
        return true;
    }

    /** Observe a job's publication to the executor or deferred capture queue, on its submitting thread. */
    default void queued(Phase phase) {
    }

    /** Observe an actual valid claim, including targeted steals, on the thread claiming the job. */
    default void claimed(Phase phase) {
    }

    /** Bind phase-local client state until the returned scope closes. Null requires no cleanup. */
    default @Nullable TerrainScope enter(Phase phase) {
        return null;
    }

    /** The actual deferred block count and candidate layer count are known only after BUILD. */
    default @Nullable TerrainScope enterCapture(int blocks, int layers, boolean important) {
        return enter(Phase.CAPTURE);
    }

    /** Add cells requiring main-thread capture to the section mask. Existing deferred cells must remain set. */
    default boolean deferBlocks(long[] mask, boolean deferred) {
        return deferred;
    }

    /**
     * Add capture cells using the frozen base snapshot. The predicate accepts a mask bit index
     * (y << 8 | z << 4 | x), and returns true only for canonical air with no stored base fluid.
     * Client-owned attachments and block entities must also be checked before excluding a cell.
     * The predicate is borrowed only for this callback.
     */
    default boolean deferBlocks(long[] mask, boolean deferred, IntPredicate confirmedBaseAir) {
        return deferBlocks(mask, deferred);
    }

    /** Check the completed result and resolve owner-thread metadata before staging. */
    default boolean prepareUpload(ChunkTaskOutput output) {
        return true;
    }

    /** Final read-only veto after transfers, before any live row in this batch changes. */
    default boolean validateUpload(ChunkTaskOutput output) {
        return true;
    }

    /** All rows are installed. The output is borrowed only for this callback. */
    default void published(ChunkTaskOutput output) {
    }

    /** Invalidate any client publication when installation of the group is rolled back. */
    default void withdrawn(ChunkTaskOutput output) {
    }

    /** Return true to handle a logged non-fatal failure locally instead of propagating it. */
    default boolean recover(Throwable failure) {
        return false;
    }

    /** Release client state once on the render thread. A failure is supplied only for FAILED. */
    default void finished(Outcome outcome, @Nullable Throwable failure) {
    }
}
