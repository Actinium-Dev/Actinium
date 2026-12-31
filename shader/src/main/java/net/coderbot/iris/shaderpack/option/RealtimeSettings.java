package net.coderbot.iris.shaderpack.option;

import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.NumericValue;
import org.anarres.cpp.StringLexerSource;
import org.anarres.cpp.Token;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Maps pack options to live uniforms while preserving preprocessor decisions. */
public class RealtimeSettings {
	public static final String FILE_NAME = "realtime.properties";
	public static final String UNIFORM_PREFIX = "settingsUniform_";
	public static final String ADJUSTING_UNIFORM = "isChangingRealtimeSetting";
	public static final RealtimeSettings NONE = new RealtimeSettings(Map.of(), Map.of(), null);
	private static final Pattern VOXY_UNIFORMS = Pattern.compile("\"uniforms\"\\s*:\\s*\\[(?=\\s*(\\S))");
	private static final Pattern VOXY_SETTING = Pattern.compile("\\b" + UNIFORM_PREFIX + "(\\w+)");

	private final Map<String, Type> types;
	private final Map<String, String> macros;
	private final Object2DoubleMap<String> values = new Object2DoubleOpenHashMap<>();
	private final MutableOptionValues optionValues;
	private final Map<String, Compared> compared = new HashMap<>();
	private final Set<String> reloadRequired = new HashSet<>();
	private ProfileSet programProfiles;
	private Set<String> disabledPrograms = Set.of();
	private boolean previewing;
	private boolean changed;

	private RealtimeSettings(Map<String, Type> types, Map<String, String> macros, MutableOptionValues optionValues) {
		this.types = types;
		this.macros = macros;
		this.optionValues = optionValues;
	}

	public static String uniformName(String optionName) {
		return UNIFORM_PREFIX + optionName;
	}

	public static RealtimeSettings create(Properties properties, OptionSet optionSet, IncludeGraph graph,
			Map<String, String> propertiesSources, MutableOptionValues optionValues) {
		if (properties.isEmpty()) {
			return NONE;
		}

		DirectiveScan scan = new DirectiveScan(properties.stringPropertyNames());
		graph.getNodes().forEach((path, node) -> scan.read(path.getPathString(), String.join("\n", node.getLines())));
		propertiesSources.forEach(scan::readProperties);

		Map<String, Type> types = new HashMap<>();
		RealtimeSettings settings = new RealtimeSettings(types, scan.macros, optionValues);

		for (String name : properties.stringPropertyNames()) {
			String typeName = properties.getProperty(name);
			Type type = Type.fromName(typeName);
			String problem = type == null ? typeName + " is not a supported type (float, int, bool)" : findProblem(name, type, optionSet, scan);

			if (problem != null) {
				Iris.logger.warn("Treating " + name + " as a normal option instead of a realtime option: " + problem);
				continue;
			}

			types.put(name, type);
			settings.loadValue(name, type);

			if (scan.comparisons.containsKey(name)) {
				settings.compared.put(name, new Compared(scan.comparisons.get(name), (long) settings.values.getDouble(name)));
			}
		}

		return settings;
	}

	@Nullable
	private static String findProblem(String name, Type type, OptionSet optionSet, DirectiveScan scan) {
		MergedStringOption merged = optionSet.getStringOptions().get(name);

		if (merged == null) {
			return "it is not a #define option with a list of allowed values";
		}

		if (merged.getOption().getType() != OptionType.DEFINE) {
			return "const options cannot be changed in realtime";
		}

		for (String allowed : merged.getOption().getAllowedValues()) {
			if (!Double.isFinite(type.parse(scan.macros.getOrDefault(allowed, allowed)))) {
				return allowed + " does not resolve to a valid " + type.glsl();
			}
		}

		if (scan.unsupportedUses.containsKey(name)) {
			return "a load-time property, constant or unsupported condition depends on it at " + scan.unsupportedUses.get(name);
		}

		final Deque<String> pending = new ArrayDeque<>(scan.macroRefs.getOrDefault(name, Set.of()));
		final Set<String> visited = new HashSet<>(pending);

		while (!pending.isEmpty()) {
			final String macro = pending.poll();

			if (scan.conditionUses.containsKey(macro)) {
				return "the load-time macro " + macro + " depends on it at " + scan.conditionUses.get(macro);
			}

			for (String referencing : scan.macroRefs.getOrDefault(macro, Set.of())) {
				if (visited.add(referencing)) {
					pending.add(referencing);
				}
			}
		}

		if (type != Type.INT && scan.comparisons.containsKey(name)) {
			return "it is compared in a preprocessor condition, which only works for int options";
		}

		return null;
	}

