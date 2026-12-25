package com.gtnewhorizons.angelica.glsm.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.MSG;
import org.lwjgl.system.windows.User32;

import java.nio.IntBuffer;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WindowEventQueueIntegrationTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void pendingThreadMessageSurvivesRepeatedProbes() throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> {
            // This thread owns no windows. A null HWND targets its own queue only.
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final int marker = User32.WM_APP + 277;
                final MSG message = MSG.malloc(stack);
                final IntBuffer error = stack.callocInt(1);
                assertTrue(WindowEventQueue.empty());
                assertTrue(User32.PostMessage(error, 0L, marker, 42L, 43L));
                assertFalse(WindowEventQueue.empty());
                assertFalse(WindowEventQueue.empty());
                assertTrue(User32.PeekMessage(message, 0L, marker, marker, User32.PM_REMOVE));
                assertEquals(42L, message.wParam());
                assertEquals(43L, message.lParam());
                assertTrue(WindowEventQueue.empty());
            }
            return null;
        });
        new Thread(check, "isolated-window-queue").start();
        check.get(10, TimeUnit.SECONDS);
    }

    @Test
    void consumesOnlyAnAdjacentPollForTheSameWindowAndSize() {
        var events = new WindowEventQueue();
        assertFalse(events.take(0));
        events.record(1, 800, 600, 100);
        assertTrue(events.take(10_100));
        assertTrue(events.matches(1, 800, 600));
        assertFalse(events.matches(2, 800, 600));
        assertFalse(events.matches(1, 1024, 600));
        assertFalse(events.matches(1, 800, 768));
        assertFalse(events.take(10_101));

        events.record(1, 800, 600, 100);
        events.clear();
        assertFalse(events.take(101));
        events.record(1, 800, 600, 100);
        assertFalse(events.take(99));
        events.record(1, 800, 600, 100);
        assertTrue(events.take(1_500_100));
        events.record(1, 800, 600, 100);
        assertFalse(events.take(2_000_100));
    }

    @Test
    void synchronousMessagesDuringPeekCanExhaustTheRemainingTime() {
        var events = new WindowEventQueue();
        events.record(1, 800, 600, 100);
        assertTrue(events.take(1_900_100));
        assertFalse(events.withinGap(2_000_100));
        assertFalse(events.take(2_000_101));
    }

    @Test
    void neverReusesAnotherThreadsPoll() throws Exception {
        var events = new WindowEventQueue();
        events.record(1, 800, 600, 100);
        var check = new FutureTask<>(() -> events.take(101));
        new Thread(check, "different-window-thread").start();
        assertFalse(check.get(10, TimeUnit.SECONDS));
        assertFalse(events.take(102));
    }
}
