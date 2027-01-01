package net.coderbot.iris;

import net.minecraftforge.fml.common.ProgressManager;
import net.minecraftforge.fml.common.ProgressManager.ProgressBar;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StartupShaderProgressTest {
    @Test
    void failedFolderClosesOnlyItsOwnBarsAndIgnoresWorkerUpdates() {
        List<ProgressBar> previous = bars();
        RuntimeException failure = new IllegalStateException("failed link");
        assertEquals(failure, assertThrows(IllegalStateException.class, () -> {
            try (var progress = new StartupShaderProgress("test.zip")) {
                StartupShaderProgress.start(3);
                StartupShaderProgress.program("terrain");
                CompletableFuture.runAsync(() -> StartupShaderProgress.program("unrelated")).join();
                ProgressBar first = bars().get(previous.size() + 1);
                assertEquals(1, first.getStep());
                assertEquals("terrain", first.getMessage());

                StartupShaderProgress.start(2);
                assertEquals(first.getSteps(), first.getStep());
                StartupShaderProgress.program("shadow");
                assertEquals(previous.size() + 2, bars().size());
                throw failure;
            }
        }));
        assertEquals(previous, bars());
    }

    private static List<ProgressBar> bars() {
        List<ProgressBar> result = new ArrayList<>();
        ProgressManager.barIterator().forEachRemaining(result::add);
        return result;
    }
}
