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
		buffers = new ShaderStorageBuffer[Collections.max(overrides.keySet()) + 1];
		try {
			overrides.forEach((index, bufferInfo) -> {
				if (index > SamplerLimits.get().getMaxShaderStorageUnits()) {
					throw new IllegalStateException("SSBO index " + index + " exceeds device limit "
						+ SamplerLimits.get().getMaxShaderStorageUnits());
				}
				long bytes = bufferInfo.allocationBytes(width, height);
				checkAvailableMemory(bytes, RenderSystem.getVRAM());
				buffers[index] = new ShaderStorageBuffer(index, bufferInfo);
				buffers[index].allocate(bytes);
			});
		} catch (RuntimeException e) {
			destroyBuffers();
			throw e;
		} finally {
			GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
		}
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

	public int getBufferIndex(int index) {
		if (buffers.length < index || buffers[index] == null)
			throw new RuntimeException("Tried to query a buffer for indirect dispatch that doesn't exist!");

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
