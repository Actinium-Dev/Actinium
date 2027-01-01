package net.coderbot.iris.gl.buffer;

public record ShaderStorageInfo(long size, boolean relative, float scaleX, float scaleY, String initializerPath) {
	public ShaderStorageInfo {
		if (size <= 0) throw new IllegalArgumentException("SSBO size must be positive");
		if (relative && (!Float.isFinite(scaleX) || !Float.isFinite(scaleY) || scaleX <= 0 || scaleY <= 0)) {
			throw new IllegalArgumentException("Relative SSBO scales must be finite and positive");
		}
	}

	public ShaderStorageInfo(long size, boolean relative, float scaleX, float scaleY) {
		this(size, relative, scaleX, scaleY, null);
	}

	long allocationBytes(int width, int height) {
		if (!relative) return size;
		if (width < 1 || height < 1) {
			throw new IllegalArgumentException("Invalid SSBO dimensions: " + width + "x" + height);
		}
		long pixels = Math.multiplyExact(scaledExtent(width, scaleX), scaledExtent(height, scaleY));
		return Math.multiplyExact(pixels, size);
	}

	private static long scaledExtent(int extent, float scale) {
		float scaled = extent * scale;
		if (scaled >= 0x1p63f) throw new ArithmeticException("Scaled SSBO extent exceeds signed 64-bit range");
		return Math.max(1L, (long) scaled);
	}
}
