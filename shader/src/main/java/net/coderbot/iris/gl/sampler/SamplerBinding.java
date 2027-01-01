package net.coderbot.iris.gl.sampler;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.texture.TextureType;
import org.lwjgl.opengl.GL13;

import java.util.function.IntSupplier;

public class SamplerBinding {
	private final TextureType textureType;
	private final int textureUnit;
	private final IntSupplier texture;
	private final IntSupplier sampler;
	private final ValueUpdateNotifier notifier;
	private final Runnable updateListener;

	public SamplerBinding(TextureType type, int textureUnit, IntSupplier texture, IntSupplier sampler, ValueUpdateNotifier notifier) {
		this.textureType = type;
		this.textureUnit = textureUnit;
		this.texture = texture;
		this.sampler = sampler;
		this.notifier = notifier;
		this.updateListener = notifier == null ? null : this::onTextureChanged;
	}

	public void update() {
		updateSampler();

		if (notifier != null) {
			notifier.setListener(updateListener);
		}
	}

	public void removeListener() {
		if (notifier != null) {
			notifier.removeListener(updateListener);
		}
	}

	private void updateSampler() {
		RenderSystem.bindSamplerToUnit(textureUnit, sampler == null ? 0 : sampler.getAsInt());
		RenderSystem.bindTextureToUnit(textureType.getGlType(), textureUnit, texture.getAsInt());
	}

	private void onTextureChanged() {
		// Notifications also run during texture uploads, outside the program's sampler batch.
		int activeTexture = GLStateManager.getActiveTextureUnitForServerState();
		try {
			updateSampler();
		} finally {
			GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + activeTexture);
		}
	}
}
