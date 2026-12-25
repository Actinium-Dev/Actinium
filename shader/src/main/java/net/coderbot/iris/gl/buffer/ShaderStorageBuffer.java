package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.shaderpack.ShaderStorageInitializer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.io.IOException;
import java.nio.file.Path;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public class ShaderStorageBuffer {
	protected final int index;
	protected final ShaderStorageInfo info;
	protected int id;
	private long size;

	public ShaderStorageBuffer(int index, ShaderStorageInfo info) {
		this.id = RenderSystem.createBuffers();
		this.index = index;
		this.info = info;
		this.size = info.size();
	}

	public final int getIndex() {
		return index;
	}

	public final long getSize() {
		return size;
	}

	protected void destroy() {
		RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, 0);
		RenderSystem.deleteBuffers(id);
	}

	public void bind() {
		RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, id);
	}

	public void resizeIfRelative(int width, int height) {
		if (!info.relative()) return;

		RenderSystem.deleteBuffers(id);
		id = GLSMBuffers.glGenBuffers();

		allocate(info.allocationBytes(width, height));
	}

	void allocate(long size) {
		GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, id);
		GLDebug.nameObject(GL43.GL_BUFFER, id, "SSBO " + index);
		RenderSystem.bufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, size, 0);
		RenderSystem.clearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R8, 0, size, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, new int[]{0});
		this.size = size;
		bind();
	}

	void allocateFromFile(long size, Path shaders) throws IOException {
		final int target = GL43.GL_SHADER_STORAGE_BUFFER;
		if (!RENDER_BACKEND.isSDLGPU()) {
			final int limit = RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
			if (size > limit) {
				throw new IOException("Storage requires " + size + " bytes but the device supports " + limit + " bytes per block");
			}
		}
		try (var initializer = ShaderStorageInitializer.open(shaders, info.initializerPath(), size)) {
			GLSMBuffers.glBindBuffer(target, id);
			GLDebug.nameObject(GL43.GL_BUFFER, id, "SSBO " + index);
			RenderSystem.bufferStorage(target, size, GL44.GL_DYNAMIC_STORAGE_BIT);
			if (GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE) != size) {
				throw new IOException("Unable to allocate " + size + " bytes of shader storage");
			}
			RENDER_BACKEND.initializeShaderStorage(size, initializer.length(), initializer.input());
			this.size = size;
			bind();
		}
	}

	public int getId() {
		return id;
	}
}
