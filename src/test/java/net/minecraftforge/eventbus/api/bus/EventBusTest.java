package net.minecraftforge.eventbus.api.bus;

import net.minecraftforge.eventbus.api.event.MutableEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventBusTest {
    @Test
    void listenerGateDispatchesOnlyAfterRegistration() {
        final EventBus<MutableEvent> bus = EventBus.create(MutableEvent.class);
        final MutableEvent event = new MutableEvent();
        final List<MutableEvent> calls = new ArrayList<>();
        assertFalse(bus.hasListeners());
        bus.addListener(calls::add);
        assertTrue(bus.hasListeners());
        if (bus.hasListeners()) bus.post(event);
        assertEquals(List.of(event), calls);
    }

    @Test
    void invokesListenersInRegistrationOrderIncludingDuplicates() {
        EventBus<MutableEvent> bus = EventBus.create(MutableEvent.class);
        MutableEvent event = new MutableEvent();
        List<String> calls = new ArrayList<>();
        Consumer<MutableEvent> repeated = received -> {
            assertSame(event, received);
            calls.add("repeated");
        };
        bus.addListener(received -> calls.add("first"));
        bus.addListener(repeated);
        bus.addListener(received -> calls.add("middle"));
        bus.addListener(repeated);

        bus.post(event);

        assertEquals(List.of("first", "repeated", "middle", "repeated"), calls);
    }

    @Test
    void defersListenersAddedDuringDispatchUntilTheNextPost() {
        EventBus<MutableEvent> bus = EventBus.create(MutableEvent.class);
        MutableEvent event = new MutableEvent();
        List<String> calls = new ArrayList<>();
        bus.addListener(received -> {
            calls.add("first");
            bus.addListener(later -> calls.add("added"));
        });
        bus.addListener(received -> calls.add("second"));

        bus.post(event);

        assertEquals(List.of("first", "second"), calls);
        calls.clear();

        bus.post(event);

        assertEquals(List.of("first", "second", "added"), calls);
    }

    @Test
    void propagatesListenerFailuresAndStopsDispatch() {
        EventBus<MutableEvent> bus = EventBus.create(MutableEvent.class);
        MutableEvent event = new MutableEvent();
        List<String> calls = new ArrayList<>();
        IllegalStateException failure = new IllegalStateException("Listener failed");
        bus.addListener(received -> calls.add("before"));
        bus.addListener(received -> {
            calls.add("failing");
            throw failure;
        });
        bus.addListener(received -> calls.add("after"));

        assertSame(failure, assertThrows(IllegalStateException.class, () -> bus.post(event)));
        assertEquals(List.of("before", "failing"), calls);
    }
}
