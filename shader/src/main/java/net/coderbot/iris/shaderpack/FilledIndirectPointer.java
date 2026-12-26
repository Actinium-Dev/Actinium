package net.coderbot.iris.shaderpack;

import net.coderbot.iris.gl.buffer.ShaderStorageBuffer;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import org.jetbrains.annotations.Nullable;

public record FilledIndirectPointer(ShaderStorageBuffer storage, long offset) {
	public FilledIndirectPointer {
		if (offset < 0 || offset % Integer.BYTES != 0) {
			throw new IllegalArgumentException("Invalid indirect dispatch byte offset: " + offset);
		}
		checkRange(storage, offset);
	}

	private static void checkRange(ShaderStorageBuffer storage, long offset) {
		if (offset > storage.getSize() - 3L * Integer.BYTES) {
			throw new IllegalArgumentException("Indirect dispatch at byte " + offset + " exceeds SSBO " + storage.getIndex()
				+ " (" + storage.getSize() + " bytes)");
		}
	}

	@Nullable
	public static FilledIndirectPointer basedOff(@Nullable ShaderStorageBufferHolder holder, @Nullable IndirectPointer pointer) {
		if (pointer == null) return null;
		if (holder == null) {
			throw new IllegalArgumentException("Missing SSBO binding for indirect dispatch: " + pointer.buffer());
		}
		return new FilledIndirectPointer(holder.getBuffer(pointer.buffer()), pointer.offset());
	}

	// A resolution-dependent SSBO acquires a new GL name when the window is resized.
	public int buffer() {
		checkRange(storage, offset);
		return storage.getId();
	}
}
