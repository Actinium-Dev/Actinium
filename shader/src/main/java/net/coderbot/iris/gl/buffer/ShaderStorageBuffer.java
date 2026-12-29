package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import net.coderbot.iris.shaderpack.ShaderStorageInitializer;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public class ShaderStorageBuffer {
	protected final int index;
	protected final ShaderStorageInfo info;
	private final Path shaders;
	protected int id;
	private long size;

	public ShaderStorageBuffer(int index, ShaderStorageInfo info) {
		this(index, info, null);
	}

	ShaderStorageBuffer(int index, ShaderStorageInfo info, Path shaders) {
		if (info.initializerPath() != null && shaders == null) {
			throw new IllegalArgumentException("Missing shaders directory for bufferObject." + index);
		}
		this.index = index;
		this.info = info;
		this.shaders = shaders;
		this.size = info.size();
	}

	public final int getIndex() {
		return index;
	}

	public final long getSize() {
		return size;
	}

	protected void destroy() {
		if (id == 0) return;
		RenderSystem.deleteBuffers(id);
		id = 0;
		size = 0;
	}

	public void bind() {
		RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, id);
	}

	/** Cached worlds share indexed slots. A range of the right buffer still needs a full binding. */
	public static void bindForFrame(int index, int buffer) {
		boolean bypass = GLStateManager.shouldBypassCache();
		var state = GLStateManager.ctx();
		if (!bypass && index < state.storageBufferBindings.length
				&& state.storageBufferBindings[index] == buffer && state.storageBufferSizes[index] == 0) {
			GLSMPerfDebug.count(GLSMPerfDebug.Source.SSBO_REUSED);
			return;
		}
		int previous = bypass ? RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : state.boundStorageBuffer;
		RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);
		if (previous != buffer) GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previous);
		GLSMPerfDebug.count(GLSMPerfDebug.Source.SSBO_REBOUND);
	}

	public void resizeIfRelative(int width, int height) {
		if (!info.relative()) return;
		allocate(info.allocationBytes(width, height));
	}

	static void checkBlockSize(int index, long bytes, long limit) {
		if (bytes <= 0 || bytes > limit) {
			throw new IllegalArgumentException("bufferObject." + index + " requests " + bytes
				+ " bytes, device block limit is " + limit + " bytes");
		}
	}

	void allocate(long bytes) {
		final int target = GL43.GL_SHADER_STORAGE_BUFFER;
		checkBlockSize(index, bytes, RENDER_BACKEND.getInteger64(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE));
		ShaderStorageBufferHolder.checkAvailableMemory(bytes, RenderSystem.getVRAM());
		final int replacement = RenderSystem.createBuffers();
		if (replacement == 0) throw new IllegalStateException("Cannot create bufferObject." + index);
		try {
			try (var initializer = info.initializerPath() == null ? null
					: ShaderStorageInitializer.open(shaders, info.initializerPath(), bytes)) {
				GLSMBuffers.glBindBuffer(target, replacement);
				GLDebug.nameObject(GL43.GL_BUFFER, replacement, "SSBO " + index);
				RenderSystem.bufferStorage(target, bytes, initializer == null ? 0 : GL44.GL_DYNAMIC_STORAGE_BIT);
				long actual = RENDER_BACKEND.getBoundBufferSize(target);
				if (actual != bytes) {
					throw new IllegalStateException("bufferObject." + index + " allocated " + actual
						+ " bytes, requested " + bytes);
				}
				RENDER_BACKEND.initializeShaderStorage(bytes, initializer == null ? 0 : initializer.length(),
					initializer == null ? null : initializer.input());
			} catch (IOException e) {
				throw new UncheckedIOException("Cannot initialize bufferObject." + index + " from " + info.initializerPath(), e);
			}
			RenderSystem.bindBufferBase(target, index, replacement);
		} catch (RuntimeException | Error failure) {
			RenderSystem.deleteBuffers(replacement);
			if (id != 0) bind();
			throw failure;
		}
		if (id != 0) RenderSystem.deleteBuffers(id);
		id = replacement;
		size = bytes;
	}

	public int getId() {
		return id;
	}
}
