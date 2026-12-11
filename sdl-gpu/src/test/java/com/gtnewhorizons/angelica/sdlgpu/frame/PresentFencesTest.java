package com.gtnewhorizons.angelica.sdlgpu.frame;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresentFencesTest {
    @Test
    void retiresTheOldestFenceOnlyAfterFlushingAndReacquiringItsSlot() {
        List<String> calls = new ArrayList<>();
        PresentFences fences = new PresentFences(() -> calls.add("flush"), fence -> calls.add("release " + fence));
        int framesInFlight = 2;

        assertTrue(fences.prepareAcquire(framesInFlight));
        fences.acquired(framesInFlight);
        fences.submitted(10);
        assertTrue(fences.prepareAcquire(framesInFlight));
        fences.acquired(framesInFlight);
        fences.submitted(11);
        assertTrue(calls.isEmpty());

        assertTrue(fences.prepareAcquire(framesInFlight));
        assertEquals(List.of("flush"), calls);
        fences.acquired(framesInFlight);
        fences.submitted(12);
        assertEquals(List.of("flush", "release 10"), calls);

        fences.releaseAll();
        fences.releaseAll();
        assertEquals(List.of("flush", "release 10", "release 11", "release 12"), calls);
    }

    @Test
    void keepsTheFenceWhenPresentIsSkippedBeforeOrDuringAcquire() {
        AtomicBoolean flushSucceeds = new AtomicBoolean(false);
        List<Long> released = new ArrayList<>();
        PresentFences fences = new PresentFences(flushSucceeds::get, released::add);
        fences.submitted(10);

        assertFalse(fences.prepareAcquire(1));
        assertTrue(released.isEmpty());

        flushSucceeds.set(true);
        assertTrue(fences.prepareAcquire(1));
        assertTrue(released.isEmpty());

        assertTrue(fences.prepareAcquire(1));
        fences.acquired(1);
        fences.releaseAll();
        assertEquals(List.of(10L), released);
    }
}
