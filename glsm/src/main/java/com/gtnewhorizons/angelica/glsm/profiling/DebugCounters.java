package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.concurrent.atomic.LongAdder;

/** Cumulative transfer, presentation and animation counters with independent consumer baselines. */
public final class DebugCounters {
    public static final LongAdder TRANSFER_WAIT_NANOS = new LongAdder();
    public static final LongAdder FENCE_WAIT_NANOS = new LongAdder();
    public static final LongAdder PRESENTS = new LongAdder();
    public static final LongAdder EMPTY_ACQUIRES = new LongAdder();
    public static final LongAdder PBR_ANIM_UPDATES = new LongAdder();
    public static final LongAdder PBR_ANIM_DRY_RUNS = new LongAdder();

    private DebugCounters() {}

    public static Snapshot snapshot() {
        return new Snapshot(
            TRANSFER_WAIT_NANOS.sum(),
            PRESENTS.sum(),
            EMPTY_ACQUIRES.sum(),
            PBR_ANIM_UPDATES.sum(),
            PBR_ANIM_DRY_RUNS.sum(),
            FENCE_WAIT_NANOS.sum());
    }

    /** Counter values read at one point in time. */
    public record Snapshot(long transferWaitNanos, long presents, long emptyAcquires, long pbrAnimUpdates, long pbrAnimDryRuns, long fenceWaitNanos) {
        public Delta since(Snapshot start) {
            return new Delta(
                transferWaitNanos - start.transferWaitNanos,
                presents - start.presents,
                emptyAcquires - start.emptyAcquires,
                pbrAnimUpdates - start.pbrAnimUpdates,
                pbrAnimDryRuns - start.pbrAnimDryRuns,
                fenceWaitNanos - start.fenceWaitNanos);
        }
    }

    /** Difference between two snapshots. */
    public record Delta(long transferWaitNanos, long presents, long emptyAcquires, long pbrAnimUpdates, long pbrAnimDryRuns, long fenceWaitNanos) {
        public boolean isEmpty() {
            return transferWaitNanos == 0L
                && presents == 0L
                && emptyAcquires == 0L
                && pbrAnimUpdates == 0L
                && pbrAnimDryRuns == 0L
                && fenceWaitNanos == 0L;
        }

    }
}
