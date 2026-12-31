package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaBooleanLayer;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaStateLayer;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import lombok.Getter;

import java.util.Objects;

public class BlendModeStorage {
	private static boolean originalBlendEnable;
	private static final BlendState originalBlend = new BlendState();
	/** Reuses storage to compare live and deferred inputs when their source changes. */
	private static final BlendState modelInputsScratch = new BlendState();
	@Getter private static boolean blendLocked;
	@Getter private static boolean hasDeferredChanges;
	@Getter private static boolean overrideHeld;
	private static boolean hasGlobalOverride;
	private static TemporaryBlend temporary;
	/** Null values disable blending for that buffer; other buffers follow vanilla state. */
	private static final Int2ObjectOpenHashMap<BlendState> bufferOverrides = new Int2ObjectOpenHashMap<>();
	private static final BlendStateAccess DEFAULT_STATE_ACCESS = new BlendStateAccessImpl();
	private static BlendStateAccess stateAccess = DEFAULT_STATE_ACCESS;

	public static void overrideBlend(BlendState override) {
		temporary = null;
		captureVanilla();

		setOverrideHeld(true);
		hasGlobalOverride = true;
		blendLocked = false;
		try {
			if (override == null) {
				stateAccess.setBlendEnabled(false);
			} else {
				stateAccess.setBlendEnabled(true);
				stateAccess.setBlendFunction(override);
			}
		} finally {
			blendLocked = true;
		}
	}

	public static void overrideBufferBlend(int index, BlendState override) {
		captureVanilla();
		bufferOverrides.put(index, override);
		applyBufferBlend(index, override);

		blendLocked = true;
		setOverrideHeld(true);
	}

	private static void applyBufferBlend(int index, BlendState override) {
		if (override == null) {
			stateAccess.setBufferBlendEnabled(index, false);
		} else {
			stateAccess.setBufferBlendEnabled(index, true);
			stateAccess.setBufferBlendFunction(index, override);
		}
	}

	public static void deferBlendModeToggle(boolean enabled) {
		prepareDeferredState();
		if (overrideHeld && originalBlendEnable != enabled) {
			ModelDrawInputs.invalidateCurrent();
		}
		originalBlendEnable = enabled;
		hasDeferredChanges = true;
	}

