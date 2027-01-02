package com.gtnewhorizons.angelica.glsm;

import org.antlr.v4.runtime.BailErrorStrategy;
import org.antlr.v4.runtime.BufferedTokenStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.DefaultErrorStrategy;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.WritableToken;
import org.antlr.v4.runtime.atn.PredictionMode;
import org.antlr.v4.runtime.misc.ParseCancellationException;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.grammar.GLSLPreParser;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GlslTransformUtils {
    private static final String RENAMED_PREFIX = "actinium_renamed_";
    private static final String USER_PREFIX = RENAMED_PREFIX + "user_";
    private static final String LINK_PREFIX = "actinium_glsl_keyword_";
    private static final String ESCAPED_LINK_PREFIX = LINK_PREFIX + "user_";
    private static final String NULL_INITIALIZER = "GL_EXT_null_initializer";

    public static final Map<String, String> TEXTURE_RENAMES = Map.ofEntries(
        Map.entry("texture2D", "texture"),
        Map.entry("texture3D", "texture"),
        Map.entry("texture2DLod", "textureLod"),
        Map.entry("texture3DLod", "textureLod"),
        Map.entry("texture1DLod", "textureLod"),
        Map.entry("textureCubeLod", "textureLod"),
        Map.entry("texture1DArrayLod", "textureLod"),
        Map.entry("texture2DArrayLod", "textureLod"),
        Map.entry("texture2DProj", "textureProj"),
        Map.entry("texture3DProj", "textureProj"),
        Map.entry("texture1DProj", "textureProj"),
        Map.entry("texture2DRectProj", "textureProj"),
        Map.entry("texture2DGrad", "textureGrad"),
        Map.entry("texture2DGradARB", "textureGrad"),
        Map.entry("texture3DGrad", "textureGrad"),
        Map.entry("texelFetch2D", "texelFetch"),
        Map.entry("texelFetch3D", "texelFetch"),
        Map.entry("textureSize2D", "textureSize")
    );

    /**
     * Legacy texture builtins that the grammar lexes as keyword tokens but never accepts in
     * function-call position, so ANTLR silently recovers and the transformer would emit broken
     * GLSL. All of them map to the core {@code texture} builtin and are renamed pre-parse; their
     * Proj/Lod variants parse fine and are handled by {@link #TEXTURE_RENAMES} instead.
     */
    private static final List<ReservedWordRename> PRE_PARSE_TEXTURE_RENAMES = List.of(
        new ReservedWordRename(Pattern.compile("\\btexture1D\\b"), "texture"),
        new ReservedWordRename(Pattern.compile("\\btextureCube\\b"), "texture"),
        new ReservedWordRename(Pattern.compile("\\btexture2DRect\\b"), "texture"),
        new ReservedWordRename(Pattern.compile("\\btexture1DArray\\b"), "texture"),
        new ReservedWordRename(Pattern.compile("\\btexture2DArray\\b"), "texture"),
        new ReservedWordRename(Pattern.compile("\\btextureCubeArray\\b"), "texture")
    );

    private static final Pattern TEXTURE_PATTERN = Pattern.compile("\\btexture\\s*\\(|(\\btexture\\b)");

    private record ReservedWordRename(Pattern pattern, String replacement) {}

    /**
     * GLSL 4.00 added {@code sample} to the keyword list; {@code sampler} follows from the same
     * version on. Below it both are ordinary identifiers, so the names can be written back.
     */
    private static final int RESERVED_FROM_VERSION = 400;

    // A sample qualifier precedes a layout or a declaration, including inside interface blocks.
    private static final String TRIVIA = "(?:\\s++|//[^\\r\\n]*+|/\\*(?s:.*?)\\*/)*+";
    private static final Pattern SAMPLE_DECLARATION = Pattern.compile(TRIVIA
        + "(?:layout\\b|[a-zA-Z_]\\w*+" + TRIVIA + "(?:\\[[^\\]]*+\\]" + TRIVIA + ")*+[a-zA-Z_])");

    private record Identifier(String name, int version, Pattern pattern, String replacement, String linkedName) {
        Identifier(String name, int version) {
            this(name, version, Pattern.compile(name + "(?<=\\b" + name + ")\\b"), RENAMED_PREFIX + name, LINK_PREFIX + name);
        }

        String replace(String source, String target) {
            if (!containsWholeWord(source, name)) return source;
            Matcher word = pattern.matcher(source);
            if (this != SAMPLE) return word.replaceAll(target);
            StringBuilder result = null;
            while (word.find()) {
                if (isSampleQualifier(source, word)) continue;
                if (result == null) result = new StringBuilder(source.length());
                word.appendReplacement(result, target);
            }
            return result == null ? source : word.appendTail(result).toString();
        }
    }

    private static final Identifier SAMPLE = new Identifier("sample", 0);
    private static final Identifier[] RESERVED_WORDS = {
        SAMPLE, new Identifier("new", 0), new Identifier("sampler", RESERVED_FROM_VERSION)
    };
    private static final int ESCAPED_NAMES = 1 << RESERVED_WORDS.length;
    private static final int ALL_WORDS = ESCAPED_NAMES - 1;
    /** An array of structs can have active fields at high indices only. */
    public static final int LIGHT_SOURCE = ESCAPED_NAMES << 1;

    /**
     * Initialises the ANTLR grammar classes during early startup, so their static tables are built
     * before the late tweaker installs its transformer and the first shader transform runs.
     */
    public static void warmupGrammar() {
        final GLSLLexer lexer = new GLSLLexer(CharStreams.fromString(""));
        new GLSLPreParser(new CommonTokenStream(lexer));
        new GLSLParser(new CommonTokenStream(new GLSLLexer(CharStreams.fromString(""))));
    }

    public static void replaceUnusedMultiTexCoords(Transformer transformer, int firstUnit) {
        for (int unit = firstUnit; unit < 8; unit++) {
            final String builtin = "gl_MultiTexCoord" + unit;
            if (transformer.containsCall(builtin)) {
                transformer.replaceExpression(builtin, "vec4(0.0, 0.0, 0.0, 1.0)");
            }
        }
    }

    public static String replaceTexture(String input) {
        Matcher matcher = TEXTURE_PATTERN.matcher(input);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            if (matcher.group(1) != null) {
                matcher.appendReplacement(builder, RENAMED_PREFIX + "texture");
            } else {
                matcher.appendReplacement(builder, Matcher.quoteReplacement(matcher.group(0)));
            }
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    /**
     * Rename legacy texture builtins the parser rejects in call position to the core
     * {@code texture} builtin. Must run after {@link #replaceTexture} so the {@code texture}
     * calls introduced here are not mistaken for texture-as-variable usage.
     */
    public static String renameParseBreakingTextureFunctions(String source) {
        for (var rename : PRE_PARSE_TEXTURE_RENAMES) {
            source = rename.pattern().matcher(source).replaceAll(rename.replacement());
        }
        return source;
    }

    public static boolean hasUserNames(String source) {
        return source.contains(RENAMED_PREFIX);
    }

    public static boolean hasSampleQualifier(String source) {
        return hasSample(source, true);
    }

    private static boolean hasSample(String source, boolean qualifier) {
        if (!containsWholeWord(source, SAMPLE.name)) return false;
        Matcher word = SAMPLE.pattern.matcher(source);
        while (word.find()) {
            if (isSampleQualifier(source, word) == qualifier) return true;
        }
        return false;
    }

    private static boolean isSampleQualifier(String source, Matcher word) {
        if (word.end() == source.length()) return false;
        Matcher declaration = SAMPLE_DECLARATION.matcher(source).region(word.end(), source.length());
        if (!declaration.lookingAt()) return false;
        // A macro ending in a reference to sample cannot borrow a type from the next line.
        int line = source.lastIndexOf('\n', word.start()) + 1;
        while (line < word.start() && Character.isWhitespace(source.charAt(line))) line++;
        return source.charAt(line) != '#' || source.lastIndexOf('\n', declaration.end() - 1) < line;
    }

    /** Escape pack identifiers before the parser introduces its own temporary names. */
    public static String protectUserNames(String source) {
        return source.replace(RENAMED_PREFIX, USER_PREFIX);
    }

    public static String restoreUserNames(String source) {
        return source.replace(USER_PREFIX, RENAMED_PREFIX);
    }

    /** Independently compiled stages must agree on each name even when only one uses the prefix. */
    static String prepareForUpload(String source) {
        return renamedUniform(source, ALL_WORDS);
    }

    static boolean usesLinkPrefix(String name) {
        return name.contains(LINK_PREFIX);
    }

    /** A cached binary has no attached stages. Its key still sees the same original sources. */
    public static int uniformNames(String source) {
        return uploadedUniformNames(source, null);
    }

    static int uploadedUniformNames(String source, String uploaded) {
        boolean lights = uploaded == null
            ? source.contains("gl_LightSource") || source.contains("gl_FrontLightProduct") || source.contains("actinium_LightSource")
            : uploaded.contains("actinium_LightSource");
        int names = lights ? LIGHT_SOURCE : 0;
        if (uploaded != null && !usesLinkPrefix(uploaded)) return names;
        if (usesLinkPrefix(source) && (uploaded == null || uploaded.contains(ESCAPED_LINK_PREFIX))) names |= ESCAPED_NAMES;
        for (int index = 0; index < RESERVED_WORDS.length; index++) {
            Identifier word = RESERVED_WORDS[index];
            if (uploaded != null && !containsWholeWord(uploaded, word.linkedName)) continue;
            if (word == SAMPLE ? hasSample(source, false) : containsWholeWord(source, word.name)) names |= 1 << index;
        }
        return names;
    }

    static String renamedUniform(String name, int aliases) {
        if (aliases == 0) return name;
        name = name.replace(LINK_PREFIX, ESCAPED_LINK_PREFIX);
        for (int index = 0; index < RESERVED_WORDS.length; index++) {
            if ((aliases & (1 << index)) == 0) continue;
            Identifier word = RESERVED_WORDS[index];
            name = word.replace(name, word.linkedName);
        }
        return name;
    }

    /** Restore the names that pack code passes back to location queries. */
    static String declaredUniform(String name, int aliases) {
        if (aliases == 0) return name;
        for (int index = 0; index < RESERVED_WORDS.length; index++) {
            if ((aliases & (1 << index)) == 0) continue;
            Identifier word = RESERVED_WORDS[index];
            name = name.replace(word.linkedName, word.name);
        }
        return name.replace(ESCAPED_LINK_PREFIX, LINK_PREFIX);
    }

    public static String renameReservedWords(String source, int targetVersion) {
        for (Identifier word : RESERVED_WORDS) {
            if (targetVersion >= word.version) source = word.replace(source, word.replacement);
        }
        return source;
    }

    static boolean containsWholeWord(String source, String word) {
        int from = 0;
        while (true) {
            final int match = source.indexOf(word, from);
            if (match < 0) return false;
            final int end = match + word.length();
            if ((match == 0 || !isAsciiWordChar(source.charAt(match - 1))) && (end == source.length() || !isAsciiWordChar(source.charAt(end)))) {
                return true;
            }
            from = match + 1;
        }
    }

    private static boolean isAsciiWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    /**
     * Undo {@link #renameReservedWords} for the identifiers the emitted shader can carry again.
     *
     * <p>A word the target version reserves must keep its renamed form: restoring it makes the
     * shader declare a name its own {@code #version} directive forbids, and the compiler rejects the
     * whole shader. Vanilla's {@code blur.fsh} names a local {@code sample}, which is legal at 330
     * but a keyword from 400 on.
     */
    public static String restoreReservedWords(String source, int targetVersion) {
        return restoreReservedWords(source, targetVersion >= RESERVED_FROM_VERSION);
    }

    /** Iris restores the body before upload. Macro references must match it across GLSL versions. */
    public static String restorePreprocessorNames(String source) {
        return restoreReservedWords(source, false);
    }

    private static String restoreReservedWords(String source, boolean keepKeywords) {
        source = source.replace(RENAMED_PREFIX + "texture", "texture");
        source = source.replace(RENAMED_PREFIX + "new", "new");
        if (!keepKeywords) {
            // "sampler" first: the "sample" rename is a prefix of it.
            source = source.replace(RENAMED_PREFIX + "sampler", "sampler");
            source = source.replace(RENAMED_PREFIX + "sample", "sample");
        }
        return source;
    }

    /** Restore renamed reserved words in place so the tree prints the original identifiers. */
    public static void restoreReservedWordsInTree(ParseTree tree) {
        if (tree instanceof TerminalNode terminal) {
            final Token token = terminal.getSymbol();
            final String text = token.getText();
            if (text != null && text.startsWith(RENAMED_PREFIX) && token instanceof WritableToken writable) {
                final String rest = text.substring(RENAMED_PREFIX.length());
                if (rest.startsWith("texture") || rest.startsWith("sampler")
                    || rest.startsWith("sample") || rest.startsWith("new")) {
                    writable.setText(rest);
                }
            }
            return;
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            restoreReservedWordsInTree(tree.getChild(i));
        }
    }

    public static ShaderParser.ParsedShader parseShader(String source) {
        if (!needsParserTokens(source)) return ShaderParser.parseShader(source);
        final var lexer = new GLSLLexer(CharStreams.fromString(source));
        final var directives = new GLSLPreParser(new BufferedTokenStream(lexer));
        final var pre = directives.translation_unit();
        lexer.reset();
        final var parser = new GLSLParser(parserTokens(lexer));
        return new ShaderParser.ParsedShader(directives, parser, pre, parser.translation_unit());
    }

    public static GLSLParser.Translation_unitContext parseFullQuiet(String source) {
        final var lexer = quietLexer(source);
        final var tokens = needsParserTokens(source) ? parserTokens(lexer) : new CommonTokenStream(lexer);
        return parseQuiet(new GLSLParser(tokens), GLSLParser::translation_unit);
    }

    private static boolean needsParserTokens(String source) {
        return source.contains(NULL_INITIALIZER) || source.contains("itexture") || source.contains("utexture")
            || source.contains("texture1D");
    }

    private static CommonTokenStream parserTokens(GLSLLexer lexer) {
        var tokens = new CommonTokenStream(lexer);
        tokens.fill();
        String extension = null;
        boolean enabled = false;
        int aggregateDepth = 0;
        CommonToken previous = null;
        for (Token token : tokens.getTokens()) {
            if (token.getType() == GLSLLexer.EXTENSION_NAME) {
                extension = token.getText();
            } else if (token.getType() == GLSLLexer.BEHAVIOR) {
                boolean disabled = "disable".equals(token.getText());
                if (NULL_INITIALIZER.equals(extension)) enabled = !disabled;
                else if ("all".equals(extension) && disabled) enabled = false;
            }
            if (token.getChannel() != Token.DEFAULT_CHANNEL) continue;
            // The lexer reserves these names, but only IDENTIFIER parses both a Vulkan type and an OpenGL variable.
            switch (token.getType()) {
                case GLSLLexer.TEXTURE1D, GLSLLexer.ITEXTURE1D, GLSLLexer.UTEXTURE1D,
                     GLSLLexer.ITEXTURE2D, GLSLLexer.UTEXTURE2D, GLSLLexer.ITEXTURE3D, GLSLLexer.UTEXTURE3D ->
                    ((CommonToken) token).setType(GLSLLexer.IDENTIFIER);
            }
            if (!enabled) continue;
            // The grammar requires a nonempty initializer. Preserve {} as one token with its original source range.
            if (token.getType() == GLSLLexer.LEFT_BRACE
                && (aggregateDepth > 0 || previous != null && previous.getType() == GLSLLexer.EQUAL)) {
                aggregateDepth++;
            } else if (token.getType() == GLSLLexer.RIGHT_BRACE && aggregateDepth > 0) {
                aggregateDepth--;
                if (previous.getType() == GLSLLexer.LEFT_BRACE) {
                    previous.setType(GLSLLexer.IDENTIFIER);
                    previous.setText("{}");
                    previous.setStopIndex(token.getStopIndex());
                    ((CommonToken) token).setChannel(Token.HIDDEN_CHANNEL);
                }
            }
            previous = (CommonToken) token;
        }
        return tokens;
    }

    private static <P extends Parser, T> T parseQuiet(P parser, Function<P, T> rule) {
        parser.removeErrorListeners();
        parser.setErrorHandler(new BailErrorStrategy());
        parser.getInterpreter().setPredictionMode(PredictionMode.SLL);
        try {
            return rule.apply(parser);
        } catch (ParseCancellationException e) {
            // Rewinds the token stream, which keeps every token SLL already pulled from the lexer.
            parser.reset();
            parser.setErrorHandler(new DefaultErrorStrategy());
            parser.getInterpreter().setPredictionMode(PredictionMode.LL);
            return rule.apply(parser);
        }
    }

    public static GLSLLexer quietLexer(String source) {
        final GLSLLexer lexer = new GLSLLexer(CharStreams.fromString(source));
        lexer.removeErrorListeners();
        return lexer;
    }

    public static String getFormattedShader(ParseTree tree, String header) {
        final StringBuilder sb = new StringBuilder(header + "\n");
        final String[] tabHolder = {""};
        getFormattedShader(tree, sb, tabHolder, false);
        return sb.toString();
    }

    /**
     * Same as {@link #getFormattedShader} but also rewrites each terminal token's text and source
     * offsets to the emitted position, so a later stage can slice the printed body by the tree's
     * own start/stop indices. Reserved for the SDL GPU stage artifacts.
     */
    public static String getFormattedShaderRebased(ParseTree tree, String header) {
        final StringBuilder sb = new StringBuilder(header + "\n");
        final String[] tabHolder = {""};
        getFormattedShader(tree, sb, tabHolder, true);
        return sb.toString();
    }

    private static void getFormattedShader(ParseTree tree, StringBuilder builder, String[] tabHolder, boolean rebaseOffsets) {
        if (tree instanceof TerminalNode terminal) {
            final String text = terminal.getText();
            if ("<EOF>".equals(text)) {
                return;
            }
            if ("#".equals(text)) {
                builder.append("\n#");
                rebaseAt(terminal, builder.length() - 1, text, rebaseOffsets);
                return;
            }
            builder.append(text);
            if (!"}".equals(text)) {
                rebaseAt(terminal, builder.length() - text.length(), text, rebaseOffsets);
            }
            if ("{".equals(text)) {
                builder.append(" \n\t");
                tabHolder[0] = "\t";
            }
            if ("}".equals(text)) {
                if (builder.length() >= 2) {
                    builder.deleteCharAt(builder.length() - 2);
                }
                rebaseAt(terminal, builder.length() - 1, text, rebaseOffsets);
                tabHolder[0] = "";
                builder.append(" \n");
            } else {
                builder.append(";".equals(text) ? " \n" + tabHolder[0] : " ");
            }
            return;
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            getFormattedShader(tree.getChild(i), builder, tabHolder, rebaseOffsets);
        }
    }

    private static void rebaseAt(TerminalNode terminal, int startIndex, String text, boolean rebaseOffsets) {
        if (!rebaseOffsets) return;
        if (terminal.getSymbol() instanceof CommonToken common) {
            common.setText(text);
            common.setStartIndex(startIndex);
            common.setStopIndex(startIndex + text.length() - 1);
        }
    }
}
