package com.gtnewhorizons.angelica.sdlgpu.util;

import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ThreadRegistryTest {

    private static final class Entry extends ThreadRegistry.Owned {}

    @Test
    void lookupAndReleaseAreScopedToTheCallingThread() throws Exception {
        final ThreadRegistry<Entry> registry = new ThreadRegistry<>(new Entry[0]);
        final Entry local = registry.register(new Entry());
        try (var worker = Executors.newSingleThreadExecutor()) {
            final Entry other = worker.submit(() -> {
                assertNull(registry.current());
                assertNull(registry.release());
                assertThrows(IllegalStateException.class, () -> registry.register(local));
                return registry.register(new Entry());
            }).get(5, TimeUnit.SECONDS);

            assertSame(local, registry.current());
            assertSame(other, worker.submit(registry::current).get(5, TimeUnit.SECONDS));
            assertSame(local, registry.release());
            assertEquals(1, registry.size());
            assertNull(registry.current());

            registry.clear();
            assertNull(worker.submit(registry::current).get(5, TimeUnit.SECONDS));
            worker.submit(() -> registry.register(new Entry())).get(5, TimeUnit.SECONDS);
            assertEquals(1, registry.size());
        }
    }

    @Test
    void duplicateRegistrationKeepsTheOriginalEntry() {
        final ThreadRegistry<Entry> registry = new ThreadRegistry<>(new Entry[0]);
        final Entry first = registry.register(new Entry());
        assertThrows(IllegalStateException.class, () -> registry.register(new Entry()));
        assertSame(first, registry.current());
    }

}
