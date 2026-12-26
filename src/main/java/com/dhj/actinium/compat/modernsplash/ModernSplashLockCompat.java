package com.dhj.actinium.compat.modernsplash;

import com.gtnewhorizon.gtnhlib.compat.Mods;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Drawable;

import java.util.concurrent.locks.Lock;

/** Keeps ModernSplash context migration outside its splash lock. */
public final class ModernSplashLockCompat {

    private ModernSplashLockCompat() {
    }

    /**
     * Switches the drawable used by {@code SplashProgress.resume} while the splash lock is available
     * to the rendering thread. The lock is restored even when LWJGL rejects the context switch.
     */
    public static void makeCurrent(Drawable drawable, Lock splashLock) throws LWJGLException {
        if (!Mods.MODERNSPLASH) {
            drawable.makeCurrent();
            return;
        }
        makeCurrentWithReleasedLock(splashLock, drawable::makeCurrent);
    }

    @FunctionalInterface
    interface ContextSwitch {
        void makeCurrent() throws LWJGLException;
    }

    static void makeCurrentWithReleasedLock(Lock splashLock, ContextSwitch contextSwitch) throws LWJGLException {
        splashLock.unlock();
        try {
            contextSwitch.makeCurrent();
        } finally {
            splashLock.lock();
        }
    }
}