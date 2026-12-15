package net.coderbot.iris.gl.state;

/**
 * A notifier that can trigger uniform updates when values change.
 */
@FunctionalInterface
public interface ValueUpdateNotifier {
	/** No-op notifier for uniforms that are polled per-frame rather than push-notified */
	ValueUpdateNotifier NONE = listener -> {};

	/**
	 * Registers a callback or clears all registrations when given null.
	 */
	void setListener(Runnable listener);

	/** Single-slot notifiers clear their slot. Shared notifiers remove only the given callback. */
	default void removeListener(Runnable listener) {
		setListener(null);
	}
}
