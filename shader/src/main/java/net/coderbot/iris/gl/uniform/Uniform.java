package net.coderbot.iris.gl.uniform;

import net.coderbot.iris.gl.state.ValueUpdateNotifier;

public abstract class Uniform {
	protected final int location;
	private final ValueUpdateNotifier notifier;
	private final Runnable updateListener;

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
		if (notifier != null) {
			notifier.setListener(updateListener);
		}
	}

	public final void removeListener() {
		if (notifier != null) {
			notifier.removeListener(updateListener);
		}
	}

	protected abstract void updateValue();

	public final int getLocation() {
		return location;
	}

	public final ValueUpdateNotifier getNotifier() {
		return notifier;
	}
}