	private void loadValue(String name, Type type) {
		// Profiles and hand-edited configs may supply values outside the slider's list.
		String value = optionValues.getStringValueOrDefault(name);
		double parsed = type.parse(macros.getOrDefault(value, value));
		if (!Double.isFinite(parsed)) {
			String defaultValue = option(name).getDefaultValue();
			Iris.logger.warn("Invalid value " + value + " for realtime option " + name + ", using " + defaultValue);
			optionValues.getStringValues().remove(name);
			parsed = type.parse(macros.getOrDefault(defaultValue, defaultValue));
		}
		values.put(name, parsed);
	}

	private StringOption option(String name) {
		return optionValues.getOptionSet().getStringOptions().get(name).getOption();
	}

	public boolean isEmpty() {
		return types.isEmpty();
	}

	public boolean isRealtime(String name) {
		return types.containsKey(name);
	}

	/** A more specific profile can take precedence over one that disables a program. */
	public void trackProgramProfiles(ProfileSet profiles) {
		if (isEmpty() || !profiles.controlsPrograms()) return;
		programProfiles = profiles;
		disabledPrograms = profiles.disabledProgramsFor(optionValues, null, null);
	}

	/** A linked setup program can depend on a uniform even through a custom expression. */
	public void requireReloadForUniform(String uniformName) {
		if (uniformName == null || !uniformName.startsWith(UNIFORM_PREFIX)) {
			return;
		}

		String name = uniformName.substring(UNIFORM_PREFIX.length());
		if (isRealtime(name)) {
			reloadRequired.add(name);
		}
	}

	public boolean canApplyLive(String name, String value) {
		return Double.isFinite(parseLiveValue(name, value));
	}

	private double parseLiveValue(String name, String value) {
		Type type = name == null ? null : types.get(name);
		if (type == null || value == null || reloadRequired.contains(name) || !option(name).getAllowedValues().contains(value)) {
			return Double.NaN;
		}
		if (programProfiles != null && !disabledPrograms.equals(programProfiles.disabledProgramsFor(optionValues, name, value))) {
			return Double.NaN;
		}

		double parsed = type.parse(macros.getOrDefault(value, value));
		Compared comparison = compared.get(name);
		if (!Double.isFinite(parsed) || (comparison != null && !comparison.sameResults((long) parsed))) {
			return Double.NaN;
		}
		return parsed;
	}

	public boolean set(String name, String value) {
		double parsed = parseLiveValue(name, value);
		if (!Double.isFinite(parsed)) {
			return false;
		}

		double previous = values.put(name, parsed);
		changed |= previous != parsed;
		if (value.equals(option(name).getDefaultValue())) {
			optionValues.getStringValues().remove(name);
		} else {
			optionValues.getStringValues().put(name, value);
		}

		return true;
	}

	// The preprocessor reads the uniform as zero, so the shader adds a delta to the compiled value.
	@Nullable
	public String sourceValue(String name) {
		Compared option = compared.get(name);

		if (option != null) {
			return "(" + option.loaded + " + " + uniformName(name) + ")";
		}

		return isRealtime(name) ? uniformName(name) : null;
	}

	public Properties withSourceValues(Properties settings) {
		if (isEmpty()) {
			return settings;
		}

		final Properties result = new Properties();
		result.putAll(settings);
		types.keySet().forEach(name -> result.setProperty(name, sourceValue(name)));
		if (!disabledPrograms.isEmpty()) result.setProperty("!programs", String.join(" ", disabledPrograms));
		return result;
	}

	public String declarationsFor(Iterable<String> usedIdentifiers) {
		StringBuilder declarations = new StringBuilder();

		for (String identifier : usedIdentifiers) {
			Type type = identifier.startsWith(UNIFORM_PREFIX) ? types.get(identifier.substring(UNIFORM_PREFIX.length())) : null;

			if (type != null) {
				declarations.append("uniform ").append(type.glsl()).append(' ').append(identifier).append(";\n");
			}
		}

		return declarations.toString();
	}

