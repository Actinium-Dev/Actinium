package net.coderbot.iris.gl.state;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MultiListenerNotifierTest {
    @Test
    void deliversEveryRegistrationOnceAfterGrowingAndRepeatedRegistration() {
        MultiListenerNotifier notifier = new MultiListenerNotifier();
        List<Integer> calls = new ArrayList<>();
        for (int index = 0; index < 12; index++) {
            int value = index;
            Runnable listener = () -> calls.add(value);
            notifier.setListener(listener);
            notifier.setListener(listener);
        }

        notifier.run();

        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), calls);
    }

    @Test
    void removesOnlyTheRequestedRegistrationAndAllowsReactivation() {
        MultiListenerNotifier notifier = new MultiListenerNotifier();
        List<String> calls = new ArrayList<>();
        Runnable first = () -> calls.add("first");
        Runnable second = () -> calls.add("second");
        Runnable third = () -> calls.add("third");
        notifier.setListener(first);
        notifier.setListener(second);
        notifier.setListener(third);

        notifier.removeListener(second);
        notifier.run();
        assertEquals(List.of("first", "third"), calls);

        calls.clear();
        notifier.setListener(null);
        notifier.run();
        assertEquals(List.of(), calls);
        notifier.setListener(second);
        notifier.run();
        assertEquals(List.of("second"), calls);
    }

    @Test
    void clearingRegistrationsDuringNotificationStopsTheCurrentDispatch() {
        MultiListenerNotifier notifier = new MultiListenerNotifier();
        List<String> calls = new ArrayList<>();
        notifier.setListener(() -> {
            calls.add("first");
            notifier.setListener(null);
        });
        notifier.setListener(() -> calls.add("second"));

        notifier.run();

        assertEquals(List.of("first"), calls);
    }

    @Test
    void addingRegistrationsDuringNotificationDefersThemUntilTheNextEvent() {
        MultiListenerNotifier notifier = new MultiListenerNotifier();
        List<String> calls = new ArrayList<>();
        Runnable added = () -> calls.add("added");
        notifier.setListener(() -> {
            calls.add("first");
            notifier.setListener(added);
        });

        notifier.run();
        assertEquals(List.of("first"), calls);
        calls.clear();
        notifier.run();
        assertEquals(List.of("first", "added"), calls);
    }

    @Test
    void removingRegistrationsDuringNotificationStopsBeforeTheCompactedArrayIsRead() {
        MultiListenerNotifier notifier = new MultiListenerNotifier();
        List<String> calls = new ArrayList<>();
        Runnable removed = () -> calls.add("removed");
        notifier.setListener(() -> {
            calls.add("first");
            notifier.removeListener(removed);
        });
        notifier.setListener(removed);
        notifier.setListener(() -> calls.add("last"));

        notifier.run();
        assertEquals(List.of("first"), calls);
        calls.clear();
        notifier.run();
        assertEquals(List.of("first", "last"), calls);
    }
}
