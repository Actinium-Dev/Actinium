package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerBinding;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import org.lwjgl.opengl.GL13;

import java.util.function.IntSupplier;

public class ProgramSamplers {
	private static ProgramSamplers active;
	private final ImmutableList<SamplerBinding> samplerBindings;
    private ObjectArrayList<GlUniform1iCall> initializer;

    private ProgramSamplers(ImmutableList<SamplerBinding> samplerBindings, ObjectArrayList<GlUniform1iCall> initializer) {
		this.samplerBindings = samplerBindings;
		this.initializer = initializer;
	}

    public static Builder builder(int program, IntSet reservedTextureUnits) {
        return builder(new LinkedUniforms(program), reservedTextureUnits);
    }

    public static Builder builder(LinkedUniforms linked, IntSet reservedTextureUnits) {
        return new Builder(linked, reservedTextureUnits);
    }

    /** A storage-backed buffer can share the atlas unit because its binding uses a separate target. */
    public static int vertexDataTextureUnit() {
        return RenderSystem.bufferTexturesAreStorageBuffers() ? 0 : VertexFetchGenerator.VERTEX_DATA_TEXTURE_UNIT;
    }

    public static Builder terrainBuilder(int program, IntSet reservedTextureUnits) {
        return terrainBuilder(new LinkedUniforms(program), reservedTextureUnits);
    }

    public static Builder terrainBuilder(LinkedUniforms linked, IntSet reservedTextureUnits) {
        String vertexData = VertexFetchGenerator.VERTEX_DATA_SAMPLER;
        if (RenderSystem.getUniformLocation(linked.program(), vertexData) == -1) {
            return builder(linked, reservedTextureUnits);
        }

        var reserved = new IntLinkedOpenHashSet(reservedTextureUnits);
        int vertexDataUnit = vertexDataTextureUnit();
        reserved.add(vertexDataUnit);
        var builder = builder(linked, reserved);
        builder.addExternalSampler(vertexDataUnit, vertexData);
        return builder;
    }

    public static void clearActiveSamplers() {
        if (active != null) {
            active.removeListeners();
        }
    }

    public static CustomTextureSamplerInterceptor customTextureSamplerInterceptor(SamplerHolder samplerHolder, Object2ObjectMap<String, TextureAccess> customTextureIds) {
        return customTextureSamplerInterceptor(samplerHolder, customTextureIds, IntSets.EMPTY_SET);
    }

    public static CustomTextureSamplerInterceptor customTextureSamplerInterceptor(SamplerHolder samplerHolder, Object2ObjectMap<String, TextureAccess> customTextureIds, IntSet flippedAtLeastOnceSnapshot) {
        return new CustomTextureSamplerInterceptor(samplerHolder, customTextureIds, flippedAtLeastOnceSnapshot);
    }

    public void removeListeners() {
        if (active != this) {
            return;
        }
        active = null;

        for (int i = 0; i < samplerBindings.size(); i++) {
            samplerBindings.get(i).removeListener();
        }
    }

