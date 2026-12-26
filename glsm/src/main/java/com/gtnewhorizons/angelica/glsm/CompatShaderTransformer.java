package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import com.gtnewhorizons.angelica.glsm.debug.capture.ShaderCapture;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * Compat transformation for mod shaders running under core profile.
 *
 * <p>Handles:
 * <ul>
 *   <li>Matrix builtin replacement (gl_ModelViewMatrix, gl_ProjectionMatrix, etc.)</li>
 *   <li>Vertex attribute replacement (gl_Vertex, gl_Color, gl_MultiTexCoord0/1, gl_Normal)</li>
 *   <li>gl_TexCoord[N] varying array → per-index in/out declarations</li>
 *   <li>Texture function renames (texture2D → texture, etc.), including pre-parse renames for
 *   the legacy builtins the grammar rejects in call position (textureCube, texture1D, …)</li>
 *   <li>Fragment output handling (gl_FragColor → layout-qualified out declarations)</li>
 *   <li>Fog builtins (gl_Fog, gl_FogFragCoord)</li>
 *   <li>gl_FrontColor → local variable in vertex shaders</li>
 *   <li>shadow1D/shadow2D family → texture/textureLod/textureProj with vec4 wrapping</li>
 *   <li>Version upgrade to 330 core minimum</li>
 *   <li>Reserved word pre-parse renaming (texture-as-variable, sample, etc.)</li>
 * </ul>
 */
public class CompatShaderTransformer {

    /**
     * Told about every successfully transformed shader so a backend can pre-build its own
     * representation from the already parsed tree.
     */
    public interface PostTransformListener {
        void onTransformed(String source, GLSLParser.Translation_unitContext tree, int headerLength, boolean fragment);
    }

    private static volatile PostTransformListener postTransformListener;

    public static void setPostTransformListener(PostTransformListener listener) {
        postTransformListener = listener;
    }

    private static final Logger LOGGER = LogManager.getLogger(CompatShaderTransformer.class);

    private static final Pattern VERSION_PATTERN = Pattern.compile("#version[ \\t]+(\\d+)(?:[ \\t]+(\\w+))?");

