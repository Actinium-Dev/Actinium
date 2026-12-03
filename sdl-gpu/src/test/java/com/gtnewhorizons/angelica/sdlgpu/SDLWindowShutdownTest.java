package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SDLWindowShutdownTest {
    @Test
    void closesBackendBeforeDeviceAndClearsWindowLast() {
        final List<String> calls = new ArrayList<>();
        SDLGPUGate.finishWindowDestroy(() -> calls.add("backend"),
            () -> calls.add("device"), () -> calls.add("window"));
        assertEquals(List.of("backend", "device", "window"), calls);
    }

    @Test
    void shutdownFailureStillDestroysDeviceAndPreservesCleanupFailures() {
        final List<String> calls = new ArrayList<>();
        final IllegalStateException backendFailure = new IllegalStateException("backend failed");
        final IllegalStateException deviceFailure = new IllegalStateException("device failed");
        final IllegalStateException windowFailure = new IllegalStateException("window failed");
        final IllegalStateException failure = assertThrows(IllegalStateException.class,
            () -> SDLGPUGate.finishWindowDestroy(() -> {
                calls.add("backend");
                throw backendFailure;
            }, () -> {
                calls.add("device");
                throw deviceFailure;
            }, () -> {
                calls.add("window");
                throw windowFailure;
            }));
        assertSame(backendFailure, failure);
        assertEquals(List.of("backend", "device", "window"), calls);
        assertArrayEquals(new Throwable[]{deviceFailure, windowFailure}, failure.getSuppressed());
    }
}