	public void update() {
		if (active != null && active != this) {
			active.removeListeners();
		}

		active = this;

		if (initializer != null) {
            final var initializerSize = initializer.size();
            final Object[] initializerArray = initializer.elements();
            for (int callIndex = 0; callIndex < initializerSize; callIndex++) {
                GlUniform1iCall call = (GlUniform1iCall) initializerArray[callIndex];
				RenderSystem.uniform1i(call.getLocation(), call.getValue());
			}

			initializer = null;
		}

		int activeTexture = GLStateManager.getActiveTextureUnitForServerState();
		try {
			for (int i = 0; i < samplerBindings.size(); i++) {
				samplerBindings.get(i).update();
			}
		} finally {
			GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + activeTexture);
		}
	}

	public static final class Builder implements SamplerHolder {
		private final LinkedUniforms linked;
        private final IntSet reservedTextureUnits;
		private final ImmutableList.Builder<SamplerBinding> samplers;
        private final ObjectArrayList<GlUniform1iCall> calls;
		private int remainingUnits;
		private int nextUnit;
		private Runnable bindWorldDefault;

        private Builder(LinkedUniforms linked, IntSet reservedTextureUnits) {
			this.linked = linked;
            this.reservedTextureUnits = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(reservedTextureUnits));
			this.samplers = ImmutableList.builder();
            this.calls = new ObjectArrayList<>();

			int maxTextureUnits = SamplerLimits.get().getMaxTextureUnits();

			for (int unit : reservedTextureUnits) {
				if (unit >= maxTextureUnits) {
					throw new IllegalStateException("Cannot mark texture unit " + unit + " as reserved because that " +
							"texture unit isn't available on this system! Only " + maxTextureUnits +
							" texture units are available.");
				}
			}

			this.remainingUnits = maxTextureUnits - reservedTextureUnits.size();
			this.nextUnit = 0;

			while (reservedTextureUnits.contains(nextUnit)) {
				nextUnit += 1;
			}

		}

		@Override
		public LinkedUniforms getLinkedUniforms() {
			return linked;
		}

		@Override
		public void addExternalSampler(int textureUnit, String... names) {
			if (!reservedTextureUnits.contains(textureUnit)) {
				throw new IllegalArgumentException("Cannot add an externally-managed sampler for texture unit " +
						textureUnit + " since it isn't in the set of reserved texture units.");
			}

			for (String name : names) {
				int location = RenderSystem.getUniformLocation(linked.program(), name);

				if (location == -1) {
					continue;
				}

				calls.add(new GlUniform1iCall(location, textureUnit));
				IrisGlDebug.logSamplerInitialization(linked.program(), "external", name, location, textureUnit);
			}
		}

		@Override
		public boolean hasSampler(String name) {
			return RenderSystem.getUniformLocation(linked.program(), name) != -1;
		}

		@Override
		public boolean addDefaultSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, GlSampler sampler, String... names) {
			if (reservedTextureUnits.contains(0)) {
				// Minecraft keeps unit zero bound to the current draw texture. Explicit bindings take precedence.
				var candidates = linked.sampler2DNames();
				if (candidates.isEmpty()) return false;
				bindWorldDefault = () -> {
					var assigned = new IntLinkedOpenHashSet();
					for (var call : calls) assigned.add(call.getLocation());
					candidates.removeIf(name -> assigned.contains(RenderSystem.getUniformLocation(linked.program(), name)));
					addDynamicSampler(type, texture, notifier, sampler, candidates.toArray(new String[0]));
				};
				return true;
			}
			if (nextUnit != 0) {
				throw new IllegalStateException("Texture unit 0 is already used.");
			}

			return addDynamicSampler(type, texture, sampler, true, notifier, names);
		}

		@Override
		public boolean addDynamicSampler(TextureType type, IntSupplier texture, GlSampler sampler, String... names) {
			return addDynamicSampler(type, texture, sampler, false, null, names);
		}

		@Override
		public boolean addDynamicSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, IntSupplier sampler, String... names) {
			return addDynamicSampler(type, texture, sampler, false, notifier, names);
		}

		private boolean addDynamicSampler(TextureType type, IntSupplier texture, IntSupplier sampler, boolean used, ValueUpdateNotifier notifier, String... names) {
			for (String name : names) {
				int location = RenderSystem.getUniformLocation(linked.program(), name);

				if (location == -1) {
					continue;
				}

				if (remainingUnits <= 0) {
					throw new IllegalStateException("No more available texture units while activating sampler " + name);
				}

				calls.add(new GlUniform1iCall(location, nextUnit));
				IrisGlDebug.logSamplerInitialization(linked.program(), used ? "dynamic-shared" : "dynamic", name, location, nextUnit);

				used = true;
			}

			if (!used) {
				return false;
			}

			samplers.add(new SamplerBinding(type, nextUnit, texture, sampler, notifier));

			remainingUnits -= 1;
			nextUnit += 1;

			while (remainingUnits > 0 && reservedTextureUnits.contains(nextUnit)) {
				nextUnit += 1;
			}

			return true;
		}

		public ProgramSamplers build() {
			if (bindWorldDefault != null) bindWorldDefault.run();
			return new ProgramSamplers(samplers.build(), calls);
		}
	}

	public static final class CustomTextureSamplerInterceptor implements SamplerHolder {
		private final SamplerHolder samplerHolder;
		private final Object2ObjectMap<String, TextureAccess> customTextureIds;
		private final ImmutableSet<String> deactivatedOverrides;

        private CustomTextureSamplerInterceptor(SamplerHolder samplerHolder, Object2ObjectMap<String, TextureAccess> customTextureIds, IntSet flippedAtLeastOnceSnapshot) {
			this.samplerHolder = samplerHolder;
			this.customTextureIds = customTextureIds;

			ImmutableSet.Builder<String> deactivatedOverrides = new ImmutableSet.Builder<>();

			for (int deactivatedOverride : flippedAtLeastOnceSnapshot) {
				deactivatedOverrides.add("colortex" + deactivatedOverride);

				if (deactivatedOverride < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size()) {
					deactivatedOverrides.add(PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(deactivatedOverride));
				}
			}

			this.deactivatedOverrides = deactivatedOverrides.build();
		}

		private TextureAccess getOverride(String... names) {
			for (String name : names) {
				TextureAccess override = customTextureIds.get(name);
				if (override != null && !deactivatedOverrides.contains(name)) {
					return override;
				}
			}

			return null;
		}

		public boolean hasOverride(String... names) {
			return getOverride(names) != null;
		}

		private boolean addOverride(TextureAccess override, boolean defaultSampler, String... names) {
			// A pack texture owns its filtering and is independent of the replaced texture's updates.
			return defaultSampler
				? samplerHolder.addDefaultSampler(override.getType(), override.getTextureId(), null, null, names)
				: samplerHolder.addDynamicSampler(override.getType(), override.getTextureId(), names);
		}

		@Override
		public void addExternalSampler(int textureUnit, String... names) {
			TextureAccess override = getOverride(names);
			IrisGlDebug.logSamplerIntercept(getProgramId(), "external", textureUnit, override != null, names);

			if (override != null) {
				addOverride(override, textureUnit == 0, names);
			} else {
				samplerHolder.addExternalSampler(textureUnit, names);
			}
		}

		@Override
		public boolean hasSampler(String name) {
			return samplerHolder.hasSampler(name);
		}

		@Override
		public boolean addDefaultSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, GlSampler sampler, String... names) {
			TextureAccess override = getOverride(names);
			IrisGlDebug.logSamplerIntercept(getProgramId(), "default", 0, override != null, names);
			if (override != null) return addOverride(override, true, names);
			return samplerHolder.addDefaultSampler(type, texture, notifier, sampler, names);
		}

		@Override
		public boolean addDynamicSampler(TextureType type, IntSupplier texture, GlSampler sampler, String... names) {
			TextureAccess override = getOverride(names);
			IrisGlDebug.logSamplerIntercept(getProgramId(), "dynamic", -1, override != null, names);
			if (override != null) return addOverride(override, false, names);
			return samplerHolder.addDynamicSampler(type, texture, sampler, names);
		}

		@Override
		public boolean addDynamicSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, IntSupplier sampler, String... names) {
			TextureAccess override = getOverride(names);
			IrisGlDebug.logSamplerIntercept(getProgramId(), "dynamic-notified", -1, override != null, names);
			if (override != null) return addOverride(override, false, names);
			return samplerHolder.addDynamicSampler(type, texture, notifier, sampler, names);
		}

		@Override
		public LinkedUniforms getLinkedUniforms() {
			return samplerHolder.getLinkedUniforms();
		}
	}
}