    private static final Pattern GLES_IFDEF_PATTERN = Pattern.compile(
        "^[ \\t]*#[ \\t]*ifdef[ \\t]+GL_ES[ \\t]*(?://.*)?$"
    );
    private static final Pattern ENDIF_PATTERN = Pattern.compile("^[ \\t]*#[ \\t]*endif[ \\t]*(?://.*)?$");
    private static final Pattern PRECISION_DECLARATION_PATTERN = Pattern.compile(
        "^[ \\t]*precision[ \\t]+(?:lowp|mediump|highp)[ \\t]+(?:float|int)[ \\t]*;[ \\t]*(?://.*)?$"
    );
    private static final Pattern MAIN_VOID_PARAMETERS_PATTERN = Pattern.compile(
        "\\bmain[ \\t\\r\\n]*\\([ \\t\\r\\n]*void[ \\t\\r\\n]*\\)"
    );
    private static final Pattern DIRECTIVE_NAME_PATTERN = Pattern.compile("[ \\t]*([A-Za-z]+)");
    private static final Pattern MACRO_NAME_PATTERN = Pattern.compile("[ \\t]*(?:define|undef)[ \\t]+([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern NORMAL_SCALE_TOKEN = Pattern.compile("\\bgl_NormalScale\\b");
    private static final Pattern CONDITIONAL_DIRECTIVE = Pattern.compile("#[ \\t]*if(?:n?def)?\\b");
    private static final Pattern MACRO_OPERAND = Pattern.compile("[ \\t]*([A-Za-z_][A-Za-z0-9_]*)");

    /** Compat builtins that trigger AST transformation. */
    private static final Set<String> COMPAT_BUILTINS = Set.of(
        "gl_ModelView", "gl_Projection", "gl_NormalMatrix", "gl_TextureMatrix",
        "gl_FragColor", "gl_Fog", "gl_FrontColor", "gl_Color",
        "gl_Vertex", "gl_MultiTexCoord", "gl_TexCoord", "gl_Normal", "ftransform",
        "texture2D", "texture3D", "texelFetch2D", "texelFetch3D", "textureSize2D",
        "shadow2D", "texture1D", "textureCube", "shadow1D", "gl_FrontLightModelProduct",
        "gl_LightSource", "gl_FrontMaterial"
    );

    private static final Pattern NEEDS_TRANSFORM_PATTERN = Pattern.compile(
        String.join("|", COMPAT_BUILTINS) + "|\\b(?:attribute|varying)\\b"
    );

    private static final Map<String, String> MATRIX_RENAMES = Map.of(
        "gl_ModelViewMatrix", "actinium_ModelViewMatrix",
        "gl_ModelViewMatrixInverse", "actinium_ModelViewMatrixInverse",
        "gl_ProjectionMatrix", "actinium_ProjectionMatrix",
        "gl_ProjectionMatrixInverse", "actinium_ProjectionMatrixInverse",
        "gl_NormalMatrix", "actinium_NormalMatrix"
    );

    private static final int CACHE_SIZE = 32;
    private record CacheKey(String source, boolean isFragment) {}

    private static final Object2ObjectLinkedOpenHashMap<CacheKey, String> cache = new Object2ObjectLinkedOpenHashMap<>(32, 0.75f);

    public static void clearCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    private static String getCached(CacheKey key) {
        synchronized (cache) {
            return cache.getAndMoveToLast(key);
        }
    }

    private static void putCached(CacheKey key, String value) {
        synchronized (cache) {
            final boolean inserted = !cache.containsKey(key);
            cache.putAndMoveToLast(key, value);
            if (inserted && cache.size() > CACHE_SIZE) cache.removeFirst();
        }
    }

    /** Produces desktop core GLSL before the backend translates it to the target shading language. */
    public static String transform(String source, boolean isFragment) {
        final boolean needsTransform = needsTransformation(source);
        String result;
        if (!needsTransform) {
            result = fixupVersion(source);
        } else {
            try {
                result = resolve(source, isFragment, postTransformListener);
            } catch (Exception e) {
                LOGGER.warn("CompatShaderTransformer: AST transformation failed, falling back to version fixup only", e);
                result = fixupVersion(source);
            }
        }
        dumpShader(source, result, isFragment, needsTransform);
        return result;
    }

    /**
     * Prepare only the CPU translation of a known legacy source. No shader capture, GL calls or
     * backend callbacks belong on a worker. Never cache the fallback for a failed translation.
     */
    public static boolean prewarm(String rawSource, boolean fragment) {
        if (postTransformListener != null) return false;
        String source = GlslTransformUtils.renameReservedWords(rawSource, minGlslVersion());
        if (!needsTransformation(source)) return false;
        resolve(source, fragment, null);
        return true;
    }

    private static String resolve(String source, boolean fragment, PostTransformListener listener) {
        final CacheKey key = new CacheKey(source, fragment);
        final String cached = getCached(key);
        if (cached != null) return cached;

        final ShaderDiskCache.Key dk = ShaderDiskCache.isEnabled() ? diskKey(source, fragment) : null;
        final String disk = dk != null ? ShaderDiskCache.getString(dk) : null;
        if (disk != null) {
            putCached(key, disk);
            return disk;
        }
        final String result = transformInternal(source, fragment, listener);
        putCached(key, result);
        if (dk != null) ShaderDiskCache.putString(dk, result);
        return result;
    }

    private static int minGlslVersion() {
        return RENDER_BACKEND != null ? RENDER_BACKEND.getMinGLSLVersion() : 330;
    }

    static ShaderDiskCache.Key diskKey(String source, boolean isFragment) {
        // Previously evaluated conditionals may have selected the wrong branch, even without a normal scale.
        final String layer;
        if (source.contains("gl_TextureMatrix")) {
            layer = "compat6";
        } else if (source.contains("define") && CONDITIONAL_DIRECTIVE.matcher(source).find()) {
            layer = "compat5";
        } else if (source.contains("gl_NormalScale")) {
            layer = "compat4";
        } else {
            layer = source.contains("gl_Normal") ? "compat3" : "compat2";
        }
        return ShaderDiskCache.key(layer).str(source).b(isFragment).i(minGlslVersion());
    }

    private static boolean needsTransformation(String source) {
        // Shaders already at 330+ core don't need compat transformation
        final Matcher vm = VERSION_PATTERN.matcher(source);
        if (vm.find()) {
            final int version = Integer.parseInt(vm.group(1));
            if (version >= 330 && "core".equals(vm.group(2))) return false;
        }

        return NEEDS_TRANSFORM_PATTERN.matcher(source).find();
    }

    private static String transformInternal(String source, boolean isFragment, PostTransformListener listener) {
        final Matcher versionMatcher = VERSION_PATTERN.matcher(source);
        int declaredVersion = 110;
        if (versionMatcher.find()) {
            declaredVersion = Integer.parseInt(versionMatcher.group(1));
        }

        final int targetVersion = Math.max(declaredVersion, minGlslVersion());

        source = stripGlesPrecisionGuards(source);
        final SeparatedSource separatedSource = separatePreprocessorPreamble(source, targetVersion);
        source = MAIN_VOID_PARAMETERS_PATTERN.matcher(separatedSource.shader()).replaceAll("main()");

        // Pre-parse reserved word renaming — prevents ANTLR parse failures
        source = GlslTransformUtils.replaceTexture(source);
        source = GlslTransformUtils.renameParseBreakingTextureFunctions(source);
        source = GlslTransformUtils.renameReservedWords(source, targetVersion);

        final ShaderParser.ParsedShader parsedShader = ShaderParser.parseShader(source);
        if (parsedShader.preParser().getNumberOfSyntaxErrors() > 0
                || parsedShader.parser().getNumberOfSyntaxErrors() > 0) {
            // ANTLR recovers from syntax errors silently; transforming the recovered tree emits
            // broken GLSL that the driver then rejects. Fail fast so transform() falls back to
            // version fixup instead.
            throw new IllegalStateException("GLSL parse failed (shader: "
                    + parsedShader.parser().getNumberOfSyntaxErrors() + " syntax errors, preprocessor: "
                    + parsedShader.preParser().getNumberOfSyntaxErrors() + ")");
        }
        final Transformer transformer = new Transformer(parsedShader.full());

        final String preamble = separatedSource.preprocessor().trim();
        final String preprocessor = rewriteNormalScaleMacros(preamble);
        injectMatrixUniforms(transformer, !preprocessor.equals(preamble));

        transformFog(transformer, isFragment, source);

        // gl_FrontLightModelProduct.sceneColor → actinium_SceneColor uniform
        if (source.contains("gl_FrontLightModelProduct")) {
            transformer.injectVariable("uniform vec4 actinium_SceneColor;");
            transformer.replaceExpression("gl_FrontLightModelProduct.sceneColor", "actinium_SceneColor");
        }

        // gl_LightSource[i] → struct + uniform array (both via injectFunction to keep struct before uniform)
        if (source.contains("gl_LightSource")) {
            transformer.injectFunction("struct actinium_LightSourceParameters {"
                    + "vec4 ambient;vec4 diffuse;vec4 specular;vec4 position;vec4 halfVector;"
                    + "vec3 spotDirection;float spotExponent;float spotCutoff;float spotCosCutoff;"
                    + "float constantAttenuation;float linearAttenuation;float quadraticAttenuation;"
                    + "};");
            transformer.injectFunction("uniform actinium_LightSourceParameters actinium_LightSource[2];");
            transformer.rename("gl_LightSource", "actinium_LightSource");
        }

        // gl_FrontMaterial → struct + uniform (both via injectFunction to keep struct before uniform)
        if (source.contains("gl_FrontMaterial")) {
            transformer.injectFunction("struct actinium_MaterialParameters {"
                    + "vec4 emission;vec4 ambient;vec4 diffuse;vec4 specular;float shininess;"
                    + "};");
            transformer.injectFunction("uniform actinium_MaterialParameters actinium_FrontMaterial;");
            transformer.rename("gl_FrontMaterial", "actinium_FrontMaterial");
        }

        // gl_FrontColor (vertex) → gl_Color (fragment) varying chain
        // Vertex side is unconditional: fragment may read gl_Color without vertex writing gl_FrontColor.
        // Uses actinium_ prefix to avoid colliding with user-declared varyings (e.g. "v_Color").
        if (!isFragment) {
            transformer.injectVariable("out vec4 actinium_FrontColor;");
            transformer.rename("gl_FrontColor", "actinium_FrontColor");
            transformer.prependMain("actinium_FrontColor = vec4(1.0);");

            // Vertex attributes — replaces removed FFP vertex inputs with explicit in declarations
            transformVertexAttributes(transformer, source);
        } else {
            if (source.contains("gl_Color")) {
                transformer.injectVariable("in vec4 actinium_FrontColor;");
                transformer.rename("gl_Color", "actinium_FrontColor");
            }
        }

        // gl_TexCoord[N] varying array → per-index in/out declarations
        final IntSet texCoordIndices = new IntOpenHashSet();
        transformer.renameArray("gl_TexCoord", "actinium_TexCoord", texCoordIndices);
        for (var iterator = texCoordIndices.iterator(); iterator.hasNext(); ) {
            int i = iterator.nextInt();
            final String qualifier = isFragment ? "in" : "out";
            transformer.injectVariable(qualifier + " vec4 actinium_TexCoord" + i + ";");
        }

        // Fragment output handling + alpha test discard
        if (isFragment) {
            transformFragmentOutputs(transformer);
        }

        // texture-as-variable collision handling
        if (transformer.containsCall("texture") && transformer.hasVariable("texture")) {
            transformer.rename("texture", "gtexture");
        }
        if (transformer.hasVariable("actinium_renamed_texture")) {
            transformer.rename("actinium_renamed_texture", "gtexture");
        }

        transformer.renameFunctionCall(GlslTransformUtils.TEXTURE_RENAMES);

        transformer.renameAndWrapShadow("shadow2D", "texture");
        transformer.renameAndWrapShadow("shadow2DLod", "textureLod");
        transformer.renameAndWrapShadow("shadow1D", "texture");
        transformer.renameAndWrapShadow("shadow1DProj", "textureProj");
        transformer.renameAndWrapShadow("shadow2DProj", "textureProj");
        transformer.renameAndWrapShadow("shadow1DLod", "textureLod");

        final String versionDirective = "#version " + targetVersion + " core\n";
        final String header = versionDirective + (preprocessor.isEmpty() ? "" : "\n" + preprocessor + "\n");
        final StringBuilder result = new StringBuilder();
        final GLSLParser.Translation_unitContext[] treeRef = new GLSLParser.Translation_unitContext[1];
        transformer.mutateTree(tree -> {
            treeRef[0] = tree;
            result.append(GlslTransformUtils.getFormattedShader(tree, header));
        });

        // Restore pre-parse renames, except where the emitted version reserves the original word
        String output = GlslTransformUtils.restoreReservedWords(result.toString(), targetVersion);

        // Core profile: attribute → in, varying → out (vertex) / in (fragment)
        output = fixupQualifiers(output, isFragment);

        if (listener != null && treeRef[0] != null) {
            listener.onTransformed(output, treeRef[0], header.length(), isFragment);
        }

        return output;
    }

    /**
     * Remove OpenGL ES default precision blocks that are invalid and unnecessary in desktop core shaders.
     * Other {@code GL_ES} conditionals are preserved because they can contain declarations with desktop alternatives.
     */
    private static String stripGlesPrecisionGuards(String source) {
        final String[] lines = source.split("\\R", -1);
        final StringBuilder result = new StringBuilder(source.length());

        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            if (GLES_IFDEF_PATTERN.matcher(lines[lineIndex]).matches()) {
                int endIndex = lineIndex + 1;
                boolean foundPrecision = false;
                boolean onlyPrecision = true;

                while (endIndex < lines.length && !ENDIF_PATTERN.matcher(lines[endIndex]).matches()) {
                    final String line = lines[endIndex];
                    if (PRECISION_DECLARATION_PATTERN.matcher(line).matches()) {
                        foundPrecision = true;
                    } else if (!line.isBlank() && !line.stripLeading().startsWith("//")) {
                        onlyPrecision = false;
                    }
                    endIndex++;
                }

                if (foundPrecision && onlyPrecision && endIndex < lines.length) {
                    lineIndex = endIndex;
                    continue;
                }
            }

            result.append(lines[lineIndex]);
            if (lineIndex < lines.length - 1) {
                result.append('\n');
            }
        }

        return result.toString();
    }

