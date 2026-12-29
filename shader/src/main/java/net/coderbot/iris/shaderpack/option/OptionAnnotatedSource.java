package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.shaderpack.OptionalBoolean;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.coderbot.iris.shaderpack.parsing.ParsedString;
import net.coderbot.iris.shaderpack.transform.line.LineTransform;
import net.coderbot.iris.util.ReadOnlyIntMaps;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Retains line annotations so option changes can reuse the parsed shader source. */
public final class OptionAnnotatedSource {
	private final ImmutableList<String> lines;

    private final Int2ObjectMap<BooleanOption> booleanOptions;
    private final Int2ObjectMap<StringOption> stringOptions;

    private final Int2ObjectMap<String> diagnostics;

	// OptiFine recognizes boolean options referenced by #ifdef or #ifndef anywhere in the expanded file.
	private final ImmutableMap<String, IntList> booleanDefineReferences;

	private static final ImmutableSet<String> VALID_CONST_OPTION_NAMES;

	static {
		ImmutableSet.Builder<String> names = ImmutableSet.<String>builder().add(
			"shadowMapResolution",
			"shadowDistance",
			"voxelDistance",
			"shadowDistanceRenderMul",
			"entityShadowDistanceMul",
			"shadowIntervalSize",
			"generateShadowMipmap",
			"generateShadowColorMipmap",
			"shadowHardwareFiltering",
			"shadowtex0Mipmap",
			"shadowtexMipmap",
			"shadowtex1Mipmap",
			"shadowtex0Nearest",
			"shadowtexNearest",
			"shadow0MinMagNearest",
			"shadowtex1Nearest",
			"shadow1MinMagNearest",
			"wetnessHalflife",
			"drynessHalflife",
			"eyeBrightnessHalflife",
			"centerDepthHalflife",
			"sunPathRotation",
			"ambientOcclusionLevel",
			"superSamplingLevel",
			"noiseTextureResolution"
		);
		for (int index = 0; index < PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS; index++) {
			names.add("shadowHardwareFiltering" + index);
			for (String prefix : new String[]{"shadowcolor", "shadowColor"}) {
				String buffer = prefix + index;
				names.add(buffer + "Mipmap", buffer + "Nearest", buffer + "MinMagNearest");
			}
		}
		VALID_CONST_OPTION_NAMES = names.build();
	}

	public OptionAnnotatedSource(final String source) {
		this(ImmutableList.copyOf(source.split("\\R")));
	}

	public OptionAnnotatedSource(final ImmutableList<String> lines) {
		this.lines = lines;

		AnnotationsBuilder builder = new AnnotationsBuilder();

		for (int index = 0; index < lines.size(); index++) {
			String line = lines.get(index);
			parseLine(builder, index, line);
		}

        this.booleanOptions = ReadOnlyIntMaps.objectSnapshot(builder.booleanOptions);
        this.stringOptions = ReadOnlyIntMaps.objectSnapshot(builder.stringOptions);
        this.diagnostics = ReadOnlyIntMaps.objectSnapshot(builder.diagnostics);
		this.booleanDefineReferences = ImmutableMap.copyOf(builder.booleanDefineReferences);
	}

	private static void parseLine(AnnotationsBuilder builder, int index, String lineText) {
		if (!lineText.contains("#define")
				&& !lineText.contains("const")
				&& !lineText.contains("#ifdef")
				&& !lineText.contains("#ifndef")) {
			return;
		}

		ParsedString line = new ParsedString(lineText.trim());

		if (line.takeLiteral("#ifdef") || line.takeLiteral("#ifndef")) {
			parseIfdef(builder, index, line);
		} else if (line.takeLiteral("const")) {
			parseConst(builder, index, line);
		} else if (line.currentlyContains("#define")) {
			parseDefineOption(builder, index, line);
		}
	}

	private static void parseIfdef(AnnotationsBuilder builder, int index, ParsedString line) {
		if (!line.takeSomeWhitespace()) {
			return;
		}

		String name = line.takeWord();

		line.takeSomeWhitespace();

		if (name == null || !line.isEnd()) {
			return;
		}

		builder.booleanDefineReferences
				.computeIfAbsent(name, n -> new IntArrayList()).add(index);
	}