	/** Voxy declares its own uniforms from the JSON list and exposes booleans as integers. */
	@Nullable
	public String forVoxy(String file, @Nullable String source) {
		if (source == null || types.isEmpty()) return source;
		if (file.equals("voxy.json")) {
			String uniforms = types.keySet().stream().sorted().map(name -> '"' + uniformName(name) + '"')
				.collect(Collectors.joining(","));
			return VOXY_UNIFORMS.matcher(source).replaceFirst(list ->
				list.group() + uniforms + (list.group(1).equals("]") ? "" : ","));
		}
		return VOXY_SETTING.matcher(source).replaceAll(use ->
			types.get(use.group(1)) == Type.BOOL ? "(" + use.group() + " != 0)" : use.group());
	}

	public List<String> signature() {
		List<String> signature = new ArrayList<>(types.size());
		types.forEach((name, type) -> signature.add(name + ":" + type.glsl()));
		return signature;
	}

	public void setPreviewing(boolean previewing) {
		this.previewing = previewing;
	}

	public void registerUniforms(UniformHolder holder) {
		holder.uniform1b(UniformUpdateFrequency.CUSTOM, ADJUSTING_UNIFORM, () -> {
			boolean adjusting = previewing || changed;
			changed = false;
			return adjusting;
		});
		types.forEach((name, type) -> {
			String uniform = uniformName(name);
			int offset = compared.containsKey(name) ? (int) compared.get(name).loaded : 0;

			switch (type) {
				case FLOAT -> holder.uniform1f(UniformUpdateFrequency.CUSTOM, uniform, () -> values.getDouble(name));
				case INT -> holder.uniform1i(UniformUpdateFrequency.CUSTOM, uniform, () -> (int) values.getDouble(name) - offset);
				case BOOL -> holder.uniform1b(UniformUpdateFrequency.CUSTOM, uniform, () -> values.getDouble(name) != 0);
			}
		});
	}

	private record Comparison(int operator, long number) {
		private boolean test(long value) {
			return switch (operator) {
				case Token.EQ -> value == number;
				case Token.NE -> value != number;
				case Token.LE -> value <= number;
				case Token.GE -> value >= number;
				case '<' -> value < number;
				default -> value > number;
			};
		}
	}

	private record Compared(Set<Comparison> comparisons, long loaded) {
		private boolean sameResults(long value) {
			return comparisons.stream().allMatch(comparison -> comparison.test(value) == comparison.test(loaded));
		}
	}

	private enum Type {
		FLOAT,
		INT,
		BOOL;

		@Nullable
		private static Type fromName(String name) {
			try {
				return valueOf(name.trim().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException e) {
				return null;
			}
		}

		private String glsl() {
			return name().toLowerCase(Locale.ROOT);
		}

		private double parse(String value) {
			try {
				return switch (this) {
					case FLOAT -> Float.parseFloat(value);
					case INT -> Integer.parseInt(value);
					case BOOL -> value.equals("true") ? 1 : value.equals("false") ? 0 : Double.NaN;
				};
			} catch (NumberFormatException e) {
				return Double.NaN;
			}
		}
	}

	private static class DirectiveScan {
		private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z_0-9]*");
		private static final Pattern EXPRESSION_OR_MENU = Pattern.compile("(?:uniform\\.|variable\\.|profile2?\\.|screen(?:\\.|\\s|=|:)|sliders(?:\\s|=|:))");
		private static final Set<Integer> OPERATORS = Set.of(Token.EQ, Token.NE, Token.LE, Token.GE, (int) '<', (int) '>');
		private static final Set<Integer> SEPARATORS = Set.of(-1, Token.LAND, Token.LOR, (int) '(', (int) ')');
		private final Map<String, String> macros = new HashMap<>();
		private final Map<String, Set<Comparison>> comparisons = new HashMap<>();
		private final Map<String, String> unsupportedUses = new HashMap<>();
		private final Map<String, String> conditionUses = new HashMap<>();
		private final Map<String, Set<String>> macroRefs = new HashMap<>();
		private final Set<String> tracked;

		private DirectiveScan(Set<String> tracked) {
			this.tracked = tracked;
		}

		private void readProperties(String file, String source) {
			read(file, PropertiesPreprocessor.directiveLines(source));
			// Render state, program enablement and ID maps are evaluated once when the pack loads.
			boolean skipContinuation = false;
			var lines = source.lines().iterator();
			while (lines.hasNext()) {
				String line = lines.next().trim();
				if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue;
				if (skipContinuation || (file.equals("shaders.properties") && EXPRESSION_OR_MENU.matcher(line).lookingAt())) {
					skipContinuation = line.endsWith("\\");
					continue;
				}
				var identifiers = IDENTIFIER.matcher(line);
				while (identifiers.find()) {
					String name = identifiers.group();
					conditionUses.putIfAbsent(name, file);
					if (tracked.contains(name)) unsupportedUses.putIfAbsent(name, file);
				}
			}
		}

