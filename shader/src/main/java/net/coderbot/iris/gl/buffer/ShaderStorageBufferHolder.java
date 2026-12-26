package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Collections;

public class ShaderStorageBufferHolder {
	private int cachedWidth;
	private int cachedHeight;
	private ShaderStorageBuffer[] buffers;
	private boolean destroyed;

	public ShaderStorageBufferHolder(Int2ObjectArrayMap<ShaderStorageInfo> overrides, Path shaders, int width, int height) {
		destroyed = false;
		cachedWidth = width;
		cachedHeight = height;
		checkBindings(overrides, SamplerLimits.get().getMaxShaderStorageUnits());
		buffers = new ShaderStorageBuffer[Collections.max(overrides.keySet()) + 1];
		try {
			allocateBuffers(overrides, shaders, width, height);
		} catch (RuntimeException e) {
			destroyBuffers();
			throw e;
		} finally {
			GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
		}
	}

	private void allocateBuffers(Int2ObjectArrayMap<ShaderStorageInfo> overrides, Path shaders, int width, int height) {
		overrides.forEach((index, bufferInfo) -> {
			long bytes = bufferInfo.allocationBytes(width, height);
			checkAvailableMemory(bytes, RenderSystem.getVRAM());

			buffers[index] = new ShaderStorageBuffer(index, bufferInfo);
			if (bufferInfo.initializerPath() == null) {
				buffers[index].allocate(bytes);
			} else {
				try {
					buffers[index].allocateFromFile(bytes, shaders);
				} catch (IOException e) {
					throw new UncheckedIOException("Cannot initialize bufferObject." + index + " from " + bufferInfo.initializerPath(), e);
				}
			}
		});
	}

	static void checkAvailableMemory(long requested, long available) {
		if (requested > available) {
			throw new OutOfVideoMemoryError("Shader storage buffer requires " + requested
				+ " bytes, but only " + available + " bytes of video memory are available");
		}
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
		return getBuffer(index).getId();
	}

	public ShaderStorageBuffer getBuffer(int index) {
		if (index < 0 || index >= buffers.length || buffers[index] == null) {
			throw new IllegalArgumentException("Missing SSBO binding for indirect dispatch: " + index);
		}

		return buffers[index];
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
