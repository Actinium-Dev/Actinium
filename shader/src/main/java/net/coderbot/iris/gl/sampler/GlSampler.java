package net.coderbot.iris.gl.sampler;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.util.function.IntSupplier;

public class GlSampler extends GlObject implements IntSupplier {
	public GlSampler(boolean linear, boolean mipmapped, boolean linearMipmaps, boolean hardwareShadow) {
		if (!RenderSystem.supportsSamplerObjects()) {
			this.setHandle(0);
			return;
		}

		this.setHandle(RenderSystem.genSampler());

		RenderSystem.samplerParameteri(getId(), GL11.GL_TEXTURE_MAG_FILTER, linear ? GL11.GL_LINEAR : GL11.GL_NEAREST);
		RenderSystem.samplerParameteri(getId(), GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		RenderSystem.samplerParameteri(getId(), GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

		if (mipmapped) {
			int nearest = linearMipmaps ? GL11.GL_NEAREST_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_NEAREST;
			RenderSystem.samplerParameteri(getId(), GL11.GL_TEXTURE_MIN_FILTER, linear ? GL11.GL_LINEAR_MIPMAP_LINEAR : nearest);
		} else {
			RenderSystem.samplerParameteri(getId(), GL11.GL_TEXTURE_MIN_FILTER, linear ? GL11.GL_LINEAR : GL11.GL_NEAREST);
		}

		if (hardwareShadow) {
			RenderSystem.samplerParameteri(getId(), GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
			RenderSystem.samplerParameteri(getId(), GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
		}
	}

	@Override
	protected void destroyInternal() {
		RenderSystem.destroySampler(handle());
	}

	public int getId() {
		return handle();
	}

	@Override
	public int getAsInt() {
		return getId();
	}
}
