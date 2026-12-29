package net.coderbot.iris.vertices;

import java.nio.ByteBuffer;

public class BufferBuilderPolygonView implements IrisQuadView {
    private final int textureOffset;
	private ByteBuffer buffer;
	private int writePointer;
	private int stride = 48;
	private int vertexAmount;

    public BufferBuilderPolygonView() {
        this(16);
    }

    BufferBuilderPolygonView(int textureOffset) {
        this.textureOffset = textureOffset;
    }

	public void setup(ByteBuffer buffer, int writePointer, int stride, int vertexAmount) {
		this.buffer = buffer;
		this.writePointer = writePointer;
		this.stride = stride;
		this.vertexAmount = vertexAmount;
	}

	@Override
	public float x(int index) {
		return buffer.getFloat(writePointer - stride * (vertexAmount - index));
	}

	@Override
	public float y(int index) {
		return buffer.getFloat(writePointer + 4 - stride * (vertexAmount - index));
	}

	@Override
	public float z(int index) {
		return buffer.getFloat(writePointer + 8 - stride * (vertexAmount - index));
	}

	@Override
	public float u(int index) {
        return buffer.getFloat(writePointer + textureOffset - stride * (vertexAmount - index));
	}

	@Override
	public float v(int index) {
        return buffer.getFloat(writePointer + textureOffset + Float.BYTES - stride * (vertexAmount - index));
	}
}
