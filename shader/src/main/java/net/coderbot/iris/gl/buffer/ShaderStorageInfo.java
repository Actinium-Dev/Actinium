package net.coderbot.iris.gl.buffer;

public record ShaderStorageInfo(int size, boolean relative, float scaleX, float scaleY, String initializerPath) {
	public ShaderStorageInfo(int size, boolean relative, float scaleX, float scaleY) {
		this(size, relative, scaleX, scaleY, null);
	}

	long allocationBytes(int width, int height) {
		if (!relative) return size;
		int scaledWidth = (int) (width * scaleX);
		int scaledHeight = (int) (height * scaleY);
		return Math.multiplyExact((long) scaledWidth * scaledHeight, size);
	}
}
