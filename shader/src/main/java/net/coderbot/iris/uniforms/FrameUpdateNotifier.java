package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

public class FrameUpdateNotifier {
    private final ObjectArrayList<Runnable> listeners;

	public FrameUpdateNotifier() {
        listeners = new ObjectArrayList<>();
	}

	public void addListener(Runnable onNewFrame) {
		listeners.add(onNewFrame);
	}

	public void onNewFrame() {
        final var size = listeners.size();
        final Object[] array = listeners.elements();
        for (var i = 0; i < size; i++) {
            ((Runnable) array[i]).run();
        }
	}
}
