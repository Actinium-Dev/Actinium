package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.uniform.DynamicLocationalUniformHolder;
import net.coderbot.iris.gl.uniform.MatrixUniform;
import net.coderbot.iris.gl.uniform.Uniform;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformType;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.coderbot.iris.uniforms.WorldTimeUniforms;
import org.lwjgl.opengl.ARBShaderImageLoadStore;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

public class ProgramUniforms {
	private static ProgramUniforms active;
	private final ImmutableList<Uniform> perTick;
	private final ImmutableList<Uniform> perFrame;
	private final ImmutableList<Uniform> dynamic;

	private ImmutableList<Uniform> once;
	private long lastTick = -1;
	private long lastFrame = -1;

	public ProgramUniforms(ImmutableList<Uniform> once, ImmutableList<Uniform> perTick, ImmutableList<Uniform> perFrame,
							   ImmutableList<Uniform> dynamic) {
		this.once = once;
		this.perTick = perTick;
		this.perFrame = perFrame;
		this.dynamic = dynamic;
	}

	private void updateStage(ImmutableList<Uniform> uniforms) {
		for (int i = 0; i < uniforms.size(); i++) {
			uniforms.get(i).update();
		}
	}

	private static long getCurrentTick() {
		return WorldTimeUniforms.getWorldClock();
	}

	public void update() {
		if (active != null && active != this) {
			active.removeListeners();
		}

		active = this;

		updateStage(dynamic);

		if (once != null) {
			updateStage(once);
		}

		if (!perTick.isEmpty()) {
			final long currentTick = getCurrentTick();
			if (once != null || lastTick != currentTick) {
				updateStage(perTick);
				lastTick = currentTick;
			}
		}

		long currentFrame = SystemTimeUniforms.COUNTER.getFrameId();
		if (lastFrame != currentFrame) {
			updateStage(perFrame);
			lastFrame = currentFrame;
		}
		once = null;
	}

	public void removeListeners() {
		if (active != this) {
			return;
		}
		active = null;

		for (int i = 0; i < dynamic.size(); i++) {
			dynamic.get(i).removeListener();
		}
	}

	public static void clearActiveUniforms() {
		if (active != null) {
			active.removeListeners();
		}
	}

	public static void refreshActiveUniforms() {
		if (active != null) {
			active.updateMatrixUniforms(active.perFrame);
		}
	}

	private void updateMatrixUniforms(ImmutableList<Uniform> uniforms) {
		for (Uniform uniform : uniforms) {
            if (uniform instanceof MatrixUniform) {
				uniform.update();
			}
		}
	}

	public static Builder builder(String name, int program) {
		return new Builder(name, program);
	}

	public static class Builder implements DynamicLocationalUniformHolder {
		private final String name;
		private final LinkedUniforms linked;

        private final Int2ObjectMap<String> locations;
        private final Object2ObjectMap<String, Uniform> once;
        private final Object2ObjectMap<String, Uniform> perTick;
        private final Object2ObjectMap<String, Uniform> perFrame;
        private final Object2ObjectMap<String, Uniform> dynamic;
        private final Set<String> checkedNames = new ObjectOpenHashSet<>();
        private Object2IntMap<String> linkedTypes;
        private final Object2ObjectMap<String, UniformType> externalUniformNames;

		protected Builder(String name, int program) {
			this.name = name;
			this.linked = new LinkedUniforms(program);

            locations = new Int2ObjectOpenHashMap<>();
            once = new Object2ObjectOpenHashMap<>();
            perTick = new Object2ObjectOpenHashMap<>();
            perFrame = new Object2ObjectOpenHashMap<>();
            dynamic = new Object2ObjectOpenHashMap<>();
            externalUniformNames = new Object2ObjectOpenHashMap<>();
		}

		@Override
		public Builder addUniform(UniformUpdateFrequency updateFrequency, Uniform uniform) {
			Objects.requireNonNull(uniform);

			switch (updateFrequency) {
				case ONCE:
					once.put(locations.get(uniform.getLocation()), uniform);
					break;
				case PER_TICK:
					perTick.put(locations.get(uniform.getLocation()), uniform);
					break;
				case PER_FRAME:
					perFrame.put(locations.get(uniform.getLocation()), uniform);
					break;
			}

			return this;
		}

		@Override
		public OptionalInt location(String name, UniformType type) {
			var location = checkedLocation(name, type);
			if (location.isPresent()) locations.put(location.getAsInt(), name);
			return location;
		}

