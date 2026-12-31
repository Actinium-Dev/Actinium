package net.coderbot.iris.gl.blending;

public class AlphaTestOverride {
	public static final AlphaTestOverride OFF = new AlphaTestOverride(null);

	private final AlphaTest alphaTest;

	public AlphaTestOverride(AlphaTest alphaTest) {
		this.alphaTest = alphaTest;
	}

	public void apply() {
		AlphaTestStorage.overrideAlphaTest(this.alphaTest);
	}

	/** Both disabled GL state and GL_ALWAYS suppress the runtime alpha comparison. */
	public boolean isDisabled() {
		return alphaTest == null || alphaTest.getFunction() == AlphaTestFunction.ALWAYS;
	}

	public float getReference() {
		return isDisabled() ? -1.0f : alphaTest.getReference();
	}

	public static void restore() {
		AlphaTestStorage.restoreAlphaTest();
	}
}