		private void read(String file, String source) {
			List<Token> directive = null;
			boolean constant = false;

			try (StringLexerSource lexer = new StringLexerSource(source + "\n", true)) {
				for (Token token = lexer.token(); token.getType() != Token.EOF; token = lexer.token()) {
					int type = token.getType();

					if (type == Token.NL) {
						if (directive != null) {
							handle(file, directive);
						}

						directive = null;
					} else if (type == Token.HASH && directive == null) {
						directive = new ArrayList<>();
					} else if (directive != null && !isBlank(type)) {
						directive.add(token);
					} else if (directive == null && type == Token.IDENTIFIER) {
						String name = token.getText();
						if (name.equals("const")) {
							constant = true;
						} else if (constant) {
							conditionUses.putIfAbsent(name, file);
							if (tracked.contains(name)) unsupportedUses.putIfAbsent(name, file);
						}
					} else if (type == ';' || type == '{' || type == '}') {
						constant = false;
					}
				}
			} catch (IOException | LexerException e) {
				Iris.logger.warn("Could not check realtime option conditions in " + file, e);
				tracked.forEach(name -> unsupportedUses.putIfAbsent(name, file));
			}
		}

		private static boolean isBlank(int tokenType) {
			return tokenType == Token.WHITESPACE || tokenType == Token.CCOMMENT || tokenType == Token.CPPCOMMENT;
		}

		private void handle(String file, List<Token> directive) {
			if (directive.isEmpty()) {
				return;
			}

			String name = directive.getFirst().getText();
			List<Token> arguments = directive.subList(1, directive.size());

			if (name.equals("define")) {
				addMacro(arguments);
			} else if (name.equals("if") || name.equals("elif")) {
				for (int i = 0; i < arguments.size(); i++) {
					Token token = arguments.get(i);

					if (token.getType() == Token.IDENTIFIER) {
						conditionUses.putIfAbsent(token.getText(), file + ":" + token.getLine());

						if (tracked.contains(token.getText())) {
							addUse(file, arguments, i);
						}
					}
				}
			}
		}

		private void addMacro(List<Token> arguments) {
			if (arguments.size() < 2 || arguments.getFirst().getType() != Token.IDENTIFIER) {
				return;
			}

			StringBuilder value = new StringBuilder();

			for (Token token : arguments.subList(1, arguments.size())) {
				value.append(token.getText());

				if (token.getType() == Token.IDENTIFIER) {
					macroRefs.computeIfAbsent(token.getText(), name -> new HashSet<>()).add(arguments.getFirst().getText());
				}
			}

			macros.putIfAbsent(arguments.getFirst().getText(), value.toString());
		}

		private void addUse(String file, List<Token> condition, int index) {
			Token name = condition.get(index);
			Comparison comparison = comparisonAt(condition, index);

			if (comparison != null) {
				comparisons.computeIfAbsent(name.getText(), key -> new HashSet<>()).add(comparison);
			} else {
				unsupportedUses.putIfAbsent(name.getText(), file + ":" + name.getLine());
			}
		}

		// Only NAME op NUMBER bounded by &&, ||, parentheses or the line ends; any other neighbor could change the result
		@Nullable
		private static Comparison comparisonAt(List<Token> condition, int nameIndex) {
			int operator = typeAt(condition, nameIndex + 1);
			int numberIndex = nameIndex + 2;
			boolean negative = typeAt(condition, numberIndex) == '-';

			if (negative) {
				numberIndex++;
			}

			int before = typeAt(condition, nameIndex - 1);
			int after = typeAt(condition, numberIndex + 1);

			if (!OPERATORS.contains(operator) || typeAt(condition, numberIndex) != Token.NUMBER || !SEPARATORS.contains(before) || !SEPARATORS.contains(after)) {
				return null;
			}

			long number = ((NumericValue) condition.get(numberIndex).getValue()).longValue();

			return new Comparison(operator, negative ? -number : number);
		}

		private static int typeAt(List<Token> tokens, int index) {
			return index < 0 || index >= tokens.size() ? -1 : tokens.get(index).getType();
		}
	}
}