		// Initial values must not claim locations needed by the first pass's providers.
		final OptionalInt checkedLocation(String name, UniformType type) {
			int id = RenderSystem.getUniformLocation(linked.program(), name);

			if (id == -1) {
				return OptionalInt.empty();
			}

			if (locations.containsKey(id)) {
				Iris.logger.warn("[{}] Duplicate uniform: {} {}", this.name, type, name);
				return OptionalInt.empty();
			}

			// Custom expressions retain locations and activate their inputs before buildUniforms().
			if (linkedTypes == null) {
				var types = new Object2IntOpenHashMap<String>();
				linked.inspect((active, size, glType) -> types.put(arrayBase(active), glType));
				linkedTypes = types;
			}
			String key = typeKey(name);
			int glType = linkedTypes.getInt(key);
			if (glType == GL11.GL_NONE) {
				key = typeKey(GLSMPrograms.renamedUniform(linked.program(), name));
				glType = linkedTypes.getInt(key);
			}
			if (glType == GL11.GL_NONE) {
				Iris.logger.error("[{}] Missing active uniform type for {} at location {}. Disabling that uniform.", this.name, name, id);
				return OptionalInt.empty();
			}
			checkedNames.add(key);
			if (!accepts(glType, type)) {
				Iris.logger.error("[{}] Wrong uniform type for {}: Iris is providing {} but the program expects {}. Disabling that uniform.",
					this.name, name, type, getTypeName(glType));
				return OptionalInt.empty();
			}
			return OptionalInt.of(id);
		}

		// A subarray such as weights[1] is already the key for weights[1][0].
		private String typeKey(String name) {
			return name.endsWith("]") && !linkedTypes.containsKey(name) ? arrayBase(name) : name;
		}

		// OpenGL reports the first element with [0], while SDL reports the base name.
		private static String arrayBase(String name) {
			return name.endsWith("]") ? name.substring(0, name.lastIndexOf('[')) : name;
		}

		public LinkedUniforms getLinkedUniforms() {
			return linked;
		}

		public ProgramUniforms buildUniforms() {
			linked.finish(this::validate);
			return new ProgramUniforms(ImmutableList.copyOf(once.values()), ImmutableList.copyOf(perTick.values()), ImmutableList.copyOf(perFrame.values()),
					ImmutableList.copyOf(dynamic.values()));
		}

		private void validate(String name, int size, int type) {
			if (!IrisDebugOptions.enableHardcodedCustomUniforms() || name.isEmpty() || name.startsWith("gl_")
					|| isSampler(type) || isImage(type)) return;
			String key = arrayBase(name);
			if (checkedNames.contains(key)) return;
			var external = externalUniformNames.get(key);
			if (external != null) {
				if (!accepts(type, external)) {
					Iris.logger.error("[{}] Wrong uniform type for externally-managed uniform {}: {} is provided but the program expects {}.",
						this.name, name, external, getTypeName(type));
				}
			} else if (size == 1) {
				Iris.logger.warn("[{}] Unsupported uniform: {} {}", this.name, getTypeName(type), name);
			} else {
				Iris.logger.warn("[{}] Unsupported uniform: {} of size {} and type {}", this.name, name, size, getTypeName(type));
			}
		}

		@Override
		public Builder addDynamicUniform(Uniform uniform, ValueUpdateNotifier notifier) {
			Objects.requireNonNull(uniform);
            if(notifier == null){
                Iris.logger.info("notifier is null: " + uniform.getLocation());
            }

			Objects.requireNonNull(notifier);

			dynamic.put(locations.get(uniform.getLocation()), uniform);
			return this;
		}

        @Override
		public UniformHolder externallyManagedUniform(String name, UniformType type) {
			externalUniformNames.put(arrayBase(name), type);

			return this;
		}
	}