	public static void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
		prepareDeferredState();
		if (overrideHeld && (originalBlend.getSrcRgb() != srcRgb || originalBlend.getDstRgb() != dstRgb
			|| originalBlend.getSrcAlpha() != srcAlpha || originalBlend.getDstAlpha() != dstAlpha)) {
			ModelDrawInputs.invalidateCurrent();
		}
		originalBlend.setAll(srcRgb, dstRgb, srcAlpha, dstAlpha);
		hasDeferredChanges = true;
	}

	public static void flushDeferredBlend() {
		if (!canFlushDeferredBlend()) return;
		flushBatchesBeforeIndexedBlend();
		if (!canFlushDeferredBlend()) return;

		boolean previousLock = blendLocked;
		blendLocked = false;
		try {
			applyOriginalBlend();
			applyBufferOverrides();
			hasDeferredChanges = false;
		} finally {
			blendLocked = previousLock;
		}
	}

	private static boolean canFlushDeferredBlend() {
		return hasDeferredChanges && !hasGlobalOverride && temporary == null;
	}

	// Draining queued geometry can switch passes and replace the indexed overrides.
	private static void flushBatchesBeforeIndexedBlend() {
		if (!bufferOverrides.isEmpty()) stateAccess.beforeIndexedBlendChange();
	}

	// Global blend calls update every buffer, so reapply the pack's indexed overrides.
	private static void applyBufferOverrides() {
		if (bufferOverrides.isEmpty()) return;
		BatchStateGuard.suspend();
		try {
			for (var iterator = bufferOverrides.int2ObjectEntrySet().fastIterator(); iterator.hasNext(); ) {
				var entry = iterator.next();
				applyBufferBlend(entry.getIntKey(), entry.getValue());
			}
		} finally {
			BatchStateGuard.resume();
		}
	}

	/** A short-lived draw override inside a locked pass. Only the pass owns the indexed blend table. */
	public static final class TemporaryBlend {
		private final BlendState saved = new BlendState();
		private boolean enabled;
		private TemporaryBlend previous;

		public void apply(BlendState requested) {
			if (!blendLocked) throw new IllegalStateException("Temporary blending requires a locked pass");
			flushBatchesBeforeIndexedBlend();
			if (!blendLocked) return;
			previous = temporary;
			enabled = stateAccess.isBlendEnabled();
			stateAccess.copyBlendState(saved);
			temporary = this;
			blendLocked = false;
			try {
				stateAccess.setBlendEnabled(true);
				stateAccess.setBlendFunction(requested);
				// A pack can store non-color data in any target, including draw buffer zero.
				applyBufferOverrides();
			} catch (RuntimeException | Error failure) {
				restoreAfterFailure(failure);
				throw failure;
			} finally {
				blendLocked = overrideHeld;
			}
		}

		public void restore() {
			if (temporary != this) return;
			try {
				flushBatchesBeforeIndexedBlend();
			} catch (RuntimeException | Error failure) {
				restoreAfterFailure(failure);
				throw failure;
			}
			restoreCurrent();
		}

		private void restoreAfterFailure(Throwable failure) {
			try {
				restoreCurrent();
			} catch (RuntimeException | Error cleanup) {
				if (cleanup != failure) failure.addSuppressed(cleanup);
			}
		}

		private void restoreCurrent() {
			if (temporary != this) return;
			temporary = previous;
			previous = null;
			blendLocked = false;
			try {
				if (temporary != null || hasGlobalOverride) {
					stateAccess.setBlendEnabled(enabled);
					stateAccess.setBlendFunction(saved);
				} else {
					applyOriginalBlend();
					hasDeferredChanges = false;
				}
			} catch (RuntimeException | Error failure) {
				// A listener can fail after the driver has already reset all indexed targets.
				try {
					applyBufferOverrides();
				} catch (RuntimeException | Error cleanup) {
					if (cleanup != failure) failure.addSuppressed(cleanup);
				}
				throw failure;
			} finally {
				blendLocked = overrideHeld;
			}
			applyBufferOverrides();
		}
	}

	public static void restoreBlend() {
		if (!overrideHeld) {
			return;
		}

		temporary = null;
		hasGlobalOverride = false;
		blendLocked = false;
		bufferOverrides.clear();
		try {
			applyOriginalBlend();
		} finally {
			// The pass is over even if a blend-change listener throws after the driver write.
			hasDeferredChanges = false;
			setOverrideHeld(false);
		}
	}

	private static void prepareDeferredState() {
		if (!blendLocked && !hasDeferredChanges) {
			saveCurrentBlend();
		}
	}

	private static void saveCurrentBlend() {
		final boolean previousEnable = originalBlendEnable;
		if (overrideHeld) {
			modelInputsScratch.set(originalBlend);
		}
		originalBlendEnable = stateAccess.isBlendEnabled();
		stateAccess.copyBlendState(originalBlend);
		if (overrideHeld && (previousEnable != originalBlendEnable || !modelInputsScratch.sameAs(originalBlend))) {
			ModelDrawInputs.invalidateCurrent();
		}
	}

	/** Invalidates model inputs only when changing between live and deferred values changes them. */
	private static void setOverrideHeld(boolean held) {
		if (overrideHeld == held) {
			return;
		}
		stateAccess.copyBlendState(modelInputsScratch);
		if (originalBlendEnable != stateAccess.isBlendEnabled() || !originalBlend.sameAs(modelInputsScratch)) {
			ModelDrawInputs.invalidateCurrent();
		}
		overrideHeld = held;
	}

	private static void captureVanilla() {
		if (!overrideHeld) {
			saveCurrentBlend();
		}
	}

	private static void applyOriginalBlend() {
		stateAccess.setBlendEnabled(originalBlendEnable);
		stateAccess.setBlendFunction(originalBlend);
	}

	static void setBlendStateAccessForTesting(BlendStateAccess access) {
		stateAccess = Objects.requireNonNull(access, "access");
		resetStorageState();
		saveCurrentBlend();
	}

	static void restoreDefaultBlendStateAccessForTesting() {
		stateAccess = DEFAULT_STATE_ACCESS;
		resetStorageState();
	}

	private static void resetStorageState() {
		temporary = null;
		blendLocked = false;
		hasDeferredChanges = false;
		overrideHeld = false;
		hasGlobalOverride = false;
		bufferOverrides.clear();
	}

	/** Exposes the deferred vanilla enable state to GLSM without replacing the shader override. */
	public static final VanillaBooleanLayer ENABLE_LAYER = new VanillaBooleanLayer() {
		@Override
		public boolean isOverrideHeld() {
			return overrideHeld;
		}

		@Override
		public boolean getVanilla() {
			return originalBlendEnable;
		}

		@Override
		public void setVanilla(boolean enabled) {
			deferBlendModeToggle(enabled);
		}
	};

	/** Exposes the deferred vanilla blend function to GLSM without replacing the shader override. */
	public static final VanillaStateLayer<BlendState> FUNC_LAYER = new VanillaStateLayer<>() {
		@Override
		public boolean isOverrideHeld() {
			return overrideHeld;
		}

		@Override
		public void readVanilla(BlendState into) {
			into.set(originalBlend);
		}

		@Override
		public void writeVanilla(BlendState from) {
			deferBlendFunc(from.getSrcRgb(), from.getDstRgb(), from.getSrcAlpha(), from.getDstAlpha());
		}
	};

	/**
	 * Provides the concrete blend state operations used by the override state machine.
	 */
	interface BlendStateAccess {
		/** Drains draws that depend on the current pass before its indexed state changes. */
		void beforeIndexedBlendChange();

		/** Returns the actual global blend enable state. */
		boolean isBlendEnabled();

		/** Copies the actual global blend function into {@code destination}. */
		void copyBlendState(BlendState destination);

		/** Applies the actual global blend enable state. */
		void setBlendEnabled(boolean enabled);

		/** Applies the actual global blend function. */
		void setBlendFunction(BlendState state);

		/** Applies an indexed blend enable override. */
		void setBufferBlendEnabled(int index, boolean enabled);

		/** Applies an indexed blend function override. */
		void setBufferBlendFunction(int index, BlendState state);
	}

	private static final class BlendStateAccessImpl implements BlendStateAccess {
		@Override
		public void beforeIndexedBlendChange() {
			GLStateManager.beforeUncapturedStateChange();
		}

		@Override
		public boolean isBlendEnabled() {
			return GLStateManager.getBlendMode().isEnabled();
		}

		@Override
		public void copyBlendState(BlendState destination) {
			destination.set(GLStateManager.getBlendState());
		}

		@Override
		public void setBlendEnabled(boolean enabled) {
			if (enabled) {
				GLStateManager.enableBlend();
			} else {
				GLStateManager.disableBlend();
			}
		}

		@Override
		public void setBlendFunction(BlendState state) {
			GLStateManager.tryBlendFuncSeparate(
				state.getSrcRgb(), state.getDstRgb(), state.getSrcAlpha(), state.getDstAlpha()
			);
		}

		@Override
		public void setBufferBlendEnabled(int index, boolean enabled) {
			if (enabled) {
				RenderSystem.enableBufferBlend(index);
			} else {
				RenderSystem.disableBufferBlend(index);
			}
		}

		@Override
		public void setBufferBlendFunction(int index, BlendState state) {
			RenderSystem.blendFuncSeparatei(
				index, state.getSrcRgb(), state.getDstRgb(), state.getSrcAlpha(), state.getDstAlpha()
			);
		}
	}
}