	private static void parseConst(AnnotationsBuilder builder, int index, ParsedString line) {
		if (!line.takeSomeWhitespace()) {
			builder.diagnostics.put(index, "Expected whitespace after const and before type declaration");
			return;
		}

		boolean isString;

		if (line.takeLiteral("int") || line.takeLiteral("float")) {
			isString = true;
		} else if (line.takeLiteral("bool")) {
			isString = false;
		} else {
			builder.diagnostics.put(index, "Unexpected type declaration after const. " +
					"Expected int, float, or bool. " +
					"Vector const declarations cannot be configured using shader options.");
			return;
		}

		if (!line.takeSomeWhitespace()) {
			builder.diagnostics.put(index, "Expected whitespace after type declaration.");
			return;
		}

		String name = line.takeWord();

		if (name == null) {
			builder.diagnostics.put(index, "Expected name of option after type declaration, " +
					"but an unexpected character was detected first.");
			return;
		}

		line.takeSomeWhitespace();

		if (!line.takeLiteral("=")) {
			builder.diagnostics.put(index, "Unexpected characters before equals sign in const declaration.");
			return;
		}

		line.takeSomeWhitespace();

		String value = line.takeWordOrNumber();

		if (value == null) {
			builder.diagnostics.put(index, "Unexpected non-whitespace characters after equals sign");
			return;
		}

		line.takeSomeWhitespace();

		if (!line.takeLiteral(";")) {
			builder.diagnostics.put(index, "Value between the equals sign and the semicolon wasn't parsed as a valid word or number.");
			return;
		}

		line.takeSomeWhitespace();

		String comment;

		if (line.takeComments()) {
			comment = line.takeRest().trim();
		} else if (!line.isEnd()) {
			builder.diagnostics.put(index, "Unexpected non-whitespace characters outside of comment after semicolon");
			return;
		} else {
			comment = null;
		}

		if (!isString) {
			boolean booleanValue;

			if ("true".equals(value)) {
				booleanValue = true;
			} else if ("false".equals(value)) {
				booleanValue = false;
			} else {
				builder.diagnostics.put(index, "Expected true or false as the value of a boolean const option, but got "
						+ value + ".");
				return;
			}

			if (!VALID_CONST_OPTION_NAMES.contains(name)) {
				builder.diagnostics.put(index, "This was a valid const boolean option declaration, but " + name +
						" was not recognized as being a name of one of the configurable const options.");
				return;
			}

			builder.booleanOptions.put(index, new BooleanOption(OptionType.CONST, name, comment, booleanValue));
			return;
		}

		if (!VALID_CONST_OPTION_NAMES.contains(name)) {
			builder.diagnostics.put(index, "This was a valid const option declaration, but " + name +
					" was not recognized as being a name of one of the configurable const options.");
			return;
		}

		StringOption option = StringOption.create(OptionType.CONST, name, comment, value);

		if (option != null) {
			builder.stringOptions.put(index, option);
		} else {
			builder.diagnostics.put(index, "Ignoring this const option because it is missing an allowed values list" +
					"in a comment, but is not a boolean const option.");
		}
	}

	private static void parseDefineOption(AnnotationsBuilder builder, int index, ParsedString line) {
		boolean hasLeadingComment = line.takeComments();

		line.takeSomeWhitespace();

		if (!line.takeLiteral("#define")) {
			builder.diagnostics.put(index,
					"This line contains an occurrence of \"#define\" " +
							"but it wasn't in a place we expected, ignoring it.");
			return;
		}

		if (!line.takeSomeWhitespace()) {
			builder.diagnostics.put(index,
					"This line properly starts with a #define statement but doesn't have " +
							"any whitespace characters after the #define.");
			return;
		}

		String name = line.takeWord();

		if (name == null) {
			builder.diagnostics.put(index,
					"Invalid syntax after #define directive. " +
							"No alphanumeric or underscore characters detected.");
			return;
		}

		boolean tookWhitespace = line.takeSomeWhitespace();

		if (line.isEnd()) {
			builder.booleanOptions.put(index, new BooleanOption(OptionType.DEFINE, name, null, !hasLeadingComment));
			return;
		}

		if (line.takeComments()) {
			String comment = line.takeRest().trim();

			builder.booleanOptions.put(index, new BooleanOption(OptionType.DEFINE, name, comment, !hasLeadingComment));
			return;
		} else if (!tookWhitespace) {
			builder.diagnostics.put(index,
					"Invalid syntax after #define directive. Only alphanumeric or underscore " +
							"characters are allowed in option names.");

			return;
		}

		if (hasLeadingComment) {
			builder.diagnostics.put(index,
					"Ignoring potential non-boolean #define option since it has a leading comment. " +
							"Leading comments (//) are only allowed on boolean #define options.");
			return;
		}

		String value = line.takeWordOrNumber();

		if (value == null) {
			builder.diagnostics.put(index, "Ignoring this #define directive because it doesn't appear to be a boolean #define, " +
					"and its potential value wasn't a valid number or a valid word.");
			return;
		}

		tookWhitespace = line.takeSomeWhitespace();

		if (line.isEnd()) {
			builder.diagnostics.put(index, "Ignoring this #define because it doesn't have a comment containing" +
					" a list of allowed values afterwards, but it has a value so is therefore not a boolean.");
			return;
		} else if (!tookWhitespace) {
			if (!line.takeComments()) {
				builder.diagnostics.put(index,
					"Invalid syntax after value #define directive. " +
						"Invalid characters after number or word.");
				return;
			}
		} else if (!line.takeComments()) {
			builder.diagnostics.put(index,
					"Invalid syntax after value #define directive. " +
							"Only comments may come after the value.");
			return;
		}

		String comment = line.takeRest().trim();

		StringOption option = StringOption.create(OptionType.DEFINE, name, comment, value);

		if (option == null) {
			builder.diagnostics.put(index, "Ignoring this #define because it is missing an allowed values list" +
					"in a comment, but is not a boolean define.");
			return;
		}

		builder.stringOptions.put(index, option);
	}

