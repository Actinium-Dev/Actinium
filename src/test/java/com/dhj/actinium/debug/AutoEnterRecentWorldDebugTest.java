package com.dhj.actinium.debug;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AutoEnterRecentWorldDebugTest {
    @Test
    void selectsTheLocalWorldWithTheLatestLastPlayedTime() {
        LocalWorld older = new LocalWorld("older", 100L);
        LocalWorld newest = new LocalWorld("newest", 300L);
        LocalWorld middle = new LocalWorld("middle", 200L);

        assertSame(newest, AutoEnterRecentWorldDebug.mostRecentlyPlayed(
            List.of(older, newest, middle), LocalWorld::lastPlayed));
    }

    @Test
    void returnsNoWorldForAnEmptySaveList() {
        assertNull(AutoEnterRecentWorldDebug.mostRecentlyPlayed(List.of(), LocalWorld::lastPlayed));
    }

    @Test
    void explicitlySelectedBenchmarkWorldTakesPrecedenceOverRecency() {
        LocalWorld target = new LocalWorld("benchmark-copy", 100L);
        LocalWorld recent = new LocalWorld("user-world", 300L);
        assertSame(target, AutoEnterRecentWorldDebug.namedWorld(
            List.of(recent, target), LocalWorld::name, "benchmark-copy"));
        assertThrows(IllegalArgumentException.class, () -> AutoEnterRecentWorldDebug.namedWorld(
            List.of(recent), LocalWorld::name, "benchmark-copy"));
    }

    @Test
    void abortsTheBenchmarkOnDisconnectAndOnTitleReturnBeforeWorldLoad() {
        assertTrue(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, true, false, true));
        assertTrue(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, false, true, false));
        assertFalse(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(false, false, true, true));
        assertFalse(AutoEnterWorldBenchmark.shouldAbortForGuiOpen(true, true, false, false));
    }

    private record LocalWorld(String name, long lastPlayed) {
    }
}
