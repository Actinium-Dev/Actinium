package net.coderbot.iris.gl.state;

import java.util.Arrays;

/** Delivers state changes to the active uniforms and samplers that use that state. */
public final class MultiListenerNotifier implements ValueUpdateNotifier {
    private Runnable[] listeners = new Runnable[4];
    private int count;
    private int generation;

    @Override
    public void setListener(Runnable listener) {
        if (listener == null) {
            Arrays.fill(listeners, 0, count, null);
            count = 0;
            generation++;
            return;
        }
        for (int index = 0; index < count; index++) {
            if (listeners[index] == listener) {
                return;
            }
        }
        if (count == listeners.length) {
            listeners = Arrays.copyOf(listeners, count * 2);
        }
        listeners[count++] = listener;
    }

    /** Removes a registration by identity while retaining the other registrations in order. */
    @Override
    public void removeListener(Runnable listener) {
        for (int index = 0; index < count; index++) {
            if (listeners[index] != listener) {
                continue;
            }
            int moved = count - index - 1;
            if (moved > 0) {
                System.arraycopy(listeners, index + 1, listeners, index, moved);
            }
            listeners[--count] = null;
            generation++;
            return;
        }
    }

    /** Runs registrations on the render thread, stopping when callbacks remove registrations. */
    public void run() {
        Runnable[] currentListeners = listeners;
        int currentGeneration = generation;
        for (int index = 0, size = count; index < size && generation == currentGeneration; index++) {
            currentListeners[index].run();
        }
    }
}