    public Int2ObjectMap<BooleanOption> getBooleanOptions() {
		return booleanOptions;
	}

    public Int2ObjectMap<StringOption> getStringOptions() {
		return stringOptions;
	}

    public Int2ObjectMap<String> getDiagnostics() {
		return diagnostics;
	}

	public ImmutableMap<String, IntList> getBooleanDefineReferences() {
		return booleanDefineReferences;
	}

	public OptionSet getOptionSet(AbsolutePackPath filePath, Set<String> booleanDefineReferences) {
		OptionSet.Builder builder = OptionSet.builder();

        for (var iterator = FastutilIterators.fastIterator(booleanOptions); iterator.hasNext(); ) {
            var entry = iterator.next();
            BooleanOption option = entry.getValue();
			if (option.getType() == OptionType.CONST || booleanDefineReferences.contains(option.getName())) {
                OptionLocation location = new OptionLocation(filePath, entry.getIntKey());
				builder.addBooleanOption(location, option);
			}
        }

        for (var iterator = FastutilIterators.fastIterator(stringOptions); iterator.hasNext(); ) {
            var entry = iterator.next();
            OptionLocation location = new OptionLocation(filePath, entry.getIntKey());
            builder.addStringOption(location, entry.getValue());
        }

		return builder.build();
	}

	public LineTransform asTransform(OptionValues values) {
		return asTransform(values, RealtimeSettings.NONE);
	}

	public LineTransform asTransform(OptionValues values, RealtimeSettings realtime) {
		return (index, line) -> edit(values, realtime, index, line);
	}

	public String apply(OptionValues values) {
		StringBuilder source = new StringBuilder();

		for (int index = 0; index < lines.size(); index++) {
			source.append(edit(values, RealtimeSettings.NONE, index, lines.get(index)));
			source.append('\n');
		}

		return source.toString();
	}

	private String edit(OptionValues values, RealtimeSettings realtime, int index, String existing) {
		BooleanOption booleanOption = booleanOptions.get(index);

		if (booleanOption != null) {
			OptionalBoolean value = values.getBooleanValue(booleanOption.getName());
			if (booleanOption.getType() == OptionType.DEFINE) {
				return setBooleanDefineValue(existing, value, booleanOption.getDefaultValue());
			} else if (booleanOption.getType() == OptionType.CONST) {
				if (value != OptionalBoolean.DEFAULT) {
					return editConst(existing, Boolean.toString(booleanOption.getDefaultValue()), Boolean.toString(value.orElse(booleanOption.getDefaultValue())));
				} else {
					return existing;
				}
			} else {
				throw new AssertionError("Unknown option type " + booleanOption.getType());
			}
		}

		StringOption stringOption = stringOptions.get(index);

		if (stringOption != null) {
			String name = stringOption.getName();
			Optional<String> currentValue = Optional.ofNullable(realtime.sourceValue(name))
					.or(() -> values.getStringValue(name));
			return currentValue.map(value -> {
				if (stringOption.getType() == OptionType.DEFINE) {
					return "#define " + name + " " + value + " // OptionAnnotatedSource: Changed option";
				} else if (stringOption.getType() == OptionType.CONST) {
					return editConst(existing, stringOption.getDefaultValue(), value);
				} else {
					throw new AssertionError("Unknown option type " + stringOption.getType());
				}
			}).orElse(existing);
		}

		return existing;
	}

	private String editConst(String line, String currentValue, String newValue) {
		int equalsIndex = line.indexOf('=');

		if (equalsIndex == -1) {
			throw new IllegalStateException();
		}

		String firstPart = line.substring(0, equalsIndex);
		String secondPart = line.substring(equalsIndex);

		secondPart = secondPart.replaceFirst(Pattern.quote(currentValue), Matcher.quoteReplacement(newValue));

		return firstPart + secondPart;
	}

	private static boolean hasLeadingComment(String line) {
		return line.trim().startsWith("//");
	}

	private static String removeLeadingComment(String line) {
		ParsedString parsed = new ParsedString(line);

		parsed.takeSomeWhitespace();
		parsed.takeComments();

		return parsed.takeRest();
	}

	private static String setBooleanDefineValue(String line, OptionalBoolean newValue, boolean defaultValue) {
		if (hasLeadingComment(line) && newValue.orElse(defaultValue)) {
			return removeLeadingComment(line);
		} else if (!newValue.orElse(defaultValue)) {
			return "//" + line;
		} else {
			return line;
		}
	}

	private static class AnnotationsBuilder {
        private final Int2ObjectMap<BooleanOption> booleanOptions;
        private final Int2ObjectMap<StringOption> stringOptions;
        private final Int2ObjectMap<String> diagnostics;
		private final Map<String, IntList> booleanDefineReferences;

		private AnnotationsBuilder() {
            booleanOptions = new Int2ObjectLinkedOpenHashMap<>();
            stringOptions = new Int2ObjectLinkedOpenHashMap<>();
            diagnostics = new Int2ObjectLinkedOpenHashMap<>();
            booleanDefineReferences = new Object2ObjectOpenHashMap<>();
		}
	}
}
