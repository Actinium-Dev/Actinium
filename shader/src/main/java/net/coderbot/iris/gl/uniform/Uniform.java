package net.coderbot.iris.gl.uniform;

import net.coderbot.iris.gl.state.ValueUpdateNotifier;

public abstract class Uniform {
	protected final int location;
	private final ValueUpdateNotifier notifier;
	private final Runnable updateListener;
	private boolean initialized;

	Uniform(int location) {
		this(location, null);
	}

	Uniform(int location, ValueUpdateNotifier notifier) {
		this.location = location;
		this.notifier = notifier;
		this.updateListener = notifier == null ? null : this::updateValue;
	}

	public final void update() {
		updateValue();
		initialized = true;
		if (notifier != null) {
			notifier.setListener(updateListener);
		}
	}

	public final void removeListener() {
		if (notifier != null) {
			notifier.removeListener(updateListener);
		}
	}

	/** A shader initializer or a previous owner of a retained program can override the GL defaults. */
	protected final boolean isInitialized() {
		return initialized;
	}

	protected abstract void updateValue();

	public final int getLocation() {
		return location;
	}

	public final ValueUpdateNotifier getNotifier() {
		return notifier;
	}
}