    /**
     * Keep a leading directive-only preamble out of the GLSL AST parser. Moving directives after shader tokens, or
     * moving shader tokens out of a conditional block, would change preprocessing semantics and is therefore rejected.
     */
    private static SeparatedSource separatePreprocessorPreamble(String source, int targetVersion) {
        try {
            return separatePreprocessorPreambleStrict(source);
        } catch (IllegalArgumentException e) {
            // Mid-body conditional blocks that select between GLSL token groups (a common pattern in
            // multi-backend mod shaders) are resolvable by evaluating the conditionals up front; every
            // other unsafe layout keeps its original failure.
            if (!e.getMessage().contains("conditional directive controls GLSL tokens")
                    && !e.getMessage().contains("directive appears after GLSL tokens")) {
                throw e;
            }
            return separatePreprocessorWithEvaluatedConditionals(source, targetVersion);
        }
    }

    private static SeparatedSource separatePreprocessorPreambleStrict(String source) {
        final String[] lines = source.split("\\R", -1);
        final StringBuilder shader = new StringBuilder(source.length());
        final StringBuilder preprocessor = new StringBuilder();
        final StringBuilder leadingComments = new StringBuilder();
        boolean continuation = false;
        boolean inBlockComment = false;
        boolean shaderStarted = false;
        boolean macroDirectiveSeen = false;
        int conditionalDepth = 0;

        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            final String line = lines[lineIndex];
            final LineClassification classification = classifyLine(line, inBlockComment);
            inBlockComment = classification.inBlockComment();

            if (continuation) {
                preprocessor.append(line).append('\n');
                continuation = classification.trailingBackslash();
            } else if (classification.directive()) {
                final String directiveName = directiveName(line, classification.directiveOffset());
                if (shaderStarted && !canRelocateLateMacro(
                    line,
                    classification.directiveOffset(),
                    directiveName,
                    shader,
                    macroDirectiveSeen
                )) {
                    throw unsafePreprocessorLayout(lineIndex, "directive appears after GLSL tokens");
                }
                if ("line".equals(directiveName)) {
                    throw unsafePreprocessorLayout(lineIndex, "#line cannot be relocated without changing line semantics");
                }
                if ("version".equals(directiveName)) {
                    if (conditionalDepth != 0) {
                        throw unsafePreprocessorLayout(lineIndex, "#version appears inside a conditional block");
                    }
                } else {
                    preprocessor.append(line).append('\n');
                }

                conditionalDepth = updateConditionalDepth(directiveName, conditionalDepth, lineIndex);
                macroDirectiveSeen |= isMacroDirective(directiveName);
                continuation = classification.trailingBackslash();
            } else {
                if (classification.shaderToken()) {
                    if (conditionalDepth != 0) {
                        throw unsafePreprocessorLayout(lineIndex, "conditional directive controls GLSL tokens");
                    }
                    if (!shaderStarted) {
                        // Comments and blank lines collected before the first token move in front of
                        // the body: the GLSL transformer library fails to place injected declarations
                        // on an AST whose only leading nodes are comments.
                        preprocessor.append(leadingComments);
                        leadingComments.setLength(0);
                    }
                    shaderStarted = true;
                }
                if (shaderStarted) {
                    shader.append(line);
                } else {
                    leadingComments.append(line);
                }
            }

            if (lineIndex < lines.length - 1) {
                if (shaderStarted) {
                    shader.append('\n');
                } else {
                    leadingComments.append('\n');
                }
            }
        }

        if (continuation) {
            throw unsafePreprocessorLayout(lines.length - 1, "unterminated directive continuation");
        }
        if (conditionalDepth != 0) {
            throw unsafePreprocessorLayout(lines.length - 1, "unterminated conditional directive");
        }

        preprocessor.append(leadingComments);

