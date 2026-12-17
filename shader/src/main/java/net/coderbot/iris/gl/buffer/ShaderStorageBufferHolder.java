package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import org.lwjgl.opengl.GL43;

import java.util.Collections;

public class ShaderStorageBufferHolder {
	private int cachedWidth;
	private int cachedHeight;
	private ShaderStorageBuffer[] buffers;
	private boolean destroyed;

	public ShaderStorageBufferHolder(Int2ObjectArrayMap<ShaderStorageInfo> overrides, int width, int height) {
		destroyed = false;
		cachedWidth = width;
		cachedHeight = height;
		checkBindings(overrides, SamplerLimits.get().getMaxShaderStorageUnits());
		buffers = new ShaderStorageBuffer[Collections.max(overrides.keySet()) + 1];
		overrides.forEach((index, bufferInfo) -> {
			if (bufferInfo.size() > RenderSystem.getVRAM()) {
				throw new OutOfVideoMemoryError("We only have " + toMib(RenderSystem.getVRAM()) + "MiB of RAM to work with, but the pack is requesting " + bufferInfo.size() + "! Can't continue.");
			}

			buffers[index] = new ShaderStorageBuffer(index, bufferInfo);

			if (bufferInfo.relative()) {
				buffers[index].resizeIfRelative(width, height);
			} else {
				buffers[index].allocate(bufferInfo.size());
			}
		});
		GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
	}

	private static long toMib(long x) {
		return x / 1024L / 1024L;
	}

	public void hasResizedScreen(int width, int height) {
		if (width != cachedWidth || height != cachedHeight) {
			cachedWidth = width;
			cachedHeight = height;
			for (ShaderStorageBuffer buffer : buffers) {
				if (buffer != null) {
					buffer.resizeIfRelative(width, height);
				}
			}
		}
	}

	public void setupBuffers() {
		if (destroyed) {
			throw new IllegalStateException("Tried to use destroyed buffer objects");
		}

		for (ShaderStorageBuffer buffer : buffers) {
			if (buffer != null) {
				buffer.bind();
			}
		}
	}

	static void checkBindings(Int2ObjectArrayMap<ShaderStorageInfo> overrides, int bindingCount) {
		for (int index : overrides.keySet()) {
			if (index < 0 || index >= bindingCount) {
				throw new IllegalStateException("SSBO binding " + index + " unavailable on a device with "
					+ bindingCount + " binding points");
			}
		}
	}

	public int getBufferIndex(int index) {
		if (index < 0 || index >= buffers.length || buffers[index] == null) {
			throw new IllegalArgumentException("Missing SSBO binding for indirect dispatch: " + index);
		}

		return buffers[index].getId();
	}

	public void destroyBuffers() {
		for (ShaderStorageBuffer buffer : buffers) {
			if (buffer != null) {
				buffer.destroy();
			}
		}
		buffers = null;
		destroyed = true;
	}

	private static class OutOfVideoMemoryError extends RuntimeException {
		public OutOfVideoMemoryError(String s) {
			super(s);
		}
	}
}
