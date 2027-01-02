package com.dhj.actinium.compat.modernsplash;

import org.junit.jupiter.api.Test;
import org.lwjgl.LWJGLException;

import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModernSplashLockCompatTest {

    @Test
    void releasesSplashLockDuringContextSwitchAndRestoresIt() throws Exception {
        ReentrantLock lock = new ReentrantLock(true);
        lock.lock();
        try {
            ModernSplashLockCompat.makeCurrentWithReleasedLock(lock, () -> assertFalse(lock.isLocked()));
            assertTrue(lock.isHeldByCurrentThread());
        } finally {
            lock.unlock();
        }
    }

    @Test
    void restoresSplashLockWhenContextSwitchFails() {
        ReentrantLock lock = new ReentrantLock(true);
        lock.lock();
        try {
            assertThrows(
                TestContextException.class,
                () -> ModernSplashLockCompat.makeCurrentWithReleasedLock(lock, () -> {
                    throw new TestContextException();
                })
            );
            assertTrue(lock.isHeldByCurrentThread());
        } finally {
            lock.unlock();
        }
    }

    private static final class TestContextException extends LWJGLException {
    }
}