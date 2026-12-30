package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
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

    private static final Int2ObjectMap<List<ReservedWordRename>> VERSIONED_RESERVED_WORDS;

    static {
        Int2ObjectMap<List<ReservedWordRename>> renames = new Int2ObjectOpenHashMap<>();
        renames.put(0, List.of(
            new ReservedWordRename(Pattern.compile("sample(?<=\\bsample)\\b"), RENAMED_PREFIX + "sample"),
            new ReservedWordRename(Pattern.compile("new(?<=\\bnew)\\b"), RENAMED_PREFIX + "new")
        ));
        renames.put(400, List.of(
            new ReservedWordRename(Pattern.compile("sampler(?<=\\bsampler)\\b(?!\\d)"), RENAMED_PREFIX + "sampler")
        ));
        VERSIONED_RESERVED_WORDS = Int2ObjectMaps.unmodifiable(renames);
    }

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

    /** A linked program can target a higher GLSL version than the backend minimum. */
    public static String renamedUniform(String name) {
        if (!name.startsWith("sample") && !name.startsWith("new") && name.indexOf('.') < 0) return name;
        return renameReservedWords(name, RESERVED_FROM_VERSION);
    }

    public static String renameReservedWords(String source, int targetVersion) {
        if (!containsWholeWord(source, "sample") && !containsWholeWord(source, "new")
            && (targetVersion < 400 || !containsWholeWord(source, "sampler"))) {
            return source;
        }
        for (var iterator = FastutilIterators.fastIterator(VERSIONED_RESERVED_WORDS); iterator.hasNext(); ) {
            var entry = iterator.next();
            if (targetVersion >= entry.getIntKey()) {
                for (var rename : entry.getValue()) {
                    source = rename.pattern().matcher(source).replaceAll(rename.replacement());
                }
            }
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
        source = source.replace(RENAMED_PREFIX + "texture", "texture");
        source = source.replace(RENAMED_PREFIX + "new", "new");
        if (targetVersion < RESERVED_FROM_VERSION) {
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
        if (!source.contains(NULL_INITIALIZER)) return ShaderParser.parseShader(source);
        final var lexer = new GLSLLexer(CharStreams.fromString(source));
        final var directives = new GLSLPreParser(new BufferedTokenStream(lexer));
        final var pre = directives.translation_unit();
        lexer.reset();
        final var parser = new GLSLParser(initializerTokens(lexer));
        return new ShaderParser.ParsedShader(directives, parser, pre, parser.translation_unit());
    }

    public static GLSLParser.Translation_unitContext parseFullQuiet(String source) {
        final var lexer = quietLexer(source);
        final var tokens = source.contains(NULL_INITIALIZER) ? initializerTokens(lexer) : new CommonTokenStream(lexer);
        return parseQuiet(new GLSLParser(tokens), GLSLParser::translation_unit);
    }

    // The grammar requires nonempty initializer lists. Preserve {} as one expression token with its original source range.
    private static CommonTokenStream initializerTokens(GLSLLexer lexer) {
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
            if (!enabled || token.getChannel() != Token.DEFAULT_CHANNEL) continue;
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