	private static String getTypeName(int type) {
        return switch(type) {
            case GL11.GL_FLOAT -> "float";
            case GL11.GL_INT -> "int";
            case GL20.GL_BOOL -> "bool";
            case GL20.GL_BOOL_VEC2 -> "bvec2";
            case GL20.GL_BOOL_VEC3 -> "bvec3";
            case GL20.GL_BOOL_VEC4 -> "bvec4";
            case GL20.GL_FLOAT_MAT4 -> "mat4";
            case GL20.GL_FLOAT_VEC4 -> "vec4";
            case GL20.GL_FLOAT_MAT3 -> "mat3";
            case GL20.GL_FLOAT_VEC3 -> "vec3";
            case GL20.GL_FLOAT_MAT2 -> "mat2";
            case GL20.GL_FLOAT_VEC2 -> "vec2";
            case GL20.GL_INT_VEC2 -> "ivec2";
            case GL20.GL_INT_VEC3 -> "ivec3";
            case GL20.GL_INT_VEC4 -> "ivec4";
            case GL20.GL_SAMPLER_3D -> "sampler3D";
            case GL20.GL_SAMPLER_2D -> "sampler2D";
            case GL30.GL_UNSIGNED_INT_SAMPLER_2D -> "usampler2D";
            case GL30.GL_UNSIGNED_INT_SAMPLER_3D -> "usampler3D";
            case GL20.GL_SAMPLER_1D -> "sampler1D";
            case GL20.GL_SAMPLER_2D_SHADOW -> "sampler2DShadow";
            case GL20.GL_SAMPLER_1D_SHADOW -> "sampler1DShadow";
            case ARBShaderImageLoadStore.GL_IMAGE_2D -> "image2D";
            case ARBShaderImageLoadStore.GL_IMAGE_3D -> "image3D";
            default -> "(unknown:" + type + ")";
        };
	}

	private static boolean accepts(int type, UniformType provided) {
        return switch (type) {
            case GL11.GL_FLOAT -> provided == UniformType.FLOAT;
            case GL11.GL_INT -> provided == UniformType.INT;
            // glUniform accepts integer and floating-point components for boolean destinations.
            case GL20.GL_BOOL -> provided == UniformType.INT || provided == UniformType.FLOAT || provided == UniformType.BOOL;
            case GL20.GL_BOOL_VEC2 -> provided == UniformType.VEC2 || provided == UniformType.VEC2I;
            case GL20.GL_BOOL_VEC3 -> provided == UniformType.VEC3 || provided == UniformType.VEC3I;
            case GL20.GL_BOOL_VEC4 -> provided == UniformType.VEC4 || provided == UniformType.VEC4I;
            case GL20.GL_FLOAT_MAT4 -> provided == UniformType.MAT4;
            case GL20.GL_FLOAT_MAT3 -> provided == UniformType.MAT3;
            case GL20.GL_FLOAT_VEC4 -> provided == UniformType.VEC4;
            case GL20.GL_INT_VEC4 -> provided == UniformType.VEC4I;
            case GL20.GL_FLOAT_VEC3 -> provided == UniformType.VEC3;
            case GL20.GL_INT_VEC3 -> provided == UniformType.VEC3I;
            case GL20.GL_FLOAT_VEC2 -> provided == UniformType.VEC2;
            case GL20.GL_INT_VEC2 -> provided == UniformType.VEC2I;
            default -> provided == UniformType.INT && isSampler(type);
        };
	}

	private static boolean isSampler(int type) {
		return type == GL20.GL_SAMPLER_1D
				|| type == GL20.GL_SAMPLER_2D
				|| type == GL30.GL_UNSIGNED_INT_SAMPLER_2D
				|| type == GL30.GL_UNSIGNED_INT_SAMPLER_3D
				|| type == GL20.GL_SAMPLER_3D
				|| type == GL20.GL_SAMPLER_1D_SHADOW
				|| type == GL20.GL_SAMPLER_2D_SHADOW;
	}

	private static boolean isImage(int type) {
		return type == ARBShaderImageLoadStore.GL_IMAGE_1D
			|| type == ARBShaderImageLoadStore.GL_IMAGE_2D
			|| type == ARBShaderImageLoadStore.GL_UNSIGNED_INT_IMAGE_1D
			|| type == ARBShaderImageLoadStore.GL_UNSIGNED_INT_IMAGE_2D
			|| type == ARBShaderImageLoadStore.GL_UNSIGNED_INT_IMAGE_3D
			|| type == ARBShaderImageLoadStore.GL_INT_IMAGE_1D
			|| type == ARBShaderImageLoadStore.GL_INT_IMAGE_2D
			|| type == ARBShaderImageLoadStore.GL_INT_IMAGE_3D
			|| type == ARBShaderImageLoadStore.GL_IMAGE_3D
			|| type == ARBShaderImageLoadStore.GL_IMAGE_1D_ARRAY
			|| type == ARBShaderImageLoadStore.GL_IMAGE_2D_ARRAY;
	}
}
