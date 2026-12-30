package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public final class RwImageStoreExtractor {

    public enum RwExtractMode { CHUNK, COMPOSITE_VSH, COMPOSITE_FSH, VERTEX_REPLAY }

    public static RwExtractMode parseSentinel(String computeSource) {
        if (computeSource == null) return null;
        if (computeSource.startsWith("// _vg_mode: chunk")) return RwExtractMode.CHUNK;
        if (computeSource.startsWith("// _vg_mode: composite-vsh")) return RwExtractMode.COMPOSITE_VSH;
        if (computeSource.startsWith("// _vg_mode: composite-fsh")) return RwExtractMode.COMPOSITE_FSH;
        if (computeSource.startsWith("// _vg_mode: vertex-replay")) return RwExtractMode.VERTEX_REPLAY;
        return null;
    }

    public record VertexInput(String name, String glslType, int location) {}

    public record Result(String strippedSource, String computeSource, Set<String> writtenImages, RwExtractMode mode, Set<String> atomicImages) {}

    public record ImageDecl(String name, String glslType, String layoutFormat) {
        private String declaration() {
            return glslType + " " + name;
        }

        private String storageFormat() {
            final ImageInformation info = activeCustomImages.get(name);
            final InternalTextureFormat format = info == null ? null : info.internalTextureFormat();
            return format == null ? layoutFormat : format.name().toLowerCase(Locale.ROOT);
        }
    }

    public static class UnknownAttributeException extends RuntimeException {
        public UnknownAttributeException(String msg) { super(msg); }
    }

    private RwImageStoreExtractor() {}

    public static final int VG_VBUF_SSBO_BINDING = 16;
    public static final int VG_RANGES_SSBO_BINDING = 17;
    public static final int VG_REPLAY_VERTEX_BUFFER_BINDING = 16;
    public static final int VG_REPLAY_VERTEX_BUFFER_COUNT = 4;
    public static final int VG_REPLAY_INDEX_BUFFER_BINDING = VG_REPLAY_VERTEX_BUFFER_BINDING + VG_REPLAY_VERTEX_BUFFER_COUNT;
    private static volatile Map<String, ImageInformation> activeCustomImages = Map.of();

    static Map<String, ImageInformation> activeCustomImages() {
        return activeCustomImages;
    }

    private static volatile Set<String> atomicCustomImages = Set.of();

    public static void setActiveCustomImages(Map<String, ImageInformation> images) {
        activeCustomImages = (images == null) ? Map.of() : Map.copyOf(images);
        final TreeSet<String> atomic = new TreeSet<>();
        if (!activeCustomImages.isEmpty() && !BackendManager.RENDER_BACKEND.supportsComputeImageAtomics()) {
            for (ImageInformation image : activeCustomImages.values()) {
                if (image.isRelative()) continue;
                if (BackendManager.RENDER_BACKEND.supportsComputeImageAtomics(image.width(), image.height(), image.depth())) atomic.add(image.name());
            }
        }
        if (!atomic.equals(atomicCustomImages)) {
            atomicCustomImages = atomic;
            TransformPatcher.clearCache();
        }
    }

    public static boolean supportsAtomics(String image) {
        return atomicCustomImages.contains(image) || BackendManager.RENDER_BACKEND.supportsComputeImageAtomics();
    }

    static String atomicCustomImagesKey() {
        return String.join(",", atomicCustomImages);
    }

    static final Set<String> RW_CALLS = Set.of(
        "imageStore",
        "imageAtomicAdd", "imageAtomicAnd", "imageAtomicOr", "imageAtomicXor",
        "imageAtomicMin", "imageAtomicMax", "imageAtomicExchange", "imageAtomicCompSwap"
    );
    private static final Set<String> TERRAIN_INPUT_NAMES = Set.of("a_PosId", "a_Color", "a_TexCoord", "a_LightCoord",
        "at_midBlock", "at_tangent", "mc_Entity", "mc_midTexCoord", "iris_Vertex", "iris_Normal", "iris_Color",
        "iris_MultiTexCoord0", "iris_MultiTexCoord1");

    public static Result tryExtract(String source, PatchShaderType stage, String programName) {
        return tryExtract(source, stage, programName, null);
    }

    public static Result tryExtract(String source, PatchShaderType stage, String programName, RwExtractMode vertexMode) {
        if (source == null || !mayWriteImages(source)) return null;
        if (stage != PatchShaderType.VERTEX && stage != PatchShaderType.FRAGMENT) return null;

        if (stage == PatchShaderType.VERTEX && vertexMode == RwExtractMode.CHUNK) {
            source = JcppProcessor.glslPreprocessSource(source, List.of());
        }
        final ShaderParser.ParsedShader parsed = GlslTransformUtils.parseShader(source);
        final GLSLParser.Translation_unitContext root = parsed.full();

        final ObjectArrayList<GLSLParser.Single_declarationContext> decls = new ObjectArrayList<>();
        final ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs = new ObjectArrayList<>();
        GlslAstHelpers.collectInto(root,
            new List[] { decls, exprs },
            new Class<?>[] { GLSLParser.Single_declarationContext.class, GLSLParser.Postfix_expressionContext.class });

        final Map<String, ImageDecl> declared = collectImageDecls(root, source);
        final Set<String> writtenImages = new ObjectLinkedOpenHashSet<>();
        final Set<String> nonWriteonlyImages = new ObjectLinkedOpenHashSet<>();
        classifyImageCalls(exprs, declared, writtenImages, nonWriteonlyImages);
        if (writtenImages.isEmpty()) return null;

        List<VertexInput> inputs = stage == PatchShaderType.VERTEX && (vertexMode == null || vertexMode == RwExtractMode.CHUNK)
            ? collectVertexInputs(decls) : List.of();
        if (vertexMode == null && inputs != null && inputs.stream().anyMatch(input -> TERRAIN_INPUT_NAMES.contains(input.name()))) {
            return tryExtract(source, stage, programName, RwExtractMode.CHUNK);
        }
        final RwExtractMode mode = stage == PatchShaderType.FRAGMENT ? RwExtractMode.COMPOSITE_FSH
            : vertexMode == null ? RwExtractMode.COMPOSITE_VSH : vertexMode;
        if (mode != RwExtractMode.CHUNK) inputs = List.of();
        if (inputs == null) throw new UnknownAttributeException("Unsupported terrain vertex input in " + programName);
        final Set<String> quadInputs = (mode == RwExtractMode.COMPOSITE_VSH) ? declaredQuadInputs(decls) : Set.of();
        final boolean definesFtransform = definesFunction(root, "iris_ftransform");

        final String stripped = buildRasterOutputViaSourceSlicing(source, root, exprs, writtenImages, declared);

        final Transformer tc = computeTransformer(root, writtenImages, List.of());
        applyComputeMutations(tc, writtenImages, declared, quadInputs, mode, nonWriteonlyImages);
        if (mode == RwExtractMode.COMPOSITE_VSH && !definesFtransform) {
            ShaderTransformer.addIfNotExists(tc, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            ShaderTransformer.addIfNotExists(tc, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
            tc.injectFunction("vec4 iris_ftransform() { return iris_ProjectionMatrix * iris_ModelViewMatrix * gl_Vertex; }");
        }
        final String compute = buildComputeOutput(parsed, mode, writtenImages, nonWriteonlyImages, declared, inputs, quadInputs, null);

        return new Result(stripped, compute, writtenImages, mode, atomicImages(root, writtenImages));
    }

    private static boolean mayWriteImages(String source) {
        return source.contains("imageStore") || source.contains("imageAtomic");
    }

    public static Result tryExtractVertexReplay(String source) {
        if (source == null || !mayWriteImages(source)) return null;

        final ShaderParser.ParsedShader parsed = GlslTransformUtils.parseShader(source);
        final GLSLParser.Translation_unitContext root = parsed.full();

        final ObjectArrayList<GLSLParser.Single_declarationContext> decls = new ObjectArrayList<>();
        final ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs = new ObjectArrayList<>();
        GlslAstHelpers.collectInto(root,
            new List[] { decls, exprs },
            new Class<?>[] { GLSLParser.Single_declarationContext.class, GLSLParser.Postfix_expressionContext.class });

        final Map<String, ImageDecl> declared = collectImageDecls(root, source);
        final Set<String> writtenImages = new ObjectLinkedOpenHashSet<>();
        final Set<String> nonWriteonlyImages = new ObjectLinkedOpenHashSet<>();
        classifyImageCalls(exprs, declared, writtenImages, nonWriteonlyImages);
        if (writtenImages.isEmpty()) return null;

        final String stripped = buildRasterOutputViaSourceSlicing(source, root, exprs, writtenImages, declared);
        final List<VertexInput> inputs = collectVertexInputs(decls);
        if (inputs == null) return new Result(stripped, null, writtenImages, RwExtractMode.VERTEX_REPLAY, Set.of());

        final List<String> readImages = readOnlyImages(exprs, declared, writtenImages);
        final Set<String> inputNames = new ObjectLinkedOpenHashSet<>();
        for (VertexInput input : inputs) inputNames.add(input.name());
        final Transformer tc = computeTransformer(root, writtenImages, readImages);
        applyComputeMutations(tc, writtenImages, declared, inputNames, RwExtractMode.VERTEX_REPLAY, nonWriteonlyImages);
        final ReplayLayout layout = new ReplayLayout(inputs, readImages, replayHeader(inputs, writtenImages, readImages, collectSamplerNames(decls)));
        final String compute = buildComputeOutput(parsed, RwExtractMode.VERTEX_REPLAY, writtenImages, nonWriteonlyImages, declared, List.of(), Set.of(), layout);

        return new Result(stripped, compute, writtenImages, RwExtractMode.VERTEX_REPLAY, atomicImages(root, writtenImages));
    }

    private record ReplayLayout(List<VertexInput> inputs, List<String> readImages, String header) {}

    private static final String REPLAY_INPUTS_HEADER = "// _vg_inputs:";
    private static final String REPLAY_IMAGES_HEADER = "// _vg_images:";
    private static final String REPLAY_READ_IMAGES_HEADER = "// _vg_read_images:";
    private static final String REPLAY_SAMPLERS_HEADER = "// _vg_samplers:";

    private static StringBuilder inputHeader(List<VertexInput> inputs) {
        final StringBuilder out = new StringBuilder(REPLAY_INPUTS_HEADER);
        for (VertexInput input : inputs) out.append(' ').append(input.name()).append(':').append(input.glslType()).append(':').append(input.location());
        return out;
    }

    private static String replayHeader(List<VertexInput> inputs, Set<String> writtenImages, List<String> readImages, List<String> samplers) {
        final StringBuilder out = inputHeader(inputs);
        out.append('\n').append(REPLAY_IMAGES_HEADER);
        for (String image : sortedImages(writtenImages)) out.append(' ').append(image);
        out.append('\n').append(REPLAY_READ_IMAGES_HEADER);
        for (String image : readImages) out.append(' ').append(image);
        out.append('\n').append(REPLAY_SAMPLERS_HEADER);
        for (String sampler : samplers) out.append(' ').append(sampler);
        return out.append('\n').toString();
    }

    /** Images the shader reads but never writes, sorted; the replay binds them after the written ones. */
    private static List<String> readOnlyImages(ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs, Map<String, ImageDecl> declared, Set<String> writtenImages) {
        final Set<String> read = new ObjectLinkedOpenHashSet<>();
        final var exprsSize = exprs.size();
        final Object[] exprsArray = exprs.elements();
        for (int exprIndex = 0; exprIndex < exprsSize; exprIndex++) {
            GLSLParser.Postfix_expressionContext expr = (GLSLParser.Postfix_expressionContext) exprsArray[exprIndex];
            if (GlslAstHelpers.extractCallName(expr) == null) continue;
            final String firstArg = GlslAstHelpers.firstImageIdentifier(expr);
            if (declared.containsKey(firstArg) && !writtenImages.contains(firstArg)) read.add(firstArg);
        }
        final ObjectArrayList<String> sorted = new ObjectArrayList<>(read);
        Collections.sort(sorted);
        return sorted;
    }

    /** The images a vertex-replay compute source only reads, in the order of their bindings after the written ones. */
    public static List<String> parseVertexReplayReadImages(String computeSource) {
        return headerTokens(computeSource, REPLAY_READ_IMAGES_HEADER);
    }

    /** The samplers a vertex-replay compute source declares. */
    public static List<String> parseVertexReplaySamplers(String computeSource) {
        return headerTokens(computeSource, REPLAY_SAMPLERS_HEADER);
    }

    /** The vertex inputs in descriptor order for a chunk or vertex-replay compute program. */
    public static List<VertexInput> parseVertexReplayInputs(String computeSource) {
        final List<VertexInput> out = new ObjectArrayList<>();
        for (String token : headerTokens(computeSource, REPLAY_INPUTS_HEADER)) {
            final String[] parts = token.split(":");
            if (parts.length != 3) continue;
            out.add(new VertexInput(parts[0], parts[1], Integer.parseInt(parts[2])));
        }
        return out;
    }

    /** The images a vertex-replay compute source writes, in the order of their bindings. */
    public static List<String> parseVertexReplayImages(String computeSource) {
        return headerTokens(computeSource, REPLAY_IMAGES_HEADER);
    }

    private static List<String> headerTokens(String computeSource, String header) {
        if (computeSource == null) return List.of();
        final int start = computeSource.indexOf(header);
        if (start < 0) return List.of();
        final int end = computeSource.indexOf('\n', start);
        final String line = computeSource.substring(start + header.length(), end < 0 ? computeSource.length() : end).trim();
        if (line.isEmpty()) return List.of();
        return List.of(line.split(" "));
    }

    private static final Set<String> REPLAYABLE_INPUT_TYPES = Set.of(
        "float", "vec2", "vec3", "vec4", "int", "ivec2", "ivec3", "ivec4", "uint", "uvec2", "uvec3", "uvec4");

    /** Global {@code in}/{@code attribute} declarations, or null if one of them cannot be fetched per component. */
    private static List<VertexInput> collectVertexInputs(ObjectArrayList<GLSLParser.Single_declarationContext> decls) {
        final List<VertexInput> out = new ObjectArrayList<>();
        final var declsSize = decls.size();
        final Object[] declsArray = decls.elements();
        for (int declIndex = 0; declIndex < declsSize; declIndex++) {
            GLSLParser.Single_declarationContext decl = (GLSLParser.Single_declarationContext) declsArray[declIndex];
            final var fst = decl.fully_specified_type();
            if (fst == null || fst.type_qualifier() == null) continue;
            if (GlslAstHelpers.enclosingOfType(decl, GLSLParser.Function_definitionContext.class) != null) continue;
            boolean isInput = false;
            int location = -1;
            for (var sq : fst.type_qualifier().single_type_qualifier()) {
                if (sq.storage_qualifier() != null) {
                    final String storage = sq.storage_qualifier().getText();
                    if (storage.equals("in") || storage.equals("attribute")) isInput = true;
                }
                final var lq = sq.layout_qualifier();
                if (lq == null || lq.layout_qualifier_id_list() == null) continue;
                for (var id : lq.layout_qualifier_id_list().layout_qualifier_id()) {
                    if (id.IDENTIFIER() == null || !"location".equals(id.IDENTIFIER().getText())) continue;
                    try {
                        location = Integer.parseInt(id.getText().substring(id.getText().indexOf('=') + 1).trim());
                    } catch (NumberFormatException e) {
                        return null;
                    }
                }
            }
            if (!isInput) continue;
            final String type = fst.type_specifier().getText();
            if (!REPLAYABLE_INPUT_TYPES.contains(type)) return null;
            final ObjectArrayList<GLSLParser.Typeless_declarationContext> declarators = new ObjectArrayList<>();
            declarators.add(decl.typeless_declaration());
            if (decl.getParent() instanceof GLSLParser.Init_declarator_listContext list) declarators.addAll(list.typeless_declaration());
            final var declaratorsSize = declarators.size();
            final Object[] declaratorsArray = declarators.elements();
            for (int typelessIndex = 0; typelessIndex < declaratorsSize; typelessIndex++) {
                GLSLParser.Typeless_declarationContext typeless = (GLSLParser.Typeless_declarationContext) declaratorsArray[typelessIndex];
                if (typeless == null || typeless.IDENTIFIER() == null || typeless.array_specifier() != null) return null;
                out.add(new VertexInput(typeless.IDENTIFIER().getText(), type, location));
            }
        }
        return out;
    }

    /** Global sampler uniforms, which the replay may read even after the graphics program stops reading them. */
    private static List<String> collectSamplerNames(ObjectArrayList<GLSLParser.Single_declarationContext> decls) {
        final List<String> out = new ObjectArrayList<>();
        final var declsSize = decls.size();
        final Object[] declsArray = decls.elements();
        for (int declIndex = 0; declIndex < declsSize; declIndex++) {
            GLSLParser.Single_declarationContext decl = (GLSLParser.Single_declarationContext) declsArray[declIndex];
            final var fst = decl.fully_specified_type();
            if (fst == null || fst.type_specifier() == null) continue;
            if (GlslAstHelpers.enclosingOfType(decl, GLSLParser.Function_definitionContext.class) != null) continue;
            final String type = fst.type_specifier().getText();
            if (!type.startsWith("sampler") && !type.startsWith("isampler") && !type.startsWith("usampler")) continue;
            final ObjectArrayList<GLSLParser.Typeless_declarationContext> declarators = new ObjectArrayList<>();
            declarators.add(decl.typeless_declaration());
            if (decl.getParent() instanceof GLSLParser.Init_declarator_listContext list) declarators.addAll(list.typeless_declaration());
            final var declaratorsSize = declarators.size();
            final Object[] declaratorsArray = declarators.elements();
            for (int typelessIndex = 0; typelessIndex < declaratorsSize; typelessIndex++) {
                GLSLParser.Typeless_declarationContext typeless = (GLSLParser.Typeless_declarationContext) declaratorsArray[typelessIndex];
                if (typeless != null && typeless.IDENTIFIER() != null) out.add(typeless.IDENTIFIER().getText());
            }
        }
        return out;
    }

    private static GLSLParser.Init_declarator_listContext imageUniforms(GLSLParser.External_declarationContext external) {
        if (external.declaration() == null) return null;
        final var list = external.declaration().init_declarator_list();
        if (list == null || list.single_declaration().typeless_declaration() == null) return null;
        final var type = list.single_declaration().fully_specified_type();
        return isImageToken(type.type_specifier().getStart().getType())
            && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform") ? list : null;
    }

    private static Map<String, ImageDecl> collectImageDecls(GLSLParser.Translation_unitContext root, String source) {
        final Object2ObjectMap<String, ImageDecl> out = new Object2ObjectLinkedOpenHashMap<>();
        ConstantInts constants = null;
        for (var external : root.external_declaration()) {
            final var list = imageUniforms(external);
            if (list == null) continue;
            final var type = list.single_declaration().fully_specified_type();
            final var typeArray = type.type_specifier().array_specifier();
            final String glslType = type.type_specifier().type_specifier_nonarray().getText();
            final String format = extractLayoutFormat(type);
            for (var variable : ShaderIndex.declarators(list)) {
                if (typeArray != null && variable.array_specifier() != null) continue;
                final var array = typeArray != null ? typeArray : variable.array_specifier();
                if (array != null) {
                    // Each replay binding supplies one texture. The prelude precedes the pack's constants.
                    if (array.dimension().size() != 1) continue;
                    if (constants == null) constants = new ConstantInts(new ShaderIndex(root, source));
                    if (!Integer.valueOf(1).equals(constants.value(array.dimension(0).constant_expression()))) continue;
                }
                final String name = variable.IDENTIFIER().getText();
                out.putIfAbsent(name, new ImageDecl(name, array == null ? glslType : glslType + "[1]", format));
            }
        }
        return out;
    }

    static String extractLayoutFormat(GLSLParser.Fully_specified_typeContext fst) {
        return StorageImageReads.formatQualifier(fst.type_qualifier());
    }

    static String readableQualifiers(GLSLParser.Type_qualifierContext qualifiers, String format, boolean written) {
        final StringBuilder result = new StringBuilder();
        boolean needsFormat = format != null && StorageImageReads.formatQualifier(qualifiers) == null;
        for (var qualifier : qualifiers.single_type_qualifier()) {
            if (needsFormat && qualifier.layout_qualifier() != null) {
                final var layout = qualifier.layout_qualifier().layout_qualifier_id_list();
                result.append("layout(").append(format).append(", ").append(layout.getText()).append(") ");
                needsFormat = false;
                continue;
            }
            final var storage = qualifier.storage_qualifier();
            if (storage != null) {
                if (storage.WRITEONLY() != null || storage.READONLY() != null) continue;
                if (!written && storage.UNIFORM() != null) result.append("readonly ");
            }
            result.append(qualifier.getText()).append(' ');
        }
        if (needsFormat) result.insert(0, "layout(" + format + ") ");
        return result.toString();
    }

    static boolean isImageToken(int t) {
        return t == GLSLLexer.IMAGE1D || t == GLSLLexer.IMAGE2D || t == GLSLLexer.IMAGE3D
            || t == GLSLLexer.IIMAGE1D || t == GLSLLexer.IIMAGE2D || t == GLSLLexer.IIMAGE3D
            || t == GLSLLexer.UIMAGE1D || t == GLSLLexer.UIMAGE2D || t == GLSLLexer.UIMAGE3D;
    }

    private static void classifyImageCalls(ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs, Map<String, ImageDecl> declared, Set<String> writtenImages, Set<String> nonWriteonlyImages) {
        final var exprsSize = exprs.size();
        final Object[] exprsArray = exprs.elements();
        for (int exprIndex = 0; exprIndex < exprsSize; exprIndex++) {
            GLSLParser.Postfix_expressionContext expr = (GLSLParser.Postfix_expressionContext) exprsArray[exprIndex];
            final String fname = GlslAstHelpers.extractCallName(expr);
            if (fname == null) continue;
            final boolean writes = RW_CALLS.contains(fname);
            if (!writes && !"imageLoad".equals(fname)) continue;
            final String firstArg = GlslAstHelpers.firstImageIdentifier(expr);
            if (firstArg.isEmpty() || !declared.containsKey(firstArg)) continue;
            if (writes) writtenImages.add(firstArg);
            if (!"imageStore".equals(fname)) nonWriteonlyImages.add(firstArg);
        }
    }

    private record SourceEdit(int start, int stop, String replacement) {}

    private static String buildRasterOutputViaSourceSlicing(String source, GLSLParser.Translation_unitContext root,
            ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs, Set<String> writtenImages, Map<String, ImageDecl> declared) {
        final ObjectArrayList<SourceEdit> edits = new ObjectArrayList<>();
        final Set<String> readImages = new ObjectLinkedOpenHashSet<>();
        for (var expr : exprs) {
            final String call = GlslAstHelpers.extractCallName(expr);
            if ("imageLoad".equals(call) || "imageSize".equals(call)) readImages.add(GlslAstHelpers.firstImageIdentifier(expr));
        }
        for (var external : root.external_declaration()) {
            final var list = imageUniforms(external);
            if (list == null) continue;
            final var variables = ShaderIndex.declarators(list);
            if (variables.stream().noneMatch(v -> writtenImages.contains(v.IDENTIFIER().getText()))) continue;
            final var type = list.single_declaration().fully_specified_type();
            final StringBuilder replacement = new StringBuilder();
            for (var variable : variables) {
                final String name = variable.IDENTIFIER().getText();
                final ImageDecl image = declared.get(name);
                if (image != null && readImages.contains(name)) {
                    replacement.append(readableQualifiers(type.type_qualifier(), image.storageFormat(), false))
                        .append(image.declaration()).append(';');
                } else if (!writtenImages.contains(name)) {
                    replacement.append(source, type.getStart().getStartIndex(), type.getStop().getStopIndex() + 1)
                        .append(' ').append(source, variable.getStart().getStartIndex(), variable.getStop().getStopIndex() + 1).append(';');
                }
            }
            edits.add(replaceOf(external, replacement.toString()));
        }
        final var exprsSize = exprs.size();
        final Object[] exprsArray = exprs.elements();
        for (int exprIndex = 0; exprIndex < exprsSize; exprIndex++) {
            GLSLParser.Postfix_expressionContext expr = (GLSLParser.Postfix_expressionContext) exprsArray[exprIndex];
            final String fname = GlslAstHelpers.extractCallName(expr);
            if (fname == null || !RW_CALLS.contains(fname)) continue;
            final String firstArg = GlslAstHelpers.firstImageIdentifier(expr);
            if (!writtenImages.contains(firstArg)) continue;
            if (!isCallTopLevelStatement(expr)) {
                edits.add(replaceOf(expr, scalarZeroFor(declared.get(firstArg).glslType())));
                continue;
            }
            final var stmt = GlslAstHelpers.enclosingOfType(expr, GLSLParser.StatementContext.class);
            if (stmt != null) edits.add(replaceOf(stmt, ";"));
        }

        return applyEdits(source, edits);
    }

    private static SourceEdit replaceOf(ParserRuleContext ctx, String text) {
        return new SourceEdit(ctx.getStart().getStartIndex(), ctx.getStop().getStopIndex() + 1, text);
    }

    private static String applyEdits(String source, ObjectArrayList<SourceEdit> edits) {
        if (edits.isEmpty()) return source;
        edits.sort(Comparator.comparingInt(SourceEdit::start));
        final StringBuilder out = new StringBuilder(source.length());
        int cursor = 0;
        final var editsSize = edits.size();
        final Object[] editsArray = edits.elements();
        for (int eIndex = 0; eIndex < editsSize; eIndex++) {
            SourceEdit e = (SourceEdit) editsArray[eIndex];
            if (e.start() < cursor) continue;
            out.append(source, cursor, e.start());
            out.append(e.replacement());
            cursor = e.stop();
        }
        if (cursor < source.length()) out.append(source, cursor, source.length());
        return out.toString();
    }

    private static Transformer computeTransformer(GLSLParser.Translation_unitContext root, Set<String> written, List<String> read) {
        // Remove entire declarators so a sibling never inherits another image's array suffix.
        for (var external : root.external_declaration()) {
            final var list = imageUniforms(external);
            if (list == null) continue;
            for (var variable : ShaderIndex.declarators(list)) {
                final String name = variable.IDENTIFIER().getText();
                if (written.contains(name) || read.contains(name)) {
                    GlslAstHelpers.removeGlobalDeclarator(external, list, variable);
                }
            }
        }
        return new Transformer(root);
    }

    private static void applyComputeMutations(Transformer tc, Set<String> writtenImages, Map<String, ImageDecl> declared, Set<String> chunkAttrsUsed, RwExtractMode mode, Set<String> nonWriteonlyImages) {
        String initializers = takeNonConstGlobalInitializers(tc, Set.of());
        if (!initializers.isEmpty()) tc.prependMain("{\n" + initializers + "}\n");
        prepareComputeBody(tc, mode);
        if (mode != RwExtractMode.VERTEX_REPLAY) rewriteImageAtomicsToNonAtomic(tc, declared, writtenImages, nonWriteonlyImages);
        if (mode == RwExtractMode.CHUNK || mode == RwExtractMode.VERTEX_REPLAY) {
            if (mode == RwExtractMode.VERTEX_REPLAY) {
                for (String name : chunkAttrsUsed) tc.removeVariable(name);
            }
            convertInterfaceBlocks(tc);
            stripInterfaceLayoutQualifiers(tc);
            removeQualifierOnlyDeclarations(tc);
            if (mode == RwExtractMode.CHUNK) stripStorageQualifiers(tc, Set.of("in", "attribute"));
            stripStorageQualifiers(tc, Set.of("out", "varying"));
        } else if (mode == RwExtractMode.COMPOSITE_VSH) {
            for (String name : chunkAttrsUsed) tc.removeVariable(name);
            tc.renameFunctionCall("ftransform", "iris_ftransform");
            convertInterfaceBlocks(tc);
            stripInterfaceLayoutQualifiers(tc);
            removeQualifierOnlyDeclarations(tc);
            stripStorageQualifiers(tc, Set.of("in", "attribute", "out", "varying"));
        } else if (mode == RwExtractMode.COMPOSITE_FSH) {
            removeQualifierOnlyDeclarations(tc);
            stripInterfaceLayoutQualifiers(tc);
            stripStorageQualifiers(tc, Set.of("in", "out", "varying"));
            removeBuiltinFragOutputWrites(tc);
        }
        stripInterfaceOnlyQualifiers(tc);
    }

    private static final Set<String> ATOMIC_CALLS = Set.of(
        "imageAtomicAdd", "imageAtomicAnd", "imageAtomicOr", "imageAtomicXor",
        "imageAtomicMin", "imageAtomicMax", "imageAtomicExchange", "imageAtomicCompSwap"
    );

    private static void rewriteImageAtomicsToNonAtomic(Transformer tc, Map<String, ImageDecl> declared, Set<String> writtenImages, Set<String> nonWriteonlyImages) {
        tc.mutateTree(tree -> {
            final var exprNodes3 = GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class);
            final var exprNodes3Size = exprNodes3.size();
            final Object[] exprNodes3Array = exprNodes3.elements();
            for (int exprIndex = 0; exprIndex < exprNodes3Size; exprIndex++) {
                GLSLParser.Postfix_expressionContext expr = (GLSLParser.Postfix_expressionContext) exprNodes3Array[exprIndex];
                final String fname = GlslAstHelpers.extractCallName(expr);
                if (fname == null || !ATOMIC_CALLS.contains(fname)) continue;
                final String imgName = GlslAstHelpers.firstImageIdentifier(expr);
                if (!writtenImages.contains(imgName)) continue;
                final ImageDecl decl = declared.get(imgName);
                if (decl == null) continue;
                if (!isCallTopLevelStatement(expr)) continue;
                final String inlined = buildInlineAtomicEmulation(fname, GlslAstHelpers.argsOf(expr), decl);
                if (inlined == null) continue;
                final var replacement = ShaderParser.parseSnippet(inlined, GLSLParser::statement);
                if (replacement == null) continue;
                if (replaceEnclosingStatement(expr, replacement)) {
                    nonWriteonlyImages.add(imgName);
                }
            }
        });
    }

    private static Set<String> atomicImages(GLSLParser.Translation_unitContext computeRoot, Set<String> writtenImages) {
        final Set<String> out = new ObjectLinkedOpenHashSet<>();
        final var exprNodes4 = GlslAstHelpers.collectAll(computeRoot, GLSLParser.Postfix_expressionContext.class);
        final var exprNodes4Size = exprNodes4.size();
        final Object[] exprNodes4Array = exprNodes4.elements();
        for (int exprIndex = 0; exprIndex < exprNodes4Size; exprIndex++) {
            GLSLParser.Postfix_expressionContext expr = (GLSLParser.Postfix_expressionContext) exprNodes4Array[exprIndex];
            final String fname = GlslAstHelpers.extractCallName(expr);
            if (fname == null || !ATOMIC_CALLS.contains(fname)) continue;
            final String image = GlslAstHelpers.firstImageIdentifier(expr);
            if (writtenImages.contains(image)) out.add(image);
        }
        return out;
    }

    private static boolean isCallTopLevelStatement(GLSLParser.Postfix_expressionContext expr) {
        final GLSLParser.StatementContext stmt = GlslAstHelpers.enclosingOfType(expr, GLSLParser.StatementContext.class);
        if (stmt == null) return false;
        return stmt.getText().equals(expr.getText() + ";");
    }

    private static boolean replaceEnclosingStatement(ParseTree expr, ParserRuleContext replacement) {
        final GLSLParser.StatementContext stmt = GlslAstHelpers.enclosingOfType(expr, GLSLParser.StatementContext.class);
        if (stmt == null) return false;
        if (!(stmt.parent instanceof ParserRuleContext parent) || parent.children == null) return false;
        final int idx = parent.children.indexOf(stmt);
        if (idx < 0) return false;
        replacement.parent = parent;
        parent.children.set(idx, replacement);
        return true;
    }

    private static String buildInlineAtomicEmulation(String op, List<GLSLParser.Assignment_expressionContext> args, ImageDecl decl) {
        if (args.size() < 2) return null;
        final String imageExpression = GlslTransformUtils.getFormattedShader(args.get(0), "").trim();
        final String idx = args.get(1).getText();
        final String glslType = decl.glslType();
        final String scalar = scalarFor(glslType);
        final String vec = componentVecFor(glslType);
        final String vecArgs = vecArgsFor(vec);
        final String compute;
        switch (op) {
            case "imageAtomicAdd" -> {
                if (args.size() < 3) return null;
                compute = "_vg_prev + " + args.get(2).getText();
            }
            case "imageAtomicAnd" -> {
                if (args.size() < 3) return null;
                compute = "_vg_prev & " + args.get(2).getText();
            }
            case "imageAtomicOr" -> {
                if (args.size() < 3) return null;
                compute = "_vg_prev | " + args.get(2).getText();
            }
            case "imageAtomicXor" -> {
                if (args.size() < 3) return null;
                compute = "_vg_prev ^ " + args.get(2).getText();
            }
            case "imageAtomicMin" -> {
                if (args.size() < 3) return null;
                compute = "min(_vg_prev, " + args.get(2).getText() + ")";
            }
            case "imageAtomicMax" -> {
                if (args.size() < 3) return null;
                compute = "max(_vg_prev, " + args.get(2).getText() + ")";
            }
            case "imageAtomicExchange" -> {
                if (args.size() < 3) return null;
                compute = args.get(2).getText();
            }
            case "imageAtomicCompSwap" -> {
                if (args.size() < 4) return null;
                compute = "(_vg_prev == " + args.get(2).getText() + " ? " + args.get(3).getText() + " : _vg_prev)";
            }
            default -> {
                return null;
            }
        }
        return "{ " + scalar + " _vg_prev = imageLoad(" + imageExpression + ", " + idx + ").x; "
            + "imageStore(" + imageExpression + ", " + idx + ", " + vec + "(" + compute + vecArgs + ")); }";
    }

    private static String scalarFor(String glslType) {
        if (glslType.startsWith("iimage")) return "int";
        if (glslType.startsWith("uimage")) return "uint";
        return "float";
    }

    private static String scalarZeroFor(String glslType) {
        return switch (scalarFor(glslType)) {
            case "int" -> "0";
            case "uint" -> "0u";
            default -> "0.0";
        };
    }

    private static String componentVecFor(String glslType) {
        if (glslType.startsWith("iimage")) return "ivec4";
        if (glslType.startsWith("uimage")) return "uvec4";
        return "vec4";
    }

    private static String vecArgsFor(String vec) {
        return switch (vec) {
            case "ivec4" -> ", 0, 0, 0";
            case "uvec4" -> ", 0u, 0u, 0u";
            default -> ", 0.0, 0.0, 0.0";
        };
    }

    private static void stripStorageQualifiers(Transformer t, Set<String> kill) {
        t.mutateTree(tree -> {
            final var sqNodes5 = GlslAstHelpers.collectAll(tree, GLSLParser.Storage_qualifierContext.class);
            final var sqNodes5Size = sqNodes5.size();
            final Object[] sqNodes5Array = sqNodes5.elements();
            for (int sqIndex = 0; sqIndex < sqNodes5Size; sqIndex++) {
                GLSLParser.Storage_qualifierContext sq = (GLSLParser.Storage_qualifierContext) sqNodes5Array[sqIndex];
                if (!kill.contains(sq.getText())) continue;
                if (GlslAstHelpers.enclosingOfType(sq, GLSLParser.Parameter_declarationContext.class) != null) continue;
                blankLeadingToken(sq);
            }
        });
    }

    private static void stripInterfaceOnlyQualifiers(Transformer t) {
        t.mutateTree(tree -> {
            for (var qualifier : GlslAstHelpers.collectAll(tree, GLSLParser.Invariant_qualifierContext.class)) {
                blankLeadingToken(qualifier);
            }
            final var iqNodes6 = GlslAstHelpers.collectAll(tree, GLSLParser.Interpolation_qualifierContext.class);
            final var iqNodes6Size = iqNodes6.size();
            final Object[] iqNodes6Array = iqNodes6.elements();
            for (int iqIndex = 0; iqIndex < iqNodes6Size; iqIndex++) {
                GLSLParser.Interpolation_qualifierContext iq = (GLSLParser.Interpolation_qualifierContext) iqNodes6Array[iqIndex];
                blankLeadingToken(iq);
            }
            final var sqNodes7 = GlslAstHelpers.collectAll(tree, GLSLParser.Storage_qualifierContext.class);
            final var sqNodes7Size = sqNodes7.size();
            final Object[] sqNodes7Array = sqNodes7.elements();
            for (int sqIndex = 0; sqIndex < sqNodes7Size; sqIndex++) {
                GLSLParser.Storage_qualifierContext sq = (GLSLParser.Storage_qualifierContext) sqNodes7Array[sqIndex];
                if (!AUXILIARY_STORAGE_QUALIFIERS.contains(sq.getText())) continue;
                blankLeadingToken(sq);
            }
        });
    }

    private static final Set<String> AUXILIARY_STORAGE_QUALIFIERS = Set.of("centroid", "sample", "patch");

    private static final Set<String> INTERFACE_STORAGE_QUALIFIERS = Set.of("in", "out", "attribute", "varying");

    private static void removeQualifierOnlyDeclarations(Transformer t) {
        t.mutateTree(tree -> {
            if (tree.children == null) return;
            tree.children.removeIf(child -> child instanceof GLSLParser.External_declarationContext ed
                && ed.declaration() != null && isQualifierOnly(ed.declaration()));
        });
    }

    private static boolean isQualifierOnly(GLSLParser.DeclarationContext decl) {
        if (decl.LEFT_BRACE() != null) return false;
        if (decl.init_declarator_list() == null) return decl.type_qualifier() != null && qualifiesStageInterface(decl.type_qualifier());
        final var single = decl.init_declarator_list().single_declaration();
        return single != null && single.typeless_declaration() == null && decl.init_declarator_list().COMMA().isEmpty()
            && single.fully_specified_type() != null && single.fully_specified_type().type_qualifier() != null
            && qualifiesStageInterface(single.fully_specified_type().type_qualifier());
    }

    private static boolean qualifiesStageInterface(GLSLParser.Type_qualifierContext tq) {
        for (var sq : tq.single_type_qualifier()) {
            if (sq.invariant_qualifier() != null || sq.precise_qualifier() != null) return true;
            if (sq.storage_qualifier() != null && INTERFACE_STORAGE_QUALIFIERS.contains(sq.storage_qualifier().getText())) return true;
        }
        return false;
    }

    private static void convertInterfaceBlocks(Transformer t) {
        t.mutateTree(tree -> {
            if (tree.children == null) return;
            tree.children.removeIf(child -> child instanceof GLSLParser.External_declarationContext ed
                && isInterfaceBlock(ed.declaration()) && "gl_PerVertex".equals(ed.declaration().IDENTIFIER(0).getText()));
            for (var child : tree.children) {
                if (!(child instanceof GLSLParser.External_declarationContext ed) || !isInterfaceBlock(ed.declaration())) continue;
                final GLSLParser.DeclarationContext decl = ed.declaration();
                final String blockName = decl.IDENTIFIER(0).getText();
                blankAllTerminals(decl.type_qualifier());
                if (decl.IDENTIFIER().size() > 1) {
                    setFirstTerminal(decl.type_qualifier(), "struct");
                    setText(decl.RIGHT_BRACE(), "}; " + blockName);
                } else {
                    setText(decl.IDENTIFIER(0), "");
                    setText(decl.LEFT_BRACE(), "");
                    setText(decl.RIGHT_BRACE(), "");
                    setText(decl.SEMICOLON(), "");
                }
            }
        });
    }

    private static boolean isInterfaceBlock(GLSLParser.DeclarationContext decl) {
        return decl != null && decl.LEFT_BRACE() != null && decl.type_qualifier() != null && !decl.IDENTIFIER().isEmpty()
            && qualifiesStageInterface(decl.type_qualifier());
    }

    private static void setText(TerminalNode node, String text) {
        if (node != null && node.getSymbol() instanceof CommonToken ct) ct.setText(text);
    }

    private static void setFirstTerminal(ParseTree node, String text) {
        if (node instanceof TerminalNode tn) {
            setText(tn, text);
            return;
        }
        if (node.getChildCount() > 0) setFirstTerminal(node.getChild(0), text);
    }

    private static void stripInterfaceLayoutQualifiers(Transformer t) {
        t.mutateTree(tree -> {
            final var tqNodes8 = GlslAstHelpers.collectAll(tree, GLSLParser.Type_qualifierContext.class);
            final var tqNodes8Size = tqNodes8.size();
            final Object[] tqNodes8Array = tqNodes8.elements();
            for (int tqIndex = 0; tqIndex < tqNodes8Size; tqIndex++) {
                GLSLParser.Type_qualifierContext tq = (GLSLParser.Type_qualifierContext) tqNodes8Array[tqIndex];
                boolean isInterface = false;
                for (var sq : tq.single_type_qualifier()) {
                    if (sq.storage_qualifier() != null && INTERFACE_STORAGE_QUALIFIERS.contains(sq.storage_qualifier().getText())) {
                        isInterface = true;
                        break;
                    }
                }
                if (!isInterface) continue;
                for (var sq : tq.single_type_qualifier()) {
                    if (sq.layout_qualifier() != null) blankAllTerminals(sq.layout_qualifier());
                }
            }
        });
    }

    private static void blankLeadingToken(ParserRuleContext ctx) {
        if (ctx.getChildCount() == 0) return;
        if (!(ctx.getChild(0) instanceof TerminalNode tn)) return;
        if (tn.getSymbol() instanceof CommonToken ct) ct.setText("");
    }

    static String takeNonConstGlobalInitializers(Transformer t, Set<String> vertexAliases) {
        final StringBuilder aliases = new StringBuilder();
        final StringBuilder assigns = new StringBuilder();
        t.mutateTree(tree -> {
            for (var ed : ((GLSLParser.Translation_unitContext) tree).external_declaration()) {
                final var decl = ed.declaration();
                if (decl == null) continue;
                final var singles = GlslAstHelpers.collectAll(decl, GLSLParser.Single_declarationContext.class);
                if (singles.isEmpty()) continue;
                final var fst = singles.get(0).fully_specified_type();
                if (fst == null || (fst.type_qualifier() != null && hasStorageQualifier(fst.type_qualifier()))) continue;
                if (hasUnsizedArraySpecifierOutsideInitializer(decl)) continue;
                final var tdNodes9 = GlslAstHelpers.collectAll(decl, GLSLParser.Typeless_declarationContext.class);
                final var tdNodes9Size = tdNodes9.size();
                final Object[] tdNodes9Array = tdNodes9.elements();
                for (int tdIndex = 0; tdIndex < tdNodes9Size; tdIndex++) {
                    GLSLParser.Typeless_declarationContext td = (GLSLParser.Typeless_declarationContext) tdNodes9Array[tdIndex];
                    if (td.IDENTIFIER() == null || td.EQUAL() == null || td.initializer() == null) continue;
                    // Brace initializers are legal only in declarations, never in assignments to existing variables.
                    if ("{}".equals(td.initializer().getStart().getText())
                        || td.initializer().initializer_list() != null && td.initializer().getText().contains("{}")) continue;
                    String name = td.IDENTIFIER().getText();
                    (vertexAliases.contains(name) ? aliases : assigns)
                            .append(name).append(" = ").append(joinTerminals(td.initializer())).append(";\n");
                    if (td.EQUAL().getSymbol() instanceof CommonToken ct) ct.setText("");
                    blankAllTerminals(td.initializer());
                }
            }
        });
        return aliases.append(assigns).toString();
    }

    private static boolean hasUnsizedArraySpecifierOutsideInitializer(ParserRuleContext decl) {
        final var asNodes10 = GlslAstHelpers.collectAll(decl, GLSLParser.Array_specifierContext.class);
        final var asNodes10Size = asNodes10.size();
        final Object[] asNodes10Array = asNodes10.elements();
        for (int asIndex = 0; asIndex < asNodes10Size; asIndex++) {
            GLSLParser.Array_specifierContext as = (GLSLParser.Array_specifierContext) asNodes10Array[asIndex];
            if (GlslAstHelpers.enclosingOfType(as, GLSLParser.InitializerContext.class) != null) continue;
            if (as.getText().replace(" ", "").contains("[]")) return true;
        }
        return false;
    }

    private static boolean hasStorageQualifier(GLSLParser.Type_qualifierContext tq) {
        for (var sq : tq.single_type_qualifier()) {
            if (sq.storage_qualifier() != null) return true;
        }
        return false;
    }

    private static String joinTerminals(ParseTree node) {
        final StringBuilder sb = new StringBuilder();
        joinTerminalsWalk(node, sb);
        return sb.toString();
    }

    private static void joinTerminalsWalk(ParseTree node, StringBuilder sb) {
        if (node instanceof TerminalNode tn) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(tn.getText());
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) joinTerminalsWalk(node.getChild(i), sb);
    }

    private static void blankAllTerminals(ParseTree node) {
        if (node instanceof TerminalNode tn) {
            if (tn.getSymbol() instanceof CommonToken ct) ct.setText("");
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) blankAllTerminals(node.getChild(i));
    }

    private static void prepareComputeBody(Transformer t, RwExtractMode mode) {
        t.mutateTree(tree -> {
            for (var function : GlslAstHelpers.collectAll(tree, GLSLParser.Function_definitionContext.class)) {
                final var id = function.function_prototype().IDENTIFIER();
                if (id == null) continue;
                if (!"main".equals(id.getText())) continue;
                if (id.getSymbol() instanceof CommonToken ct) {
                    ct.setText("_vg_body");
                }
                if (mode == RwExtractMode.COMPOSITE_FSH) {
                    // The dispatch entry point returns immediately after the fragment body.
                    for (var jump : GlslAstHelpers.collectAll(function, GLSLParser.Jump_statementContext.class)) {
                        if (jump.DISCARD() != null) {
                            GlslAstHelpers.replaceNode(jump, ShaderParser.parseSnippet("return;", GLSLParser::jump_statement));
                        }
                    }
                }
                return;
            }
        });
    }

    private static void removeBuiltinFragOutputWrites(Transformer t) {
        t.mutateTree(tree -> {
            final var assignNodes13 = GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class);
            final var assignNodes13Size = assignNodes13.size();
            final Object[] assignNodes13Array = assignNodes13.elements();
            for (int assignIndex = 0; assignIndex < assignNodes13Size; assignIndex++) {
                GLSLParser.Assignment_expressionContext assign = (GLSLParser.Assignment_expressionContext) assignNodes13Array[assignIndex];
                if (assign.unary_expression() == null) continue;
                final String lhs = assign.unary_expression().getText();
                if (lhs.startsWith("gl_FragData") || lhs.equals("gl_FragColor")) {
                    GlslAstHelpers.deleteStatementContaining(assign);
                }
            }
        });
    }

    private static final Set<String> QUAD_INPUTS = Set.of("iris_Vertex", "iris_MultiTexCoord0");

    private static Set<String> declaredQuadInputs(ObjectArrayList<GLSLParser.Single_declarationContext> decls) {
        final Set<String> out = new ObjectLinkedOpenHashSet<>();
        final var declsSize = decls.size();
        final Object[] declsArray = decls.elements();
        for (int declIndex = 0; declIndex < declsSize; declIndex++) {
            GLSLParser.Single_declarationContext decl = (GLSLParser.Single_declarationContext) declsArray[declIndex];
            if (decl.typeless_declaration() == null || decl.typeless_declaration().IDENTIFIER() == null) continue;
            if (GlslAstHelpers.enclosingOfType(decl, GLSLParser.Function_definitionContext.class) != null) continue;
            final String name = decl.typeless_declaration().IDENTIFIER().getText();
            if (QUAD_INPUTS.contains(name)) out.add(name);
        }
        return out;
    }

    private static boolean definesFunction(GLSLParser.Translation_unitContext root, String name) {
        final var fdefNodes14 = GlslAstHelpers.collectAll(root, GLSLParser.Function_definitionContext.class);
        final var fdefNodes14Size = fdefNodes14.size();
        final Object[] fdefNodes14Array = fdefNodes14.elements();
        for (int fdefIndex = 0; fdefIndex < fdefNodes14Size; fdefIndex++) {
            GLSLParser.Function_definitionContext fdef = (GLSLParser.Function_definitionContext) fdefNodes14Array[fdefIndex];
            final var id = fdef.function_prototype().IDENTIFIER();
            if (id != null && name.equals(id.getText())) return true;
        }
        return false;
    }

    private static String buildComputeOutput(ShaderParser.ParsedShader parsed, RwExtractMode mode, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared, List<VertexInput> chunkInputs, Set<String> quadInputs, ReplayLayout replay) {
        final StringBuilder out = new StringBuilder(8192);
        out.append("// _vg_mode: ").append(modeTag(mode)).append('\n');
        if (mode == RwExtractMode.CHUNK) out.append(inputHeader(chunkInputs)).append('\n');
        if (replay != null) out.append(replay.header());
        out.append("#version 460 core\n");
        for (var directive : parsed.pre().compiler_directive()) {
            var extension = directive.extension_directive();
            if (extension != null && "GL_EXT_null_initializer".equals(extension.extension_name().getText())) {
                out.append("#extension GL_EXT_null_initializer : ").append(extension.behavior().getText()).append('\n');
            }
        }
        switch (mode) {
            case CHUNK -> emitChunkPrelude(out, writtenImages, nonWriteonlyImages, declared, chunkInputs);
            case COMPOSITE_VSH -> emitCompositeVshPrelude(out, writtenImages, nonWriteonlyImages, declared, quadInputs);
            case COMPOSITE_FSH -> emitCompositeFshPrelude(out, writtenImages, nonWriteonlyImages, declared);
            case VERTEX_REPLAY -> emitVertexReplayPrelude(out, writtenImages, nonWriteonlyImages, declared, replay);
        }
        out.append('\n');
        out.append(GlslTransformUtils.getFormattedShader(parsed.full(), ""));
        out.append('\n');
        emitDispatchMain(out, mode, replay != null ? replay.inputs() : chunkInputs, quadInputs);
        return out.toString();
    }

    private static String modeTag(RwExtractMode mode) {
        return switch (mode) {
            case CHUNK -> "chunk";
            case COMPOSITE_VSH -> "composite-vsh";
            case COMPOSITE_FSH -> "composite-fsh";
            case VERTEX_REPLAY -> "vertex-replay";
        };
    }

    private static ObjectArrayList<String> sortedImages(Set<String> writtenImages) {
        final ObjectArrayList<String> sorted = new ObjectArrayList<>(writtenImages);
        Collections.sort(sorted);
        return sorted;
    }

    private static void emitImageDecls(StringBuilder out, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared) {
        final ObjectArrayList<String> sorted = sortedImages(writtenImages);
        final var sortedSize = sorted.size();
        final Object[] sortedArray = sorted.elements();
        for (int i = 0; i < sortedSize; i++) {
            final String name = ((String) sortedArray[i]);
            final ImageDecl d = declared.get(name);
            if (d == null) continue;
            final String format = d.storageFormat();
            final String layoutInner = (format != null) ? "binding = " + i + ", " + format : "binding = " + i;
            final String qualifier = nonWriteonlyImages.contains(name) ? "" : "writeonly ";
            out.append("layout(").append(layoutInner).append(") ").append(qualifier).append("uniform ").append(d.declaration()).append(";\n");
        }
    }

    private static void emitChunkPrelude(StringBuilder out, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared, List<VertexInput> chunkInputs) {
        out.append("layout(local_size_x = 64) in;\n\n");
        emitImageDecls(out, writtenImages, nonWriteonlyImages, declared);
        out.append("\nuniform int _vg_rangeBase;\n");
        out.append("uniform int _vg_rangeCount;\n");
        out.append("uniform int _vg_vertexTotal;\n");
        out.append("uniform int _vg_invocationBase;\n\n");
        out.append("layout(std430, binding = ").append(VG_VBUF_SSBO_BINDING).append(") readonly buffer _VgVbuf { uint data[]; } _vg_vbuf;\n");
        out.append("layout(std430, binding = ").append(VG_RANGES_SSBO_BINDING).append(") readonly buffer _VgRanges { uvec2 r[]; } _vg_ranges;\n\n");
        out.append("vec4 _vg_sink_pos;\n");
        out.append("float _vg_sink_psize;\n");
        out.append("int _vg_id_global;\n");
        out.append("#define gl_Position _vg_sink_pos\n");
        out.append("#define gl_PointSize _vg_sink_psize\n");
        out.append("#define gl_VertexID _vg_id_global\n");
        out.append("#define gl_VertexIndex _vg_id_global\n");
        out.append("#define gl_InstanceID 0\n");
        out.append("#define gl_InstanceIndex 0\n\n");
        out.append("#define _VG_CHUNK_FETCH\n");
        out.append("uniform ivec4 _vg_layout[").append(Math.max(1, chunkInputs.size())).append("];\n");
        out.append(ShaderLoader.getShaderSource("angelica:include/vertex_replay_fetch.glsl")).append('\n');
    }

    private static void emitCompositeVshPrelude(StringBuilder out, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared, Set<String> quadInputs) {
        out.append("layout(local_size_x = 64) in;\n\n");
        emitImageDecls(out, writtenImages, nonWriteonlyImages, declared);
        out.append("\nconst vec4 _vg_quad[4] = vec4[4](\n");
        out.append("    vec4(1.0, 1.0, 0.0, 1.0),\n");
        out.append("    vec4(0.0, 1.0, 0.0, 1.0),\n");
        out.append("    vec4(1.0, 0.0, 0.0, 1.0),\n");
        out.append("    vec4(0.0, 0.0, 0.0, 1.0));\n");
        out.append("vec4 _vg_gl_vertex;\n");
        out.append("int _vg_gl_vertex_id;\n");
        out.append("vec4 _vg_sink_pos;\n");
        out.append("float _vg_sink_psize;\n");
        out.append("float _vg_sink_clip[8];\n");
        out.append("#define gl_Vertex _vg_gl_vertex\n");
        out.append("#define gl_VertexID _vg_gl_vertex_id\n");
        out.append("#define gl_Position _vg_sink_pos\n");
        out.append("#define gl_PointSize _vg_sink_psize\n");
        out.append("#define gl_ClipDistance _vg_sink_clip\n");
        for (String input : quadInputs) out.append("vec4 ").append(input).append(";\n");
    }

    private static void emitVertexReplayPrelude(StringBuilder out, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared, ReplayLayout replay) {
        final List<VertexInput> inputs = replay.inputs();
        out.append("layout(local_size_x = 64) in;\n\n");
        emitImageDecls(out, writtenImages, nonWriteonlyImages, declared);
        for (int i = 0; i < replay.readImages().size(); i++) {
            final ImageDecl d = declared.get(replay.readImages().get(i));
            final String format = d.storageFormat();
            out.append("layout(binding = ").append(writtenImages.size() + i).append(format != null ? ", " + format : "").append(") readonly uniform ")
                .append(d.declaration()).append(";\n");
        }
        out.append('\n');
        for (int i = 0; i < VG_REPLAY_VERTEX_BUFFER_COUNT; i++) {
            out.append("layout(std430, binding = ").append(VG_REPLAY_VERTEX_BUFFER_BINDING + i)
                .append(") readonly buffer _VgVertices").append(i).append(" { uint d[]; } _vg_vertices").append(i).append(";\n");
        }
        out.append("layout(std430, binding = ").append(VG_REPLAY_INDEX_BUFFER_BINDING).append(") readonly buffer _VgIndices { uint d[]; } _vg_indices;\n\n");
        final int slots = Math.max(1, inputs.size());
        out.append("uniform uvec4 _vg_attr[").append(slots).append("];\n");
        out.append("uniform uvec4 _vg_attrDefault[").append(slots).append("];\n");
        out.append("uniform ivec4 _vg_draw;\n");
        out.append("uniform ivec2 _vg_parameters;\n");
        out.append("uniform ivec3 _vg_index;\n");
        out.append("uniform uvec2 _vg_restart;\n");
        out.append("uniform int _vg_invocationBase;\n\n");
        out.append("vec4 _vg_sink_pos;\n");
        out.append("float _vg_sink_psize;\n");
        out.append("float _vg_sink_clip[8];\n");
        out.append("int _vg_vertex_id;\n");
        out.append("int _vg_instance_id;\n");
        out.append("#define gl_Position _vg_sink_pos\n");
        out.append("#define gl_PointSize _vg_sink_psize\n");
        out.append("#define gl_ClipDistance _vg_sink_clip\n");
        out.append("#define gl_VertexID _vg_vertex_id\n");
        out.append("#define gl_VertexIndex _vg_vertex_id\n");
        out.append("#define gl_InstanceID _vg_instance_id\n");
        out.append("#define gl_InstanceIndex int(uint(_vg_instance_id) + uint(_vg_parameters.x))\n");
        for (String suffix : new String[] { "", "ARB" }) {
            out.append("#define gl_BaseVertex").append(suffix).append(" _vg_draw.w\n");
            out.append("#define gl_BaseInstance").append(suffix).append(" _vg_parameters.x\n");
            out.append("#define gl_DrawID").append(suffix).append(" _vg_parameters.y\n");
        }
        out.append('\n');
        for (VertexInput input : inputs) out.append(input.glslType()).append(' ').append(input.name()).append(";\n");
        out.append('\n');
        out.append(ShaderLoader.getShaderSource("angelica:include/vertex_replay_fetch.glsl"));
    }

    private static void emitCompositeFshPrelude(StringBuilder out, Set<String> writtenImages, Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared) {
        out.append("layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;\n\n");
        emitImageDecls(out, writtenImages, nonWriteonlyImages, declared);
        out.append("\nuniform ivec2 _vg_target_size;\n");
        out.append("vec4 _vg_gl_fragcoord_raw;\n");
        out.append("#define gl_FragCoord _vg_gl_fragcoord_raw\n");
    }

    private static void emitDispatchMain(StringBuilder out, RwExtractMode mode, List<VertexInput> inputs, Set<String> quadInputs) {
        out.append("void main() {\n");
        switch (mode) {
            case CHUNK -> {
                out.append("    uint _vg_g = uint(_vg_invocationBase) + gl_GlobalInvocationID.x;\n");
                out.append("    if (_vg_g >= uint(_vg_vertexTotal)) return;\n");
                out.append("    int _vg_lo = _vg_rangeBase;\n");
                out.append("    int _vg_hi = _vg_rangeBase + _vg_rangeCount - 1;\n");
                out.append("    while (_vg_lo < _vg_hi) {\n");
                out.append("        int _vg_mid = (_vg_lo + _vg_hi + 1) >> 1;\n");
                out.append("        if (_vg_ranges.r[_vg_mid].y <= _vg_g) _vg_lo = _vg_mid; else _vg_hi = _vg_mid - 1;\n");
                out.append("    }\n");
                out.append("    int id = int(_vg_ranges.r[_vg_lo].x + (_vg_g - _vg_ranges.r[_vg_lo].y));\n");
                out.append("    _vg_id_global = id;\n");
                emitFetchInputs(out, inputs, "uint(id)", "0u");
                out.append("    _vg_body();\n");
            }
            case COMPOSITE_VSH -> {
                out.append("    uint vid = gl_GlobalInvocationID.x;\n");
                out.append("    if (vid >= 4u) return;\n");
                out.append("    _vg_gl_vertex = _vg_quad[vid];\n");
                for (String input : quadInputs) out.append("    ").append(input).append(" = _vg_quad[vid];\n");
                out.append("    _vg_gl_vertex_id = int(vid);\n");
                out.append("    _vg_body();\n");
            }
            case COMPOSITE_FSH -> {
                out.append("    ivec2 px = ivec2(gl_GlobalInvocationID.xy);\n");
                out.append("    if (px.x >= _vg_target_size.x || px.y >= _vg_target_size.y) return;\n");
                out.append("    _vg_gl_fragcoord_raw = vec4(vec2(px) + 0.5, 0.0, 1.0);\n");
                out.append("    _vg_body();\n");
            }
            case VERTEX_REPLAY -> {
                out.append("    uint _vg_g = uint(_vg_invocationBase) + gl_GlobalInvocationID.x;\n");
                out.append("    uint _vg_count = uint(_vg_draw.y);\n");
                out.append("    if (_vg_count == 0u || _vg_g >= _vg_count * uint(_vg_draw.z)) return;\n");
                out.append("    uint _vg_v = _vg_g % _vg_count;\n");
                out.append("    uint _vg_i = _vg_g / _vg_count;\n");
                out.append("    uint _vg_vertex = uint(_vg_draw.x) + _vg_v;\n");
                out.append("    if (_vg_index.x != 0) {\n");
                out.append("        uint _vg_index_value = _vg_v < uint(_vg_index.z) ? _vg_read(4u, uint(_vg_index.y) + _vg_v * uint(_vg_index.x), uint(_vg_index.x)) : 0u;\n");
                out.append("        if (_vg_restart.x != 0u && _vg_index_value == _vg_restart.y) return;\n");
                out.append("        _vg_vertex = _vg_index_value + uint(_vg_draw.w);\n");
                out.append("    }\n");
                out.append("    _vg_vertex_id = int(_vg_vertex);\n");
                out.append("    _vg_instance_id = int(_vg_i);\n");
                emitFetchInputs(out, inputs, "_vg_vertex", "_vg_i");
                out.append("    _vg_body();\n");
            }
        }
        out.append("}\n");
    }

    private static String fetchFunctionFor(String glslType) {
        if (glslType.startsWith("u")) return "_vg_uint";
        if (glslType.startsWith("i")) return "_vg_int";
        return "_vg_float";
    }

    private static void emitFetchInputs(StringBuilder out, List<VertexInput> inputs, String vertex, String instance) {
        for (int i = 0; i < inputs.size(); i++) {
            VertexInput input = inputs.get(i);
            out.append("    ").append(input.name()).append(" = ").append(input.glslType()).append('(')
                .append(fetchFunctionFor(input.glslType())).append('(').append(i).append("u, ")
                .append(vertex).append(", ").append(instance).append("));\n");
        }
    }
}
