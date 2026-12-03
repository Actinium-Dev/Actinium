package net.coderbot.iris.shaderpack;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.BufferBlendInformation;
import net.coderbot.iris.gl.blending.BufferBlendingSupport;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.StringJoiner;

/** Re-evaluates shaders.properties as {@link #IRIS_ERA_MC_VERSION} and adopts its unconfigured per-buffer blend directives. */
final class IrisEraBufferBlendAdopterImpl implements IrisEraBufferBlendAdopter {
	private final BufferBlendingSupport bufferBlendingSupport;

	IrisEraBufferBlendAdopterImpl(BufferBlendingSupport bufferBlendingSupport) {
		this.bufferBlendingSupport = bufferBlendingSupport;
	}

    private static ObjectArrayList<StringPair> collectPerBufferDirectives(Properties properties) {
        final ObjectArrayList<StringPair> directives = new ObjectArrayList<>();

        properties.forEach((keyObject, valueObject) -> {
            final String key = (String) keyObject;

            if (BufferBlendDirective.isPerBufferKey(key)) {
                directives.add(new StringPair(key, (String) valueObject));
            }
        });

        return directives;
    }

    private static Properties evaluateAsIrisEra(String contents, ShaderPackOptions options, Iterable<StringPair> environmentDefines) {
        final String preprocessed = PropertiesPreprocessor.preprocessSource(contents, options,
            McVersionDefines.withMcVersion(environmentDefines, IRIS_ERA_MC_VERSION));
        final Properties properties = new OrderBackedProperties();

        try {
            properties.load(new StringReader(preprocessed));
        } catch (IOException e) {
            Iris.logger.error("Error loading the MC_VERSION " + IRIS_ERA_MC_VERSION + " evaluation of shaders.properties", e);
            throw new UncheckedIOException(e);
        }

        return properties;
    }

    private static String describeCandidates(ObjectArrayList<StringPair> candidates) {
        final var size = candidates.size();
        final Object[] array = candidates.elements();
        final StringJoiner descriptions = new StringJoiner(", ");
        for (int i = 0; i < size; i++) {
            StringPair candidate = (StringPair) array[i];
            descriptions.add(describe(candidate.getKey(), candidate.getValue()));
        }
        return descriptions.toString();
    }

    private static String describeAdopted(ObjectArrayList<BufferBlendDirective> adopted) {
        final var size = adopted.size();
        final Object[] array = adopted.elements();
        final StringJoiner descriptions = new StringJoiner(", ");
        for (int i = 0; i < size; i++) {
            BufferBlendDirective directive = (BufferBlendDirective) array[i];
            descriptions.add(describe(directive.key(), directive.value()));
        }
        return descriptions.toString();
    }

	@Override
	public List<BufferBlendDirective> adopt(String contents, ShaderPackOptions options, Iterable<StringPair> environmentDefines,
											Map<String, ? extends List<BufferBlendInformation>> configured) {
		final OptionalInt environmentMcVersion = McVersionDefines.mcVersionOf(environmentDefines);

		if (environmentMcVersion.isPresent() && environmentMcVersion.getAsInt() >= IRIS_ERA_MC_VERSION) {
			Iris.logger.debug("Skipping Iris-era buffer blend adoption: environment MC_VERSION {} already evaluates as {} or newer",
				environmentMcVersion.getAsInt(), IRIS_ERA_MC_VERSION);
			return List.of();
		}

		if (!contents.contains(McVersionDefines.MC_VERSION)) {
			Iris.logger.debug("Skipping Iris-era buffer blend adoption: shaders.properties does not reference MC_VERSION");
			return List.of();
		}

        final ObjectArrayList<StringPair> candidates = collectPerBufferDirectives(evaluateAsIrisEra(contents, options, environmentDefines));

		if (candidates.isEmpty()) {
			Iris.logger.debug("Skipping Iris-era buffer blend adoption: the MC_VERSION {} evaluation of shaders.properties has no per-buffer blend directives",
				IRIS_ERA_MC_VERSION);
			return List.of();
		}

		if (!bufferBlendingSupport.isSupported()) {
			Iris.logger.warn("Per-buffer blend directives of the MC_VERSION " + IRIS_ERA_MC_VERSION
				+ " evaluation of shaders.properties ignored - buffer blending requires OpenGL 4.0 or GL_ARB_draw_buffers_blend: "
                + describeCandidates(candidates));
			return List.of();
		}

        final ObjectArrayList<BufferBlendDirective> adopted = new ObjectArrayList<>();

        final var candidatesSize = candidates.size();
        final Object[] candidatesArray = candidates.elements();
        for (int candidateIndex = 0; candidateIndex < candidatesSize; candidateIndex++) {
            StringPair candidate = (StringPair) candidatesArray[candidateIndex];
			final BufferBlendDirective directive = BufferBlendDirective.parse(candidate.getKey(), candidate.getValue());

			if (isConfigured(configured, directive)) {
				Iris.logger.debug("Not adopting {}: the environment evaluation already configures {} buffer {}",
					describe(directive.key(), directive.value()), directive.program(), directive.index());
				continue;
			}

			adopted.add(directive);
		}

		if (!adopted.isEmpty()) {
			Iris.logger.info("Adopted {} per-buffer blend directive(s) that shaders.properties only enables for newer Minecraft versions"
					+ " (evaluated as MC_VERSION {}, environment MC_VERSION {}): {}",
				adopted.size(), IRIS_ERA_MC_VERSION,
				environmentMcVersion.isPresent() ? Integer.toString(environmentMcVersion.getAsInt()) : "undefined",
                describeAdopted(adopted));
		}

		return adopted;
	}

	private static boolean isConfigured(Map<String, ? extends List<BufferBlendInformation>> configured, BufferBlendDirective directive) {
		final List<BufferBlendInformation> programOverrides = configured.get(directive.program());

		if (programOverrides == null) {
			return false;
		}

		for (BufferBlendInformation override : programOverrides) {
			if (override.getIndex() == directive.index()) {
				return true;
			}
		}

		return false;
	}

	private static String describe(String key, String value) {
		return key + "=" + value;
	}
}
