package net.coderbot.iris.gl.uniform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.function.Supplier;

public class MatrixUniform extends Uniform {
	private final FloatBuffer buffer = BufferUtils.createFloatBuffer(16);
	private final Matrix4f cachedValue = new Matrix4f();
	private final Supplier<Matrix4fc> value;

	MatrixUniform(int location, Supplier<Matrix4fc> value) {
		super(location);

		this.value = value;
	}

	@Override
	protected void updateValue() {
		Matrix4fc newValue = value.get();
		if (newValue == null) {
			throw new RuntimeException("MatrixUniform value is null");
		}
		if (!isInitialized() || !newValue.equals(cachedValue)) {
			cachedValue.set(newValue).get(buffer);
			buffer.rewind();
			RenderSystem.uniformMatrix4fv(location, false, buffer);
		}
	}
}