        return new SeparatedSource(shader.toString(), preprocessor.toString());
    }

    private static final class ConditionalState {
        boolean active;
        boolean taken;

        ConditionalState(boolean active, boolean taken) {
            this.active = active;
            this.taken = taken;
        }
    }

    /**
     * Preprocessor separation for shaders whose conditional blocks contain GLSL tokens (e.g. a
     * {@code #if BP_NATIVE_ES / #else / #endif} pair selecting between a GLES and a desktop body).
     * The strict scan rejects those because the AST parser cannot represent the untaken branch, so
     * here the conditionals are evaluated up front against the macros defined so far (plus
     * {@code __VERSION__}) and only the taken branches reach the output. C preprocessing rules
     * apply: undefined identifiers are 0 in {@code #if} expressions and a branch whose expression
     * cannot be evaluated fails the transform (falling back to version fixup, as before).
     */
    private static SeparatedSource separatePreprocessorWithEvaluatedConditionals(String source, int targetVersion) {
        final String[] lines = source.split("\\R", -1);
        final StringBuilder shader = new StringBuilder(source.length());
        final StringBuilder preprocessor = new StringBuilder();
        final StringBuilder leadingComments = new StringBuilder();
        boolean inBlockComment = false;
        boolean shaderStarted = false;
        boolean macroDirectiveSeen = false;
        final ObjectList<ConditionalState> conditionals = new ObjectArrayList<>();
        final Map<String, String> macros = new Object2ObjectOpenHashMap<>();

        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            String line = lines[lineIndex];
            final LineClassification classification = classifyLine(line, inBlockComment);
            inBlockComment = classification.inBlockComment();

            if (classification.trailingBackslash()) {
                if (!classification.directive() || !"define".equals(directiveName(line, classification.directiveOffset()))) {
                    throw unsafePreprocessorLayout(lineIndex, "unsupported continuation outside #define");
                }
                // Splice before evaluating the macro, including definitions in a skipped branch.
                final StringBuilder definition = new StringBuilder();
                LineClassification part = classification;
                while (part.trailingBackslash()) {
                    definition.append(lines[lineIndex], 0, lastNonWhitespace(lines[lineIndex]));
                    if (++lineIndex == lines.length) {
                        throw unsafePreprocessorLayout(lineIndex - 1, "unterminated directive continuation");
                    }
                    part = classifyLine(lines[lineIndex], part.inBlockComment());
                }
                line = definition.append(lines[lineIndex]).toString();
                inBlockComment = part.inBlockComment();
            }

            final boolean live = conditionals.isEmpty() || conditionals.get(conditionals.size() - 1).active;

            if (classification.directive()) {
                final String directiveName = directiveName(line, classification.directiveOffset());
                switch (directiveName) {
                    case "if", "ifdef", "ifndef" -> {
                        if (live) {
                            final boolean active = evaluateConditionalDirective(
                                    line, directiveName, classification.directiveOffset(), macros, targetVersion);
                            conditionals.add(new ConditionalState(active, active));
                        } else {
                            conditionals.add(new ConditionalState(false, true));
                        }
                    }
                    case "elif" -> {
                        final ConditionalState state = requireConditionalState(conditionals, lineIndex);
                        if (state.taken) {
                            state.active = false;
                        } else {
                            state.active = evaluateConditionalDirective(
                                    line, directiveName, classification.directiveOffset(), macros, targetVersion);
                            state.taken = state.active;
                        }
                    }
                    case "else" -> {
                        final ConditionalState state = requireConditionalState(conditionals, lineIndex);
                        state.active = !state.taken;
                        state.taken = true;
                    }
                    case "endif" -> {
                        if (conditionals.isEmpty()) throw new NoSuchElementException();
                        conditionals.remove(conditionals.size() - 1);
                    }
                    case "line" -> throw unsafePreprocessorLayout(
                            lineIndex, "#line cannot be relocated without changing line semantics");
                    case "version" -> {
                        if (!conditionals.isEmpty()) {
                            throw unsafePreprocessorLayout(lineIndex, "#version appears inside a conditional block");
                        }
                        // Emitted by the transformer itself.
                    }
                    case "define", "undef" -> {
                        if (live) {
                            applyMacroDirective(line, classification.directiveOffset(), directiveName, macros);
                            if (shaderStarted && !canRelocateLateMacro(
                                    line, classification.directiveOffset(), directiveName, shader, macroDirectiveSeen)) {
                                throw unsafePreprocessorLayout(lineIndex, "directive appears after GLSL tokens");
                            }
                            preprocessor.append(line).append('\n');
                            macroDirectiveSeen = true;
                        }
                    }
                    default -> {
                        if (live) {
                            if (shaderStarted) {
                                throw unsafePreprocessorLayout(lineIndex, "directive appears after GLSL tokens");
                            }
                            preprocessor.append(line).append('\n');
                        }
                    }
                }
            } else if (live) {
                if (classification.shaderToken() && !shaderStarted) {
                    // Comments and blank lines collected before the first token move in front of
                    // the body: the GLSL transformer library fails to place injected declarations
                    // on an AST whose only leading nodes are comments.
                    preprocessor.append(leadingComments);
                    leadingComments.setLength(0);
                    shaderStarted = true;
                }
                if (shaderStarted) {
                    shader.append(line);
                } else {
                    leadingComments.append(line);
                }
            }
            // Lines of dead branches are dropped entirely.

            if (lineIndex < lines.length - 1) {
                if (shaderStarted) {
                    shader.append('\n');
                } else {
                    leadingComments.append('\n');
                }
            }
        }

        if (!conditionals.isEmpty()) {
            throw unsafePreprocessorLayout(lines.length - 1, "unterminated conditional directive");
        }

        preprocessor.append(leadingComments);

        return new SeparatedSource(shader.toString(), preprocessor.toString());
    }

    private static ConditionalState requireConditionalState(ObjectList<ConditionalState> conditionals, int lineIndex) {
        final ConditionalState state = (conditionals.isEmpty() ? null : conditionals.get(conditionals.size() - 1));
        if (state == null) {
            throw unsafePreprocessorLayout(lineIndex, "conditional branch has no opening directive");
        }
        return state;
    }

    private static boolean evaluateConditionalDirective(
            String line,
            String directiveName,
            int directiveOffset,
            Map<String, String> macros,
            int targetVersion
    ) {
        final String operand = line.substring(directiveOffset + 1).stripLeading().substring(directiveName.length());
        if ("ifdef".equals(directiveName) || "ifndef".equals(directiveName)) {
            final Matcher name = MACRO_OPERAND.matcher(operand);
            if (!name.lookingAt()) {
                throw new IllegalArgumentException("Malformed macro operand in directive: " + line.trim());
            }
            return macros.containsKey(name.group(1)) == "ifdef".equals(directiveName);
        }
        return new GlslConditionalExpression(operand, macros, targetVersion).evaluate() != 0;
    }

    private static void applyMacroDirective(
            String line,
            int directiveOffset,
            String directiveName,
            Map<String, String> macros
    ) {
        final Matcher matcher = MACRO_NAME_PATTERN.matcher(line.substring(directiveOffset + 1));
        if (!matcher.lookingAt()) {
            return;
        }
        if ("undef".equals(directiveName)) {
            macros.remove(matcher.group(1));
            return;
        }
        final String body = line.substring(directiveOffset + 1 + matcher.end());
        // Only an adjacent '(' starts a parameter list. Both kinds are visible to defined().
        final String trimmed = body.trim();
        macros.put(matcher.group(1), body.startsWith("(") || trimmed.isEmpty() ? null : trimmed);
    }

    /**
     * Integer evaluator for the subset of C preprocessor expression syntax mod shaders use:
     * {@code defined(X)}, macro references (recursively expanded, undefined = 0),
     * {@code __VERSION__}, integer literals with suffixes, parentheses, {@code ! - + * / %},
     * {@code + -}, comparisons and {@code && ||}.
     */
    private static final class GlslConditionalExpression {
        private final String source;
        private final Map<String, String> macros;
        private final int targetVersion;
        private int pos;

        GlslConditionalExpression(String source, Map<String, String> macros, int targetVersion) {
            this.source = source;
            this.macros = macros;
            this.targetVersion = targetVersion;
        }

        long evaluate() {
            final long value = parseOr();
            skipWhitespace();
            if (pos != source.length()) {
                throw new IllegalArgumentException("Trailing tokens in #if expression: " + source.substring(pos));
            }
            return value;
        }

        private long parseOr() {
            long value = parseAnd();
            while (true) {
                skipWhitespace();
                if (match("||")) {
                    final long right = parseAnd();
                    value = (value != 0 || right != 0) ? 1 : 0;
                } else {
                    return value;
                }
            }
        }

        private long parseAnd() {
            long value = parseEquality();
            while (true) {
                skipWhitespace();
                if (match("&&")) {
                    final long right = parseEquality();
                    value = (value != 0 && right != 0) ? 1 : 0;
                } else {
                    return value;
                }
            }
        }

        private long parseEquality() {
            long value = parseRelational();
            while (true) {
                skipWhitespace();
                if (match("==")) {
                    value = value == parseRelational() ? 1 : 0;
                } else if (match("!=")) {
                    value = value != parseRelational() ? 1 : 0;
                } else {
                    return value;
                }
            }
        }

        private long parseRelational() {
            long value = parseAdditive();
            while (true) {
                skipWhitespace();
                if (match(">=")) {
                    value = value >= parseAdditive() ? 1 : 0;
                } else if (match("<=")) {
                    value = value <= parseAdditive() ? 1 : 0;
                } else if (match(">")) {
                    value = value > parseAdditive() ? 1 : 0;
                } else if (match("<")) {
                    value = value < parseAdditive() ? 1 : 0;
                } else {
                    return value;
                }
            }
        }

        private long parseAdditive() {
            long value = parseMultiplicative();
            while (true) {
                skipWhitespace();
                if (match("+")) {
                    value += parseMultiplicative();
                } else if (match("-")) {
                    value -= parseMultiplicative();
                } else {
                    return value;
                }
            }
        }

        private long parseMultiplicative() {
            long value = parseUnary();
            while (true) {
                skipWhitespace();
                if (match("*")) {
                    value *= parseUnary();
                } else if (match("/")) {
                    final long divisor = parseUnary();
                    if (divisor == 0) {
                        throw new IllegalArgumentException("Division by zero in #if expression");
                    }
                    value /= divisor;
                } else if (match("%")) {
                    final long divisor = parseUnary();
                    if (divisor == 0) {
                        throw new IllegalArgumentException("Modulo by zero in #if expression");
                    }
                    value %= divisor;
                } else {
                    return value;
                }
            }
        }

        private long parseUnary() {
            skipWhitespace();
            if (match("!")) {
                return parseUnary() == 0 ? 1 : 0;
            }
            if (match("-")) {
                return -parseUnary();
            }
            if (match("+")) {
                return parseUnary();
            }
            return parsePrimary();
        }

        private long parsePrimary() {
            skipWhitespace();
            if (match("(")) {
                final long value = parseOr();
                skipWhitespace();
                if (!match(")")) {
                    throw new IllegalArgumentException("Missing closing parenthesis in #if expression");
                }
                return value;
            }
            if (tryMatch("defined")) {
                skipWhitespace();
                final boolean parenthesized = match("(");
                final String name = parseIdentifier();
                if (name.isEmpty()) {
                    throw new IllegalArgumentException("defined() without identifier in #if expression");
                }
                if (parenthesized) {
                    skipWhitespace();
                    if (!match(")")) {
                        throw new IllegalArgumentException("Missing closing parenthesis after defined(" + name + ")");
                    }
                }
                return macros.containsKey(name) ? 1 : 0;
            }
            // Integer literals before identifiers: parseIdentifier accepts digits, so a literal
            // like 130 would otherwise be treated as an (undefined) macro name and evaluate to 0.
            final String number = parseIntegerLiteral();
            if (number != null) {
                return Long.parseLong(number);
            }
            final String identifier = parseIdentifier();
            if (!identifier.isEmpty()) {
                return expandIdentifier(identifier);
            }
            throw new IllegalArgumentException("Unexpected token in #if expression at: " + source.substring(pos));
        }

        private long expandIdentifier(String name) {
            if ("__VERSION__".equals(name)) {
                return targetVersion;
            }
            final String body = macros.get(name);
            if (body == null) {
                return 0; // C rule: undefined identifiers evaluate to 0 in #if
            }
            if (body.isBlank()) {
                throw new IllegalArgumentException("Value-less macro '" + name + "' used in #if expression");
            }
            final GlslConditionalExpression nested = new GlslConditionalExpression(body, macros, targetVersion);
            return nested.evaluate();
        }

        private String parseIdentifier() {
            final int start = pos;
            while (pos < source.length()
                    && (Character.isLetterOrDigit(source.charAt(pos)) || source.charAt(pos) == '_')) {
                pos++;
            }
            return source.substring(start, pos);
        }

        private String parseIntegerLiteral() {
            final int start = pos;
            while (pos < source.length()
                    && (Character.isLetterOrDigit(source.charAt(pos)) || source.charAt(pos) == '\'')) {
                pos++;
            }
            final String token = source.substring(start, pos);
            if (token.isEmpty() || !Character.isDigit(token.charAt(0))) {
                pos = start;
                return null;
            }
            // Strip optional integer suffixes (1u, 10l, 0x1Full).
            final String digits = token.replaceAll("[uUlL]+$", "").replace("'", "");
            try {
                Long.parseLong(digits, token.startsWith("0x") || token.startsWith("0X") ? 16
                        : token.length() > 1 && token.startsWith("0") ? 8 : 10);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Malformed integer literal '" + token + "' in #if expression");
            }
            return digits;
        }

        private boolean match(String token) {
            if (source.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        private boolean tryMatch(String token) {
            final int start = pos;
            if (match(token)
                    && (pos >= source.length()
                        || !Character.isLetterOrDigit(source.charAt(pos)) && source.charAt(pos) != '_')) {
                return true;
            }
            pos = start;
            return false;
        }

        private void skipWhitespace() {
            while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) {
                pos++;
            }
        }
    }

    private static int updateConditionalDepth(String directiveName, int depth, int lineIndex) {
        if ("if".equals(directiveName) || "ifdef".equals(directiveName) || "ifndef".equals(directiveName)) {
            return depth + 1;
        }
        if ("else".equals(directiveName) || "elif".equals(directiveName)) {
            if (depth == 0) {
                throw unsafePreprocessorLayout(lineIndex, "conditional branch has no opening directive");
            }
            return depth;
        }
        if ("endif".equals(directiveName)) {
            if (depth == 0) {
                throw unsafePreprocessorLayout(lineIndex, "#endif has no opening directive");
            }
            return depth - 1;
        }
        return depth;
    }

    private static String directiveName(String line, int directiveOffset) {
        final Matcher matcher = DIRECTIVE_NAME_PATTERN.matcher(line.substring(directiveOffset + 1));
        return matcher.lookingAt() ? matcher.group(1).toLowerCase(Locale.ROOT) : "";
    }

    private static boolean canRelocateLateMacro(
        String line,
        int directiveOffset,
        String directiveName,
        CharSequence precedingShader,
        boolean macroDirectiveSeen
    ) {
        if (macroDirectiveSeen || !isMacroDirective(directiveName)) {
            return false;
        }

        final Matcher matcher = MACRO_NAME_PATTERN.matcher(line.substring(directiveOffset + 1));
        if (!matcher.lookingAt()) {
            return false;
        }

        final Pattern previousUse = Pattern.compile("\\b" + Pattern.quote(matcher.group(1)) + "\\b");
        return !previousUse.matcher(precedingShader).find();
    }

    private static boolean isMacroDirective(String directiveName) {
        return "define".equals(directiveName) || "undef".equals(directiveName);
    }

    private static IllegalArgumentException unsafePreprocessorLayout(int lineIndex, String reason) {
        return new IllegalArgumentException("Unsafe shader preprocessor layout at line " + (lineIndex + 1) + ": " + reason);
    }

    private static LineClassification classifyLine(String line, boolean startsInBlockComment) {
        boolean inBlockComment = startsInBlockComment;
        boolean inString = false;
        char quote = 0;
        boolean escaped = false;
        int directiveOffset = -1;
        int lastOutsideComment = -1;
        boolean shaderToken = false;

        for (int index = 0; index < line.length(); index++) {
            final char current = line.charAt(index);
            final char next = index + 1 < line.length() ? line.charAt(index + 1) : 0;

            if (inBlockComment) {
                if (current == '*' && next == '/') {
                    inBlockComment = false;
                    index++;
                }
                continue;
            }
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    inString = false;
                }
                continue;
            }
            if (current == '/' && next == '/') {
                break;
            }
            if (current == '/' && next == '*') {
                inBlockComment = true;
                index++;
                continue;
            }
            if (current == '\"' || current == '\'') {
                inString = true;
                quote = current;
                continue;
            }
            if (!Character.isWhitespace(current)) {
                lastOutsideComment = index;
                if (directiveOffset < 0 && !shaderToken) {
                    if (current == '#') {
                        directiveOffset = index;
                    } else {
                        shaderToken = true;
                    }
                }
            }
        }

        final int lastNonWhitespace = lastNonWhitespace(line);
        final boolean trailingBackslash = lastNonWhitespace >= 0
            && lastNonWhitespace == lastOutsideComment
            && line.charAt(lastNonWhitespace) == '\\';
        return new LineClassification(directiveOffset >= 0, shaderToken, inBlockComment, trailingBackslash, directiveOffset);
    }

    private static int lastNonWhitespace(String line) {
        for (int index = line.length() - 1; index >= 0; index--) {
            if (!Character.isWhitespace(line.charAt(index))) {
                return index;
            }
        }
        return -1;
    }

    private record SeparatedSource(String shader, String preprocessor) {}

    private record LineClassification(
        boolean directive,
        boolean shaderToken,
        boolean inBlockComment,
        boolean trailingBackslash,
        int directiveOffset
    ) {}

    /** The parser never sees the replacement lists kept in the preamble. */
    private static String rewriteNormalScaleMacros(String preamble) {
        if (!preamble.contains("gl_NormalScale")) return preamble;
        final GLSLLexer lexer = GlslTransformUtils.quietLexer(preamble);
        final StringBuilder result = new StringBuilder(preamble.length());
        int copied = 0;
        boolean skipBody = false;
        for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
            if (token.getType() == GLSLLexer.MACRO_NAME) {
                // The lexer includes formal parameters in the name token. A parameter shadows the builtin.
                skipBody = NORMAL_SCALE_TOKEN.matcher(token.getText()).find();
            } else if (token.getType() == GLSLLexer.MACRO_TEXT && !skipBody) {
                final String text = token.getText();
                // Line comments in a replacement list can span several MACRO_TEXT tokens.
                if (text.startsWith("//")) {
                    skipBody = true;
                    continue;
                }
                final Matcher matcher = NORMAL_SCALE_TOKEN.matcher(text);
                if (!matcher.find()) continue;
                result.append(lexer.getInputStream().getText(Interval.of(copied, token.getStartIndex() - 1)));
                result.append(matcher.replaceAll("actinium_NormalScale"));
                copied = token.getStopIndex() + 1;
            }
        }
        if (copied == 0) return preamble;
        return result.append(lexer.getInputStream().getText(Interval.of(copied, lexer.getInputStream().size() - 1))).toString();
    }

    private static void injectMatrixUniforms(Transformer transformer, boolean normalScaleInMacros) {
        transformer.injectVariable("uniform mat4 actinium_ModelViewMatrix;");
        transformer.injectVariable("uniform mat4 actinium_ModelViewMatrixInverse;");
        transformer.injectVariable("uniform mat4 actinium_ProjectionMatrix;");
        transformer.injectVariable("uniform mat4 actinium_ProjectionMatrixInverse;");
        transformer.injectVariable("uniform mat3 actinium_NormalMatrix;");
        transformer.injectVariable("uniform mat4 actinium_LightmapTextureMatrix;");

        transformer.rename(MATRIX_RENAMES);
        if (normalScaleInMacros || transformer.containsCall("gl_NormalScale")) {
            transformer.injectVariable("uniform float actinium_NormalScale;");
            transformer.rename("gl_NormalScale", "actinium_NormalScale");
        }

        // Expression replacements
        transformer.replaceExpression("gl_ModelViewProjectionMatrix", "(actinium_ProjectionMatrix * actinium_ModelViewMatrix)");
        if (transformer.containsCall("gl_TextureMatrix")) transformer.injectVariable("uniform mat4 iris_TextureMatrix;");
        transformer.replaceExpression("gl_TextureMatrix[0]", "iris_TextureMatrix");
        transformer.replaceExpression("gl_TextureMatrix[1]", "actinium_LightmapTextureMatrix");
        transformer.replaceExpression(
                "gl_TextureMatrix",
                "mat4[8](iris_TextureMatrix, actinium_LightmapTextureMatrix, mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0))");
    }

    /**
     * Transform fragment outputs for core profile.
     */
    private static void transformFragmentOutputs(Transformer transformer) {
        if (transformer.containsCall("gl_FragColor")) {
            transformer.replaceExpression("gl_FragColor", "gl_FragData[0]");
        }

        final IntSet found = new IntOpenHashSet();
        transformer.renameArray("gl_FragData", "actinium_FragData", found);

        for (var iterator = found.iterator(); iterator.hasNext(); ) {
            int i = iterator.nextInt();
            transformer.injectVariable("layout (location = " + i + ") out vec4 actinium_FragData" + i + ";");
        }

        // Core profile: GL_ALPHA_TEST is removed - inject runtime discard using GLSM-tracked alpha reference (uploaded by CompatUniformManager).
        if (found.contains(0)) {
            transformer.injectVariable("uniform float actinium_currentAlphaTest;");
            transformer.appendMain("if (actinium_FragData0.a <= actinium_currentAlphaTest) discard;");
        }
    }

    private static void transformFog(Transformer transformer, boolean isFragment, String source) {
        // Vertex side is unconditional: fragment may read gl_FogFragCoord without vertex writing it
        transformer.rename("gl_FogFragCoord", "actinium_FogFragCoord");
        if (!isFragment) {
            transformer.injectVariable("out float actinium_FogFragCoord;");
            transformer.prependMain("actinium_FogFragCoord = 0.0;");
        } else {
            if (source.contains("gl_FogFragCoord")) {
                transformer.injectVariable("in float actinium_FogFragCoord;");
            }
        }

        transformer.rename("gl_Fog", "actinium_Fog");
        transformer.injectVariable("uniform float actinium_FogDensity;");
        transformer.injectVariable("uniform float actinium_FogStart;");
        transformer.injectVariable("uniform float actinium_FogEnd;");
        transformer.injectVariable("uniform vec4 actinium_FogColor;");
        transformer.injectFunction("struct actinium_FogParameters {vec4 color;float density;float start;float end;float scale;};");
        transformer.injectFunction("actinium_FogParameters actinium_Fog = actinium_FogParameters("
                + "actinium_FogColor, actinium_FogDensity, actinium_FogStart, actinium_FogEnd, "
                + "1.0 / (actinium_FogEnd - actinium_FogStart));");
    }

    /**
     * Replace removed FFP vertex attributes with explicit {@code in} declarations at core profile attribute locations.
     */
    private static void transformVertexAttributes(Transformer transformer, String source) {
        if (source.contains("gl_Vertex") || source.contains("ftransform")) {
            transformer.injectVariable("layout(location = 0) in vec4 actinium_Vertex;");
            transformer.rename("gl_Vertex", "actinium_Vertex");
        }
        // gl_Color in vertex shaders is the per-vertex color attribute, distinct from the fragment gl_Color (interpolated gl_FrontColor) handled above
        if (source.contains("gl_Color")) {
            transformer.injectVariable("layout(location = 1) in vec4 actinium_Color;");
            transformer.rename("gl_Color", "actinium_Color");
        }
        if (source.contains("gl_MultiTexCoord0")) {
            transformer.injectVariable("layout(location = 2) in vec4 actinium_MultiTexCoord0;");
            transformer.rename("gl_MultiTexCoord0", "actinium_MultiTexCoord0");
        }
        if (source.contains("gl_MultiTexCoord1")) {
            transformer.injectVariable("layout(location = 3) in vec4 actinium_MultiTexCoord1;");
            transformer.rename("gl_MultiTexCoord1", "actinium_MultiTexCoord1");
        }
        for (int unit = 2; unit <= 3; unit++) {
            final String builtin = "gl_MultiTexCoord" + unit;
            if (transformer.containsCall(builtin)) {
                final String uniform = "actinium_CurrentTexCoord" + unit;
                transformer.injectVariable("uniform vec4 " + uniform + ";");
                transformer.rename(builtin, uniform);
            }
        }
        GlslTransformUtils.replaceUnusedMultiTexCoords(transformer, 4);
        if (transformer.containsCall("gl_Normal")) {
            transformer.injectVariable("layout(location = 4) in vec3 actinium_Normal;");
            transformer.rename("gl_Normal", "actinium_Normal");
        }
        if (source.contains("ftransform")) {
            transformer.replaceExpression("ftransform()", "(actinium_ProjectionMatrix * actinium_ModelViewMatrix * actinium_Vertex)");
        }
    }

    private static void dumpShader(String original, String transformed, boolean isFragment, boolean wasTransformed) {
        ShaderCapture.source(isFragment ? "compat:fragment" : "compat:vertex", "compat_transform",
            () -> Map.of("stage", isFragment ? "fragment" : "vertex", "transformed", wasTransformed,
                "original", original, "result", transformed));
    }


    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile("\\battribute\\b");
    private static final Pattern VARYING_PATTERN = Pattern.compile("\\bvarying\\b");

    /** Replace legacy storage qualifiers removed in core profile. Safe on AST-serialized output (no comments). */
    public static String fixupQualifiers(String source, boolean isFragment) {
        source = ATTRIBUTE_PATTERN.matcher(source).replaceAll("in");
        source = VARYING_PATTERN.matcher(source).replaceAll(isFragment ? "in" : "out");
        return source;
    }

    private static final String FRONT_COLOR = "actinium_FrontColor";
    private static final String FOG_FRAG_COORD = "actinium_FogFragCoord";
    private static final String TEX_COORD = "actinium_TexCoord";

    public static boolean isBuiltinVarying(String name) {
        return FRONT_COLOR.equals(name) || FOG_FRAG_COORD.equals(name)
            || name.startsWith(TEX_COORD) && name.length() == TEX_COORD.length() + 1 && Character.isDigit(name.charAt(TEX_COORD.length()));
    }

    public static String generatePassthroughVertexShader(String fragmentSource) {
        final int version = Math.max(GlslTransformUtils.declaredVersion(fragmentSource), 330);
        final String declarations = GlslTransformUtils.withoutDirectives(fragmentSource);
        final PassthroughOutputs outputs = new PassthroughOutputs(new ShaderIndex(GlslTransformUtils.parseFullQuiet(declarations), declarations));
        return "#version " + version + " core\n"
            + (outputs.located && version < 410 ? "#extension GL_ARB_separate_shader_objects : require\n" : "")
            + "\nlayout(location = 0) in vec4 a_Position;\n"
            + "uniform mat4 actinium_ModelViewMatrix;\n"
            + "uniform mat4 actinium_ProjectionMatrix;\n"
            + outputs.inputs + outputs.declarations
            + "\nvoid main() {\n"
            + "  gl_Position = actinium_ProjectionMatrix * actinium_ModelViewMatrix * a_Position;\n"
            + outputs.assignments
            + "}\n";
    }

    private static final class PassthroughOutputs {
        private final ShaderIndex index;
        private final ConstantInts constants;
        private final ZeroValues zeros;
        private final Set<String> names = new ObjectOpenHashSet<>();
        private final Set<String> structs = new ObjectOpenHashSet<>();
        private final StringBuilder inputs = new StringBuilder();
        private final StringBuilder declarations = new StringBuilder();
        private final StringBuilder assignments = new StringBuilder();
        private boolean located;

        private PassthroughOutputs(ShaderIndex index) {
            this.index = index;
            this.constants = new ConstantInts(index);
            this.zeros = new ZeroValues(index, constants);
            for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
                if (declaration.LEFT_BRACE() != null) {
                    final String name = declaration.IDENTIFIER(0).getText();
                    if (ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "in") && !name.startsWith("gl_") && names.add(name)) {
                        addOrLeaveOut(name, () -> addBlock(declaration, name));
                    }
                } else if (declaration.init_declarator_list() != null) {
                    addVariables(declaration.init_declarator_list());
                }
            }
        }

        private void addVariables(GLSLParser.Init_declarator_listContext list) {
            final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
            if (!ShaderIndex.hasStorageQualifier(type.type_qualifier(), "in")) return;
            for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) {
                final String name = declarator.IDENTIFIER().getText();
                if (!name.startsWith("gl_") && names.add(name)) addOrLeaveOut(name, () -> addVariable(type, declarator, name));
            }
        }

        private static void addOrLeaveOut(String name, Runnable add) {
            try {
                add.run();
            } catch (UnsupportedOperationException e) {
                LOGGER.warn("The generated vertex shader does not write fragment input '{}': {}", name, e.getMessage());
            }
        }

        private void addVariable(GLSLParser.Fully_specified_typeContext type, GLSLParser.Typeless_declarationContext declarator, String name) {
            final String base = zeros.typeName(type.type_specifier());
            final int[] sizes = zeros.sizes(declarator.array_specifier(), type.type_specifier().array_specifier());
            final String zero = zeros.zero(base, sizes);
            final StringBuilder declaration = appendMember(new StringBuilder(), type.type_qualifier(), base, name, sizes);
            final String builtin = sizes.length == 0 ? builtinValue(name, base) : null;
            addStruct(base);
            declarations.append(declaration).append('\n');
            assignments.append("  ").append(name).append(" = ").append(builtin != null ? builtin : zero).append(";\n");
        }

        private void addBlock(GLSLParser.DeclarationContext block, String name) {
            final List<String> memberAssignments = new ObjectArrayList<>();
            ZeroValues.forEachField(block.struct_declaration_list(), (member, field) ->
                memberAssignments.add(field.IDENTIFIER().getText() + " = " + zeros.zero(zeros.typeName(member.type_specifier()), zeros.sizes(member, field))));
            final int[] sizes = zeros.sizes(block.array_specifier(), null);
            final StringBuilder declaration = appendQualifiers(new StringBuilder(), block.type_qualifier()).append(name).append(" { ");
            ZeroValues.forEachField(block.struct_declaration_list(), (member, field) -> appendField(declaration, member, field));
            declarations.append(declaration).append('}');
            if (block.IDENTIFIER().size() < 2) {
                declarations.append(";\n");
                for (String member : memberAssignments) assignments.append("  ").append(member).append(";\n");
                return;
            }
            ZeroValues.appendDimensions(declarations.append(' ').append(block.IDENTIFIER(1).getText()), sizes, 0).append(";\n");
            assignElements(block.IDENTIFIER(1).getText(), sizes, 0, memberAssignments);
        }

        private void appendField(StringBuilder out, GLSLParser.Struct_declarationContext member, GLSLParser.Struct_declaratorContext field) {
            final String base = zeros.typeName(member.type_specifier());
            addStruct(base);
            appendMember(out, member.type_qualifier(), base, field.IDENTIFIER().getText(), zeros.sizes(member, field)).append(' ');
        }

        private void assignElements(String element, int[] sizes, int dimension, List<String> memberAssignments) {
            if (dimension == sizes.length) {
                for (String member : memberAssignments) assignments.append("  ").append(element).append('.').append(member).append(";\n");
                return;
            }
            for (int i = 0; i < sizes[dimension]; i++) assignElements(element + "[" + i + "]", sizes, dimension + 1, memberAssignments);
        }

        private void addStruct(String name) {
            final GLSLParser.Struct_specifierContext struct = index.structs().get(name);
            if (struct == null || !structs.add(name)) return;
            final StringBuilder members = new StringBuilder();
            ZeroValues.forEachField(struct.struct_declaration_list(), (member, field) -> appendField(members, member, field));
            declarations.append("struct ").append(name).append(" { ").append(members).append("};\n");
        }

        private StringBuilder appendMember(StringBuilder out, GLSLParser.Type_qualifierContext qualifier, String type, String name, int[] sizes) {
            appendQualifiers(out, qualifier).append(type).append(' ').append(name);
            return ZeroValues.appendDimensions(out, sizes, 0).append(';');
        }

        private StringBuilder appendQualifiers(StringBuilder out, GLSLParser.Type_qualifierContext qualifier) {
            if (qualifier == null) return out;
            for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
                if (q.precision_qualifier() != null) continue;
                if (q.layout_qualifier() != null) appendLayout(out, q.layout_qualifier());
                else out.append("in".equals(q.getText()) ? "out" : q.getText()).append(' ');
            }
            return out;
        }

        private void appendLayout(StringBuilder out, GLSLParser.Layout_qualifierContext layout) {
            String separator = "layout(";
            for (GLSLParser.Layout_qualifier_idContext id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                final String name = id.getChild(0).getText();
                out.append(separator).append(name);
                separator = ", ";
                located |= "location".equals(name);
                if (id.constant_expression() == null) continue;
                final Integer value = constants.value(id.constant_expression());
                if (value == null) throw new UnsupportedOperationException("the " + name + " " + id.constant_expression().getText() + " of a stage input is not a constant expression");
                out.append(" = ").append(value);
            }
            out.append(") ");
        }

        private String builtinValue(String name, String type) {
            if (FOG_FRAG_COORD.equals(name)) return "float".equals(type) ? "abs((actinium_ModelViewMatrix * a_Position).z)" : null;
            final String swizzle = switch (type) {
                case "vec2" -> ".xy";
                case "vec3" -> ".xyz";
                case "vec4" -> "";
                default -> null;
            };
            if (swizzle == null) return null;
            final String value = switch (name) {
                case FRONT_COLOR -> {
                    inputs.append("layout(location = 1) in vec4 a_Color;\n");
                    yield "a_Color";
                }
                case TEX_COORD + 0 -> texCoord(0, "iris_TextureMatrix");
                case TEX_COORD + 1 -> texCoord(1, "actinium_LightmapTextureMatrix");
                case TEX_COORD + 2 -> texCoord(2, null);
                case TEX_COORD + 3 -> texCoord(3, null);
                case TEX_COORD + 4, TEX_COORD + 5, TEX_COORD + 6, TEX_COORD + 7 ->
                    throw new UnsupportedOperationException("legacy texture coordinate has no UV attribute slot");
                default -> null;
            };
            return value == null ? null : value + swizzle;
        }

        private String texCoord(int unit, String matrix) {
            final String attribute = "a_TexCoord" + unit;
            inputs.append("layout(location = ").append(Usage.uvAttributeLocation(unit)).append(") in vec4 ").append(attribute).append(";\n");
            if (matrix == null) return attribute;
            inputs.append("uniform mat4 ").append(matrix).append(";\n");
            return "(" + matrix + " * " + attribute + ")";
        }
    }

    /** Ensure #version is at least 330 core, strip 'compatibility' profile. */
    private static String fixupVersion(String source) {
        final Matcher m = VERSION_PATTERN.matcher(source);
        if (!m.find()) {
            return "#version 330 core\n" + source;
        }

        final int version = Integer.parseInt(m.group(1));
        final String profile = m.group(2);

        if (version >= 330 && !"compatibility".equals(profile)) {
            if ("core".equals(profile)) return source;
            return m.replaceFirst("#version " + version + " core");
        }

        final int targetVersion = Math.max(version, 330);
        return m.replaceFirst("#version " + targetVersion + " core");
    }
}
