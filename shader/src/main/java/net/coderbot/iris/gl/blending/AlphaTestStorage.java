package net.coderbot.iris.gl.blending;

import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaBooleanLayer;
import com.gtnewhorizons.angelica.glsm.hooks.VanillaStateLayer;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import lombok.Getter;

public class AlphaTestStorage {
	private static boolean originalAlphaTestEnable;
    private static AlphaTest originalAlphaTest;
	@Getter
    private static boolean alphaTestLocked;
	@Getter
	private static boolean overrideHeld;

    public static void overrideAlphaTest(AlphaTest override) {
		if (!overrideHeld) {
            final AlphaState alphaState = GLStateManager.getAlphaState();

			originalAlphaTestEnable = GLStateManager.getAlphaTest().isEnabled();
			originalAlphaTest = new AlphaTest(AlphaTestFunction.fromGlId(alphaState.getFunction()).orElse(AlphaTestFunction.ALWAYS), alphaState.getReference());
		}

		setOverrideHeld(true);
		alphaTestLocked = false;
		try {
			if (override == null) {
				GLStateManager.disableAlphaTest();
			} else {
				GLStateManager.enableAlphaTest();
				GLSMDepthStencilAlpha.glAlphaFunc(override.getFunction().getGlId(), override.getReference());
			}
		} finally {
			alphaTestLocked = true;
		}
	}

	public static void deferAlphaTestToggle(boolean enabled) {
		if (overrideHeld && originalAlphaTestEnable != enabled) {
			ModelDrawInputs.invalidateCurrent();
		}
		originalAlphaTestEnable = enabled;
	}

	public static void deferAlphaFunc(int function, float reference) {
		final AlphaTestFunction alphaFunction = AlphaTestFunction.fromGlId(function).get();
		if (overrideHeld && (originalAlphaTest.getFunction() != alphaFunction
			|| Float.compare(originalAlphaTest.getReference(), reference) != 0)) {
			ModelDrawInputs.invalidateCurrent();
		}
		originalAlphaTest = new AlphaTest(alphaFunction, reference);
	}

	public static void restoreAlphaTest() {
		if (!overrideHeld) {
			return;
		}

		alphaTestLocked = false;

		if (originalAlphaTestEnable) {
            GLStateManager.enableAlphaTest();
		} else {
            GLStateManager.disableAlphaTest();
		}

        GLSMDepthStencilAlpha.glAlphaFunc(originalAlphaTest.getFunction().getGlId(), originalAlphaTest.getReference());
		setOverrideHeld(false);
	}

	/** Invalidates model inputs only when changing between live and deferred values changes them. */
	private static void setOverrideHeld(boolean held) {
		if (overrideHeld == held) {
			return;
		}
		final AlphaState live = GLStateManager.getAlphaState();
		if (originalAlphaTestEnable != GLStateManager.getAlphaTest().isEnabled()
			|| originalAlphaTest.getFunction().getGlId() != live.getFunction()
			|| Float.compare(originalAlphaTest.getReference(), live.getReference()) != 0) {
			ModelDrawInputs.invalidateCurrent();
		}
		overrideHeld = held;
	}

	/** Exposes the deferred vanilla alpha-test enable state to GLSM. */
	public static final VanillaBooleanLayer ENABLE_LAYER = new VanillaBooleanLayer() {
		@Override
		public boolean isOverrideHeld() {
			return overrideHeld;
		}

		@Override
		public boolean getVanilla() {
			return originalAlphaTestEnable;
		}

		@Override
		public void setVanilla(boolean enabled) {
			deferAlphaTestToggle(enabled);
		}
	};

	/** Exposes the deferred vanilla alpha-test function to GLSM. */
	public static final VanillaStateLayer<AlphaState> FUNC_LAYER = new VanillaStateLayer<>() {
		@Override
		public boolean isOverrideHeld() {
			return overrideHeld;
		}

		@Override
		public void readVanilla(AlphaState into) {
			into.setFunction(originalAlphaTest.getFunction().getGlId());
			into.setReference(originalAlphaTest.getReference());
		}

		@Override
		public void writeVanilla(AlphaState from) {
			deferAlphaFunc(from.getFunction(), from.getReference());
		}
	};
}
