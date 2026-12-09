package com.gtnewhorizons.angelica.glsm.profiling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class DebugCountersTest {

    @Test
    void reportsOnlyTheTrafficBetweenTwoSnapshots() {
        final DebugCounters.Snapshot start = DebugCounters.snapshot();

        DebugCounters.PBR_ANIM_UPDATES.add(7L);
        DebugCounters.PBR_ANIM_DRY_RUNS.add(3L);

        final DebugCounters.Delta delta = DebugCounters.snapshot().since(start);

        assertEquals(7L, delta.pbrAnimUpdates());
        assertEquals(3L, delta.pbrAnimDryRuns());
        assertEquals(0L, delta.transferWaitNanos());
        assertEquals(0L, delta.presents());
        assertEquals(0L, delta.emptyAcquires());
        assertFalse(delta.isEmpty());
    }

    @Test
    void keepsSumsCumulativeAcrossSuccessiveSnapshots() {
        final DebugCounters.Snapshot start = DebugCounters.snapshot();

        DebugCounters.TRANSFER_WAIT_NANOS.add(1_000L);
        final DebugCounters.Snapshot afterFirstSample = DebugCounters.snapshot();
        DebugCounters.TRANSFER_WAIT_NANOS.add(500L);
        final DebugCounters.Snapshot afterSecondSample = DebugCounters.snapshot();

        assertEquals(1_000L, afterFirstSample.since(start).transferWaitNanos());
        assertEquals(1_500L, afterSecondSample.since(start).transferWaitNanos());
        assertEquals(500L, afterSecondSample.since(afterFirstSample).transferWaitNanos());
    }

}
