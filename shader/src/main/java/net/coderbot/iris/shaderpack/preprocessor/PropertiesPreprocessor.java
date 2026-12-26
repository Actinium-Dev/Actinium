package net.coderbot.iris.shaderpack.preprocessor;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import org.anarres.cpp.Feature;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Preprocessor;
import org.anarres.cpp.PreprocessorCommand;
import org.anarres.cpp.StringLexerSource;
import org.anarres.cpp.Token;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PropertiesPreprocessor {
	private static final String FEATURE_DECLARATION_MARKER = "IRIS_LITERAL_FEATURE_DECLARATION_";
	// A continued property can span physical lines, but CPP still needs to see directive lines.
	private static final Pattern FEATURE_DECLARATION = Pattern.compile(
		"(?m)^iris\\.features\\.(?:required|optional)(?=[ \\t:=]|$)"
			+ "(?:[^\\\\\\n]++|\\\\(?:[^\\n]|\\n(?!#)|(?=\\n#)))*+");
	private static final Pattern FEATURE_PLACEHOLDER = Pattern.compile(
		"(?m)^\"" + FEATURE_DECLARATION_MARKER + "(\\d+)\"$");
	// Derived from ShaderProcessor.glslPreprocessSource, which is derived from GlShader from Canvas, licenced under LGPL
	public static String preprocessSource(String source, ShaderPackOptions shaderPackOptions, Iterable<StringPair> environmentDefines) {
		return preprocessSource(source, shaderPackOptions, environmentDefines, RealtimeSettings.NONE);
	}

	public static String preprocessSource(String source, ShaderPackOptions shaderPackOptions, Iterable<StringPair> environmentDefines,
										  RealtimeSettings realtime) {
		if (source.contains(PropertyCollectingListener.PROPERTY_MARKER) || source.contains("IRIS_PASSTHROUGHBACKSLASH")) {
			throw new RuntimeException("Some shader author is trying to exploit internal Iris implementation details, stop!");
		}

        final ObjectArrayList<String> booleanValues = getBooleanValues(shaderPackOptions);
		final Map<String, String> stringValues = getStringValues(shaderPackOptions);
		if (!realtime.isEmpty()) {
			stringValues.replaceAll((name, value) -> Objects.requireNonNullElse(realtime.sourceValue(name), value));
		}

        final List<StringPair> macros = new ObjectArrayList<>();
        final var booleanValuesSize = booleanValues.size();
        final Object[] booleanValuesArray = booleanValues.elements();
        for (int valueIndex = 0; valueIndex < booleanValuesSize; valueIndex++) {
            String value = (String) booleanValuesArray[valueIndex];
			macros.add(new StringPair(value, ""));
		}
		for (StringPair envDefine : environmentDefines) {
			macros.add(envDefine);
		}
		stringValues.forEach((name, value) -> macros.add(new StringPair(name, value)));

		final ShaderDiskCache.Key cacheKey = PreprocessedSourceCache.key("properties-v3", source, macros);
		final String cached = PreprocessedSourceCache.get(cacheKey);
		if (cached != null) {
			return cached;
		}

		try (Preprocessor pp = new Preprocessor()) {
			// jcpp lexes macro values without a listener, so malformed octal literals throw even on warnings.
            for (int valueIndex = 0; valueIndex < booleanValuesSize; valueIndex++) {
                String value = (String) booleanValuesArray[valueIndex];
				pp.addMacro(value);
			}

			addEnvironmentDefines(pp, environmentDefines);

			stringValues.forEach((name, value) -> {
				try {
					pp.addMacro(name, value);
				} catch (LexerException e) {
					Iris.logger.warn("Skipping string option macro {}={}: {}", name, value, e.getMessage());
				}
			});

			final String preprocessed = process(pp, source);
			PreprocessedSourceCache.put(cacheKey, preprocessed);

			return preprocessed;
		} catch (IOException e) {
			throw new RuntimeException("Unexpected IOException while processing macros", e);
		} catch (LexerException e) {
			throw new RuntimeException("Unexpected LexerException processing macros", e);
		}
	}

	public static String preprocessSource(String source, Iterable<StringPair> environmentDefines) {
		if (source.contains(PropertyCollectingListener.PROPERTY_MARKER)) {
			throw new RuntimeException("Some shader author is trying to exploit internal Iris implementation details, stop!");
		}

		final Preprocessor preprocessor = new Preprocessor();
		addEnvironmentDefines(preprocessor, environmentDefines);
		return process(preprocessor, source);
	}

	private static void addEnvironmentDefines(Preprocessor preprocessor, Iterable<StringPair> environmentDefines) {
		for (StringPair envDefine : environmentDefines) {
			try {
				if (envDefine.getValue().isEmpty()) {
					preprocessor.addMacro(envDefine.getKey());
				} else {
					preprocessor.addMacro(envDefine.getKey(), envDefine.getValue());
				}
			} catch (LexerException e) {
				Iris.logger.warn("Skipping environment define {}={}: {}", envDefine.getKey(), envDefine.getValue(), e.getMessage());
			}
		}
	}

	private static String process(Preprocessor preprocessor, String source) {
		preprocessor.setListener(new PropertiesCommentListener());
		PropertyCollectingListener listener = new PropertyCollectingListener();
		preprocessor.setListener(listener);

		// Keep feature names literal even if a shader option has the same name, such as SSBO.
		// Quoted placeholders still pass through the active #if branch in declaration order.
		if (source.contains(FEATURE_DECLARATION_MARKER)) {
			throw new IllegalArgumentException("Shader properties contain a reserved feature declaration marker");
		}
		final List<String> featureDeclarations = new ObjectArrayList<>();
		source = FEATURE_DECLARATION.matcher(cleanLines(source)).replaceAll(match -> {
			int index = featureDeclarations.size();
			featureDeclarations.add(match.group());
			return "\"" + FEATURE_DECLARATION_MARKER + index + "\"";
		});
		source = source.replace("\\", "IRIS_PASSTHROUGHBACKSLASH");

		preprocessor.addInput(new StringLexerSource(source, true));
		preprocessor.addFeature(Feature.KEEPCOMMENTS);

		final StringBuilder builder = new StringBuilder();

		try {
			for (;;) {
				final Token tok = preprocessor.token();
				if (tok == null) break;
				if (tok.getType() == Token.EOF) break;
				builder.append(tok.getText());
			}
		} catch (final Exception e) {
			Iris.logger.error("Properties pre-processing failed", e);
		}

		final String preprocessed = (listener.collectLines() + builder).replace("IRIS_PASSTHROUGHBACKSLASH", "\\");
		if (featureDeclarations.isEmpty()) return preprocessed;
		return FEATURE_PLACEHOLDER.matcher(preprocessed).replaceAll(match ->
			Matcher.quoteReplacement(featureDeclarations.get(Integer.parseInt(match.group(1)))));
	}

	private static final String[] DIRECTIVE_PREFIXES = Arrays.stream(PreprocessorCommand.values())
		.map(command -> "#" + command.name().replace("PP_", "").toLowerCase(Locale.ROOT))
		.toArray(String[]::new);

	/** Keeps directive line numbers intact for realtime option diagnostics. */
	public static String directiveLines(String source) {
		return cleanLines(source, true);
	}

	/** Normalizes property lines and retains directives accepted by the preprocessor. */
	public static String cleanLines(String source) {
		return cleanLines(source, false);
	}

	private static String cleanLines(String source, boolean directivesOnly) {
		final StringBuilder out = new StringBuilder(source.length());
		int start = 0;
		final int length = source.length();

		while (start < length) {
			int end = start;

			while (end < length && !isLineBreak(source.charAt(end))) {
				end++;
			}

			final String line = source.substring(start, end).trim();

			if (directivesOnly) {
				out.append(isDirective(line) ? line : "").append('\n');
			} else if (!line.isEmpty()) {
				out.append(cleanLine(line)).append('\n');
			}

			// \R matches \r\n as one break, so the \n must not start another empty line.
			if (end < length && source.charAt(end) == '\r' && end + 1 < length && source.charAt(end + 1) == '\n') {
				end++;
			}

			start = end + 1;
		}

		return out.isEmpty() ? "\n" : out.toString();
	}

	private static boolean isLineBreak(char c) {
		return c == '\n' || c == '\r' || c == '\u000B' || c == '\f' || c == '\u0085' || c == '\u2028' || c == '\u2029';
	}

	private static boolean isDirective(String line) {
		if (!line.startsWith("#")) {
			return false;
		}
		for (String prefix : DIRECTIVE_PREFIXES) {
			if (line.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

	private static String cleanLine(String line) {
		if (line.startsWith("#")) {
			return isDirective(line) ? line : "";
		}
		return line.indexOf('#') < 0 ? line : line.replace("#", "");
	}

    private static ObjectArrayList<String> getBooleanValues(ShaderPackOptions shaderPackOptions) {
        ObjectArrayList<String> booleanValues = new ObjectArrayList<>();

		shaderPackOptions.getOptionSet().getBooleanOptions().forEach((string, value) -> {
			boolean trueValue = shaderPackOptions.getOptionValues().getBooleanValueOrDefault(string);

			if (trueValue) {
				booleanValues.add(string);
			}
		});

		return booleanValues;
	}

	private static Map<String, String> getStringValues(ShaderPackOptions shaderPackOptions) {
        Map<String, String> stringValues = new Object2ObjectOpenHashMap<>();

		shaderPackOptions.getOptionSet().getStringOptions().forEach(
				(optionName, value) -> stringValues.put(optionName, shaderPackOptions.getOptionValues().getStringValueOrDefault(optionName)));

		return stringValues;
	}
}
