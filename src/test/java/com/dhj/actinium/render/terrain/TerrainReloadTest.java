package com.dhj.actinium.render.terrain;

import com.dhj.actinium.api.render.terrain.TerrainRenderApi;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainReloadTest {
    private final TerrainReload reload = new TerrainReload();
    private final List<String> events = new ArrayList<>();

    private TerrainReload.Binding attach(String name) {
        return this.reload.attach(() -> this.events.add("stop " + name), () -> this.events.add("start " + name));
    }

    @Test
    void restoresOnlySurvivingAttachmentsAndTheNewWorldOfAReusedCamera() {
        var first = attach("primary");
        var old = attach("secondary");
        TerrainReload.Binding replacement;
        try (var frame = this.reload.begin()) {
            assertTrue(first.suspended());
            assertTrue(old.suspended());
            old.close();
            replacement = attach("replacement");
            assertTrue(replacement.suspended());
            attach("transient").close();
            assertThrows(IllegalStateException.class, this.reload::begin);
            assertEquals(List.of("stop primary", "stop secondary"), this.events);
        }
        assertFalse(first.suspended());
        assertFalse(replacement.suspended());
        assertEquals(List.of("stop primary", "stop secondary", "start primary", "start replacement"), this.events);
        first.close();
        this.events.clear();
        try (var frame = this.reload.begin()) {
            assertTrue(replacement.suspended());
        }
        assertEquals(List.of("stop replacement", "start replacement"), this.events);
    }

    @Test
    void theFirstCameraCanAttachDuringBaking() {
        TerrainReload.Binding created;
        try (var frame = this.reload.begin()) {
            created = attach("first");
            assertTrue(created.suspended());
        }
        assertFalse(created.suspended());
        assertEquals(List.of("start first"), this.events);
    }

    @Test
    void nestedModelBakeSharesTheOuterReloadEvenWhenTheFactoryRegistersLate() {
        TerrainRenderApi.Factory first = (world, access) -> null;
        TerrainRenderApi.Factory next = (world, access) -> null;
        var frames = new ArrayList<TerrainRenderApi.Factory>();
        TerrainReload.Binding binding = null;
        try {
            try (var outer = TerrainReload.suspendSubscribed()) {
                var previous = TerrainRenderApi.register(first);
                try (previous; var nested = TerrainReload.suspendSubscribed()) {
                    binding = TerrainReload.INSTANCE.attach(() -> this.events.add("stop"),
                        () -> frames.add(TerrainRenderApi.factory()));
                    assertTrue(binding.suspended());
                    assertThrows(IllegalStateException.class, () -> TerrainRenderApi.register(next));
                }
                assertTrue(binding.suspended());
                assertTrue(frames.isEmpty());
                try (var registration = TerrainRenderApi.register(next)) {
                    previous.close();
                    assertSame(next, TerrainRenderApi.factory());
                }
            }
            assertFalse(binding.suspended());
            assertEquals(1, frames.size());
            assertNull(frames.get(0));
            try (var registration = TerrainRenderApi.register(next); var frame = TerrainReload.suspendSubscribed()) {
                assertTrue(binding.suspended());
            }
            assertEquals(List.of("stop"), this.events);
            assertSame(next, frames.get(1));
        } finally {
            if (binding != null) binding.close();
        }
    }

    @Test
    void partialSuspensionResumesTheFailingCameraAndLeavesLaterCamerasAlone() {
        var problem = new IllegalStateException("builder failed");
        var recovery = new IllegalStateException("resume failed");
        var first = attach("first");
        var second = this.reload.attach(() -> {
            this.events.add("stop second");
            throw problem;
        }, () -> {
            this.events.add("start second");
            throw recovery;
        });
        var last = attach("last");
        assertSame(problem, assertThrows(IllegalStateException.class, this.reload::begin));
        assertSame(recovery, problem.getSuppressed()[0]);
        assertEquals(List.of("stop first", "stop second", "start first", "start second"), this.events);
        assertFalse(first.suspended());
        assertFalse(second.suspended());
        assertFalse(last.suspended());
        second.close();
        this.events.clear();
        try (var frame = this.reload.begin()) {
            assertTrue(last.suspended());
        }
        assertEquals(List.of("stop first", "stop last", "start first", "start last"), this.events);
    }

    @Test
    void bakingFailureRetainsAllRestoreErrorsAndUnloadsDuringResumeTakeEffectImmediately() {
        var problem = new IllegalArgumentException("bad model");
        var one = new IllegalStateException("first camera failed");
        var two = new IllegalStateException("second camera failed");
        var removed = new TerrainReload.Binding[1];
        this.reload.attach(() -> this.events.add("stop one"), () -> {
            removed[0].close();
            throw one;
        });
        this.reload.attach(() -> this.events.add("stop two"), () -> { throw two; });
        removed[0] = attach("removed");
        attach("survivor");
        var thrown = assertThrows(IllegalArgumentException.class, () -> {
            try (var frame = this.reload.begin()) {
                throw problem;
            }
        });
        assertSame(problem, thrown);
        assertSame(one, thrown.getSuppressed()[0]);
        assertSame(two, one.getSuppressed()[0]);
        assertEquals(List.of("stop one", "stop two", "stop removed", "stop survivor", "start survivor"), this.events);
    }
}
