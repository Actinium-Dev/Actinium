package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.coderbot.iris.Iris;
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
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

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

    public record Result(String strippedSource, String computeSource, Set<String> writtenImages, RwExtractMode mode,
                         Set<String> atomicImages, Set<String> writtenBuffers, String rasterVertex) {}

    public record ImageDecl(String name, String glslType, String layoutFormat) {
        private String declaration() {
            return glslType + " " + name;
        }

        private ImageDecl withStorageFormat() {
            final ImageInformation info = activeCustomImages.get(name);
            final InternalTextureFormat format = info == null ? null : info.internalTextureFormat();
            return format == null ? this : new ImageDecl(name, glslType, format.name().toLowerCase(Locale.ROOT));
        }
    }

    private RwImageStoreExtractor() {}

    public static final int VG_VBUF_SSBO_BINDING = 16;
    public static final int VG_FRAGMENT_SSBO_BINDING = 16;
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
        "imageStore", "imageAtomicStore",
        "imageAtomicAdd", "imageAtomicAnd", "imageAtomicOr", "imageAtomicXor",
        "imageAtomicMin", "imageAtomicMax", "imageAtomicExchange", "imageAtomicCompSwap"
    );
    private static final Set<String> TERRAIN_INPUT_NAMES = Set.of("a_PosId", "a_Color", "a_TexCoord", "a_LightCoord",
        "at_midBlock", "at_tangent", "mc_Entity", "mc_midTexCoord", "iris_Vertex", "iris_Normal", "iris_Color",
        "iris_MultiTexCoord0", "iris_MultiTexCoord1");

    private static final Pattern BUFFER_KEYWORD = Pattern.compile("\\bbuffer\\b");

    public static Result tryExtract(String source, PatchShaderType stage, String programName) {
        return tryExtract(source, stage, programName, null);
    }

    public static Result tryExtract(String source, PatchShaderType stage, String programName, RwExtractMode vertexMode) {
        return tryExtract(source, stage, programName, vertexMode, null, false, null);
    }

    public static Result tryExtractCompositeFragment(String source, String vertex, String programName) {
        return tryExtractCompositeFragment(source, vertex, programName, null);
    }

    static Result tryExtractCompositeFragment(String source, String vertex, String programName, Result vertexReplay) {
        return tryExtract(source, PatchShaderType.FRAGMENT, programName, null, vertex, true, vertexReplay);
    }

    private static Result tryExtract(String source, PatchShaderType stage, String programName, RwExtractMode vertexMode,
                                     String vertex, boolean compositeFragment, Result vertexReplay) {
        if (source == null) return null;
        final boolean hasImages = source.contains("imageStore") || source.contains("imageAtomic");
        final boolean hasBuffers = source.contains("buffer") && BUFFER_KEYWORD.matcher(source).find();
        if (!hasImages && !hasBuffers) return null;
        if (stage != PatchShaderType.VERTEX && stage != PatchShaderType.FRAGMENT) return null;

        if (stage == PatchShaderType.VERTEX && vertexMode == RwExtractMode.CHUNK) {
            source = JcppProcessor.glslPreprocessSource(source, List.of());
        }
        final ShaderParser.ParsedShader parsed = GlslTransformUtils.parseShader(source);
        final GLSLParser.Translation_unitContext root = parsed.full();

        final StorageWrites storage;
        try {
            storage = compositeFragment ? StorageWrites.analyzeComposite(root)
                : hasBuffers ? StorageWrites.analyze(root) : StorageWrites.NONE;
        } catch (StorageWrites.DependentWrite dependent) {
            if (stage != PatchShaderType.VERTEX) throw dependent;
            Iris.logger.info("[RwImageStoreExtractor] Keeping {} vertex writes together with raster outputs ({})", programName, dependent.getMessage());
            return null;
        }
        if (!hasImages && storage.isEmpty()) return null;
        final ObjectArrayList<GLSLParser.Single_declarationContext> decls = new ObjectArrayList<>();
        final ObjectArrayList<GLSLParser.Postfix_expressionContext> exprs = new ObjectArrayList<>();
        GlslAstHelpers.collectInto(root,
            new List[] { decls, exprs },
            new Class<?>[] { GLSLParser.Single_declarationContext.class, GLSLParser.Postfix_expressionContext.class });

        final Map<String, ImageDecl> declared = collectImageDecls(root, source, stage);
        if (declared == null) return null;
        final var images = new ImageArguments(root, source, declared.keySet(), exprs);
        final Set<String> writtenImages = images.written;
        final Set<String> atomicImages = images.atomics;
        if (writtenImages.isEmpty() && storage.isEmpty()) return null;
        // SDL runs the intact vertex stage once in compute when its writes can change position or varyings.
        if (stage == PatchShaderType.VERTEX && (storage.readsModifiedField()
            || !Collections.disjoint(images.loaded, writtenImages)
            || images.stores.keySet().stream().anyMatch(call -> !isCallTopLevelStatement(call)))) {
            Iris.logger.info("[RwImageStoreExtractor] Keeping {} vertex reads and writes in one invocation", programName);
            return null;
        }
        // A readable parameter and its actual image must have matching GLSL formats.
        if (!activeCustomImages.isEmpty()) {
            declared.replaceAll((name, image) -> images.requiresDeclaredFormat(name) ? image : image.withStorageFormat());
        }
        Set<String> writtenBuffers = storage.writtenBlocks();

        var vertexData = stage == PatchShaderType.VERTEX && (vertexMode == null || vertexMode == RwExtractMode.CHUNK)
            ? vertexDataDeclaration(root) : null;
        List<VertexInput> inputs = vertexData == null && stage == PatchShaderType.VERTEX && vertexMode != RwExtractMode.COMPOSITE_VSH
            ? collectVertexInputs(decls) : List.of();
        if (vertexMode == null && (vertexData != null || inputs != null && inputs.stream().anyMatch(input -> TERRAIN_INPUT_NAMES.contains(input.name())))) {
            return tryExtract(source, stage, programName, RwExtractMode.CHUNK);
        }
        final RwExtractMode mode = stage == PatchShaderType.FRAGMENT ? RwExtractMode.COMPOSITE_FSH
            : vertexMode == null ? RwExtractMode.COMPOSITE_VSH : vertexMode;
        final Set<String> functions = writtenImages.isEmpty() && mode != RwExtractMode.COMPOSITE_VSH
            ? Set.of() : functionNames(root);
        if (inputs == null) {
            Iris.logger.info("[RwImageStoreExtractor] Preserving {} vertex inputs for compute execution", programName);
            return null;
        }
        boolean dependent = compositeFragment && (storage.dependent() || FragmentResults.requiresImageResults(images, exprs));
        boolean strippedVertex = !dependent && vertexReplay != null;
        var vs = vertex == null ? null : vertexIndex(strippedVertex ? vertexReplay.strippedSource() : vertex);
        var fs = compositeFragment ? new ShaderIndex(root, source) : null;
        boolean capture = vs != null && needsVertexCapture(vs, fs, writtenBuffers, writtenImages);
        if (capture) {
            if (strippedVertex) vs = vertexIndex(vertex);
            writtenBuffers = new ObjectLinkedOpenHashSet<>(writtenBuffers);
            writtenBuffers.addAll(StorageWrites.analyzeComposite(vs.root()).writtenBlocks());
            mergeVertexImages(vs, images, declared);
        }
        final var fragment = dependent || capture ? new FragmentResults(fs, writtenBuffers) : null;
        final String stripped = fragment == null
            ? buildRasterOutputViaSourceSlicing(source, root, images, declared, storage, writtenBuffers, functions)
            : null;
        final Set<String> quadInputs = mode == RwExtractMode.COMPOSITE_VSH ? declaredQuadInputs(decls) : Set.of();
        final boolean injectTransform = mode == RwExtractMode.COMPOSITE_VSH && !functions.contains("iris_ftransform");
        ReplayLayout replay = null;
        Set<String> inputNames = quadInputs;
        List<String> readImages = List.of();
        if (mode == RwExtractMode.VERTEX_REPLAY) {
            readImages = sortedImages(images.raster);
            readImages.removeAll(writtenImages);
            replay = new ReplayLayout(inputs, readImages, replayHeader(inputs, writtenImages, readImages));
            inputNames = new ObjectLinkedOpenHashSet<>();
            for (VertexInput input : inputs) inputNames.add(input.name());
        }

        boolean samples = fs != null && FragmentGradients.usesImplicitLod(fs);
        if (samples && fragment == null) fs = RasterOnlyOutputs.remove(fs, storage, images);
        final var gradients = samples ? new FragmentGradients(fs, storage.assignments()) : null;
        final var quad = vs == null ? null : CompositeVaryings.link(fs, vs, images, capture);
        String rasterVertex = capture ? quad.captureOnce(fragment) : null;
        if (quad != null) applyComputeMutations(quad.vertex(), Set.of(), RwExtractMode.COMPOSITE_VSH, images, declared, null);
        final Transformer tc = computeTransformer(root, images, readImages);
        if (vertexData != null) useReplayVertexBuffer(tc, vertexData, exprs);
        if (gradients != null) gradients.rewrite(tc);
        applyComputeMutations(tc, inputNames, mode, images, declared, fragment);
        if (injectTransform) {
            ShaderTransformer.addIfNotExists(tc, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            ShaderTransformer.addIfNotExists(tc, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
            tc.injectFunction("vec4 iris_ftransform() { return iris_ProjectionMatrix * iris_ModelViewMatrix * gl_Vertex; }");
        }
        final String compute = buildComputeOutput(parsed, mode, writtenImages, images.nonWriteonly, declared, inputs, quadInputs, replay, quad, fragment, gradients);
        return new Result(fragment == null ? stripped : fragment.raster(), compute, writtenImages, mode, atomicImages, writtenBuffers, rasterVertex);
    }

    private static GLSLParser.External_declarationContext vertexDataDeclaration(GLSLParser.Translation_unitContext root) {
        for (var external : root.external_declaration()) {
            var declaration = external.declaration();
            if (declaration == null) continue;
            if (declaration.struct_declaration_list() != null && "_VertexData".equals(declaration.IDENTIFIER(0).getText())
                && ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "buffer")
                && ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "readonly")) {
                var fields = declaration.struct_declaration_list().struct_declaration();
                if (fields.size() == 1 && "_vf_words".equals(fields.get(0).struct_declarator_list()
                        .struct_declarator(0).IDENTIFIER().getText())) return external;
            }
            var list = declaration.init_declarator_list();
            if (list == null) continue;
            var single = list.single_declaration();
            var variable = single.typeless_declaration();
            if (variable != null && variable.IDENTIFIER() != null
                && VertexFetchGenerator.VERTEX_DATA_SAMPLER.equals(variable.IDENTIFIER().getText())
                && "usamplerBuffer".equals(single.fully_specified_type().type_specifier().getText())) return external;
        }
        return null;
    }

    /** The voxelizer binds the current geometry page as an SSBO for both vertex fetch modes. */
    private static void useReplayVertexBuffer(Transformer transformer, GLSLParser.External_declarationContext vertexData,
                                              List<GLSLParser.Postfix_expressionContext> expressions) {
        transformer.mutateTree(root -> root.children.remove(vertexData));
        if (vertexData.declaration().struct_declaration_list() != null) {
            transformer.rename("_vf_words", "_vg_vbuf.data");
            return;
        }
        String sampler = VertexFetchGenerator.VERTEX_DATA_SAMPLER;
        for (var call : expressions) {
            if (!"texelFetch".equals(GlslAstHelpers.extractCallName(call))
                || !sampler.equals(GlslAstHelpers.firstArgIdentifier(call))) continue;
            String word = "_vg_vbuf.data[" + GlslAstHelpers.secondArgText(call) + "]";
            GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet("uvec4(" + word + ", 0u, 0u, 1u)", GLSLParser::postfix_expression));
        }
    }

    private static ShaderIndex vertexIndex(String source) {
        return new ShaderIndex(GlslTransformUtils.parseShader(source).full(), source);
    }

    private static boolean needsVertexCapture(ShaderIndex vs, ShaderIndex fs, Set<String> buffers, Set<String> images) {
        if (RW_CALLS.stream().anyMatch(name -> !vs.callsTo(name).isEmpty())) return true;
        boolean usesBuffers = vs.globalDeclarations().stream().anyMatch(d -> ShaderIndex.hasStorageQualifier(d.type_qualifier(), "buffer"));
        if (usesBuffers && !StorageWrites.analyzeComposite(vs.root()).isEmpty()) return true;
        if (!usesBuffers && vs.callsTo("imageLoad").isEmpty() && vs.callsTo("imageAtomicLoad").isEmpty()) return false;
        return CompositeInterface.readsFragmentWrites(vs, fs, buffers, images);
    }

    private static void mergeVertexImages(ShaderIndex vs, ImageArguments images, Map<String, ImageDecl> declared) {
        var uniforms = collectImageDecls(vs.root(), vs.source(), PatchShaderType.VERTEX);
        if (uniforms == null) throw new IllegalArgumentException("Composite vertex capture requires individually bound images");
        if (uniforms.isEmpty()) return;
        var inputs = new ImageArguments(vs.root(), vs.source(), uniforms.keySet(),
            GlslAstHelpers.collectAll(vs.root(), GLSLParser.Postfix_expressionContext.class));
        images.atomics.addAll(inputs.atomics);
        images.nonWriteonly.addAll(inputs.nonWriteonly);
        images.written.addAll(inputs.written);
        for (var name : inputs.written) {
            var image = uniforms.get(name);
            declared.putIfAbsent(name, inputs.requiresDeclaredFormat(name) ? image : image.withStorageFormat());
        }
    }

    public static Result tryExtractVertexReplay(String source) {
        return tryExtract(source, PatchShaderType.VERTEX, Patch.ATTRIBUTES.name(), RwExtractMode.VERTEX_REPLAY);
    }

    private record ReplayLayout(List<VertexInput> inputs, List<String> readImages, String header) {}

    private static final String REPLAY_INPUTS_HEADER = "// _vg_inputs:";
    private static final String REPLAY_IMAGES_HEADER = "// _vg_images:";
    private static final String REPLAY_READ_IMAGES_HEADER = "// _vg_read_images:";
    private static final String FRAGMENT_WORDS_HEADER = "// _vg_fragment_words:";

    /** Number of uints per pixel in the composite output buffer, excluding the shared viewport header. */
    public static int parseFragmentWords(String computeSource) {
        var words = headerTokens(computeSource, FRAGMENT_WORDS_HEADER);
        return words.isEmpty() ? 0 : Integer.parseInt(words.get(0));
    }

    public static int parseVertexWords(String computeSource) {
        var words = headerTokens(computeSource, FRAGMENT_WORDS_HEADER);
        return words.size() < 2 ? 0 : Integer.parseInt(words.get(1));
    }

    private static StringBuilder inputHeader(List<VertexInput> inputs) {
        final StringBuilder out = new StringBuilder(REPLAY_INPUTS_HEADER);
        for (VertexInput input : inputs) out.append(' ').append(input.name()).append(':').append(input.glslType()).append(':').append(input.location());
        return out;
    }

    private static String replayHeader(List<VertexInput> inputs, Set<String> writtenImages, List<String> readImages) {
        final StringBuilder out = inputHeader(inputs);
        out.append('\n').append(REPLAY_IMAGES_HEADER);
        for (String image : sortedImages(writtenImages)) out.append(' ').append(image);
        out.append('\n').append(REPLAY_READ_IMAGES_HEADER);
        for (String image : readImages) out.append(' ').append(image);
        return out.append('\n').toString();
    }

    /** The images a vertex-replay compute source only reads, in the order of their bindings after the written ones. */
    public static List<String> parseVertexReplayReadImages(String computeSource) {
        return headerTokens(computeSource, REPLAY_READ_IMAGES_HEADER);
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

    private static GLSLParser.Init_declarator_listContext imageUniforms(GLSLParser.External_declarationContext external) {
        if (external.declaration() == null) return null;
        final var list = external.declaration().init_declarator_list();
        if (list == null || list.single_declaration().typeless_declaration() == null) return null;
        final var type = list.single_declaration().fully_specified_type();
        return isImageToken(type.type_specifier().getStart().getType())
            && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform") ? list : null;
    }

    private static Map<String, ImageDecl> collectImageDecls(GLSLParser.Translation_unitContext root, String source, PatchShaderType stage) {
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
                final var array = typeArray != null ? typeArray : variable.array_specifier();
                if (array != null) {
                    // Each replay binding supplies one texture. The prelude precedes the pack's constants.
                    if (constants == null) constants = new ConstantInts(new ShaderIndex(root, source));
                    if (typeArray != null && variable.array_specifier() != null || array.dimension().size() != 1
                        || !Integer.valueOf(1).equals(constants.value(array.dimension(0).constant_expression()))) {
                        if (stage == PatchShaderType.VERTEX) return null;
                        continue;
                    }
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

    private record SourceEdit(int start, int stop, String replacement) {}

    private static String buildRasterOutputViaSourceSlicing(String source, GLSLParser.Translation_unitContext root,
            ImageArguments images, Map<String, ImageDecl> declared,
            StorageWrites storage, Set<String> writtenBuffers, Set<String> functions) {
        final Set<String> writtenImages = images.written;
        final ObjectArrayList<SourceEdit> edits = new ObjectArrayList<>();
        if (!storage.isEmpty()) {
            for (var write : storage.writes()) edits.add(replaceOf(write.statement(), ";"));
            for (var external : root.external_declaration()) {
                var d = external.declaration();
                if (d == null || d.struct_declaration_list() == null || !writtenBuffers.contains(d.IDENTIFIER(0).getText())
                    || !ShaderIndex.hasStorageQualifier(d.type_qualifier(), "buffer")) continue;
                for (var qualifier : d.type_qualifier().single_type_qualifier()) {
                    if (qualifier.storage_qualifier() == null) continue;
                    if ("writeonly".equals(qualifier.getText())) edits.add(replaceOf(qualifier, ""));
                    if ("buffer".equals(qualifier.getText())) edits.add(replaceOf(qualifier, "readonly buffer"));
                }
            }
            if (declared.isEmpty()) return applyEdits(source, edits);
        }
        // Preserve the call and its non-image effects while the raster helper receives a sampled texture.
        for (var parameter : images.parameters.keySet()) {
            if (ShaderIndex.hasStorageQualifier(parameter.type_qualifier(), "writeonly")) {
                for (var qualifier : parameter.type_qualifier().single_type_qualifier()) {
                    if ("writeonly".equals(qualifier.getText())) edits.add(replaceOf(qualifier, "readonly"));
                }
            } else {
                int start = parameter.getStart().getStartIndex();
                edits.add(new SourceEdit(start, start, "readonly "));
            }
        }
        for (var external : root.external_declaration()) {
            final var list = imageUniforms(external);
            if (list == null) continue;
            final var variables = ShaderIndex.declarators(list);
            if (variables.stream().noneMatch(v -> declared.containsKey(v.IDENTIFIER().getText()))) continue;
            final var type = list.single_declaration().fully_specified_type();
            final StringBuilder replacement = new StringBuilder();
            for (var variable : variables) {
                final String name = variable.IDENTIFIER().getText();
                final ImageDecl image = declared.get(name);
                if (image != null && images.raster.contains(name)) {
                    replacement.append(readableQualifiers(type.type_qualifier(), image.layoutFormat(), false))
                        .append(image.declaration()).append(';');
                } else if (!writtenImages.contains(name) && !images.unused.contains(name)) {
                    replacement.append(source, type.getStart().getStartIndex(), type.getStop().getStopIndex() + 1)
                        .append(' ').append(source, variable.getStart().getStartIndex(), variable.getStop().getStopIndex() + 1).append(';');
                }
            }
            edits.add(replaceOf(external, replacement.toString()));
        }
        // An argument with side effects can contain another image atomic. Apply its edit first.
        final NavigableMap<Integer, SourceEdit> stores = new TreeMap<>();
        final var calls = new ObjectArrayList<>(images.stores.keySet());
        calls.sort(Comparator.comparingInt(expr -> -expr.getStart().getStartIndex()));
        for (var expr : calls) {
            final var arguments = GlslAstHelpers.argsOf(expr);
            final var effects = new ObjectArrayList<String>();
            addIndexEffects(source, arguments.get(0), functions, effects, stores);
            for (int i = 1; i < arguments.size(); i++) addEffect(source, arguments.get(i), functions, effects, stores);
            if (!isCallTopLevelStatement(expr)) effects.add(scalarZeroFor(declared.get(images.stores.get(expr)).glslType()));
            stores.put(expr.getStart().getStartIndex(), replaceOf(expr, effects.isEmpty() ? "" : "(" + String.join(", ", effects) + ")"));
        }
        edits.addAll(stores.values());
        return applyEdits(source, edits);
    }

    // Preserve argument evaluation inside the original branch, including index and inout updates.
    private static void addIndexEffects(String source, ParseTree image, Set<String> functions, List<String> effects,
                                        NavigableMap<Integer, SourceEdit> stores) {
        if (image instanceof GLSLParser.Integer_expressionContext index) {
            addEffect(source, index, functions, effects, stores);
            return;
        }
        for (int i = 0; i < image.getChildCount(); i++) addIndexEffects(source, image.getChild(i), functions, effects, stores);
    }

    private static void addEffect(String source, ParserRuleContext argument, Set<String> functions, List<String> effects,
                                  NavigableMap<Integer, SourceEdit> stores) {
        if (mayChangeState(argument, functions)) {
            int start = argument.getStart().getStartIndex();
            int stop = argument.getStop().getStopIndex() + 1;
            effects.add(applyEdits(source, start, stop, stores.subMap(start, true, stop, false).values()));
        }
    }

    private static boolean mayChangeState(ParseTree node, Set<String> functions) {
        if (node instanceof GLSLParser.Assignment_operatorContext) return true;
        if (node instanceof TerminalNode leaf) {
            int token = leaf.getSymbol().getType();
            return token == GLSLLexer.INC_OP || token == GLSLLexer.DEC_OP;
        }
        if (node instanceof GLSLParser.Postfix_expressionContext expr) {
            String name = GlslAstHelpers.extractCallName(expr);
            if (name != null && (functions.contains(name) || switch (name) {
                case "modf", "frexp", "uaddCarry", "usubBorrow", "umulExtended", "imulExtended" -> true;
                default -> false;
            })) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (mayChangeState(node.getChild(i), functions)) return true;
        }
        return false;
    }

    private static SourceEdit replaceOf(ParserRuleContext ctx, String text) {
        return new SourceEdit(ctx.getStart().getStartIndex(), ctx.getStop().getStopIndex() + 1, text);
    }

    private static String applyEdits(String source, ObjectArrayList<SourceEdit> edits) {
        if (edits.isEmpty()) return source;
        edits.sort(Comparator.comparingInt(SourceEdit::start));
        return applyEdits(source, 0, source.length(), edits);
    }

    private static String applyEdits(String source, int start, int stop, Iterable<SourceEdit> edits) {
        final StringBuilder out = new StringBuilder(stop - start);
        int cursor = start;
        for (var e : edits) {
            if (e.start() < cursor) continue;
            out.append(source, cursor, e.start());
            out.append(e.replacement());
            cursor = e.stop();
        }
        if (cursor < stop) out.append(source, cursor, stop);
        return out.toString();
    }

    private static Transformer computeTransformer(GLSLParser.Translation_unitContext root, ImageArguments images, List<String> read) {
        if (!read.isEmpty()) {
            images.parameters.forEach((parameter, writes) -> {
                if (writes) return;
                if (ShaderIndex.hasStorageQualifier(parameter.type_qualifier(), "writeonly")) {
                    for (var qualifier : parameter.type_qualifier().single_type_qualifier()) {
                        if ("writeonly".equals(qualifier.getText())) setFirstTerminal(qualifier, "readonly");
                    }
                } else {
                    setFirstTerminal(parameter, "readonly " + parameter.getStart().getText());
                }
            });
        }
        // Remove entire declarators so a sibling never inherits another image's array suffix.
        for (var external : root.external_declaration()) {
            final var list = imageUniforms(external);
            if (list == null) continue;
            for (var variable : ShaderIndex.declarators(list)) {
                final String name = variable.IDENTIFIER().getText();
                if (images.written.contains(name) || read.contains(name) || images.unused.contains(name)) {
                    GlslAstHelpers.removeGlobalDeclarator(external, list, variable);
                }
            }
        }
        return new Transformer(root);
    }

    private static void applyComputeMutations(Transformer tc, Set<String> chunkAttrsUsed, RwExtractMode mode,
                                              ImageArguments images, Map<String, ImageDecl> declared, FragmentResults fragment) {
        if (fragment != null) fragment.renameBuiltins(tc);
        String initializers = takeNonConstGlobalInitializers(tc, Set.of());
        if (!initializers.isEmpty()) tc.prependMain("{\n" + initializers + "}\n");
        prepareComputeBody(tc, mode, images, declared, fragment);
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
            convertInterfaceBlocks(tc);
            removeQualifierOnlyDeclarations(tc);
            stripInterfaceLayoutQualifiers(tc);
            stripStorageQualifiers(tc, Set.of("in", "out", "varying"));
            removeBuiltinFragOutputWrites(tc);
        }
        stripInterfaceOnlyQualifiers(tc);
    }

    static boolean isCallTopLevelStatement(GLSLParser.Postfix_expressionContext expr) {
        final GLSLParser.StatementContext stmt = GlslAstHelpers.enclosingOfType(expr, GLSLParser.StatementContext.class);
        if (stmt == null) return false;
        return stmt.getText().equals(expr.getText() + ";");
    }

    private static String scalarZeroFor(String glslType) {
        if (glslType.startsWith("iimage")) return "0";
        if (glslType.startsWith("uimage")) return "0u";
        return "0.0";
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

    private static void prepareComputeBody(Transformer t, RwExtractMode mode, ImageArguments images, Map<String, ImageDecl> declared,
                                           FragmentResults fragment) {
        if (mode == RwExtractMode.COMPOSITE_FSH) FragmentDiscard.lower(t, images, declared, fragment);
        t.mutateTree(tree -> {
            for (var function : GlslAstHelpers.collectAll(tree, GLSLParser.Function_definitionContext.class)) {
                final var id = function.function_prototype().IDENTIFIER();
                if (id == null) continue;
                if (!"main".equals(id.getText())) continue;
                if (id.getSymbol() instanceof CommonToken ct) {
                    ct.setText("_vg_body");
                }
                if (mode == RwExtractMode.COMPOSITE_FSH && fragment == null) {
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

    private static Set<String> functionNames(GLSLParser.Translation_unitContext root) {
        final var functions = new ObjectLinkedOpenHashSet<String>();
        for (var external : root.external_declaration()) {
            var definition = external.function_definition();
            if (definition != null) functions.add(definition.function_prototype().IDENTIFIER().getText());
        }
        return functions;
    }

    private static String buildComputeOutput(ShaderParser.ParsedShader parsed, RwExtractMode mode, Set<String> writtenImages,
                                             Set<String> nonWriteonlyImages, Map<String, ImageDecl> declared, List<VertexInput> chunkInputs,
                                             Set<String> quadInputs, ReplayLayout replay, CompositeVaryings quad, FragmentResults fragment,
                                             FragmentGradients gradients) {
        final StringBuilder out = new StringBuilder(8192);
        out.append("// _vg_mode: ").append(modeTag(mode)).append('\n');
        if (mode == RwExtractMode.CHUNK) out.append(inputHeader(chunkInputs)).append('\n');
        if (replay != null) out.append(replay.header());
        if (fragment != null) out.append(FRAGMENT_WORDS_HEADER).append(' ').append(fragment.words()).append(' ').append(fragment.vertexWords()).append('\n');
        out.append("#version 460 core\n");
        for (var directive : parsed.pre().compiler_directive()) {
            var extension = directive.extension_directive();
            if (extension == null) continue;
            String name = extension.extension_name().getText();
            if (name.equals("GL_EXT_null_initializer") || name.equals("GL_KHR_memory_scope_semantics")
                || name.equals("GL_EXT_shader_image_load_formatted")) {
                out.append("#extension ").append(name).append(" : ").append(extension.behavior().getText()).append('\n');
            }
        }
        switch (mode) {
            case CHUNK -> emitChunkPrelude(out, writtenImages, nonWriteonlyImages, declared, chunkInputs);
            case COMPOSITE_VSH -> emitCompositeVshPrelude(out, writtenImages, nonWriteonlyImages, declared, quadInputs);
            case COMPOSITE_FSH -> emitCompositeFshPrelude(out, writtenImages, nonWriteonlyImages, declared);
            case VERTEX_REPLAY -> emitVertexReplayPrelude(out, writtenImages, nonWriteonlyImages, declared, replay);
        }
        out.append('\n');
        if (fragment != null) out.append(fragment.buffer(false));
        out.append(GlslTransformUtils.getFormattedShader(parsed.full(), ""));
        out.append('\n');
        if (quad != null) quad.emit(out);
        emitDispatchMain(out, mode, replay != null ? replay.inputs() : chunkInputs, quadInputs, quad, fragment, gradients);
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
            final String format = d.layoutFormat();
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
        if (chunkInputs.isEmpty()) return;
        out.append("#define _VG_CHUNK_FETCH\n");
        out.append("uniform ivec4 _vg_layout[").append(chunkInputs.size()).append("];\n");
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
            final String format = d.layoutFormat();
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
        out.append("uniform ivec2 _vg_viewport_origin;\n");
        out.append("uniform ivec2 _vg_viewport_end;\n");
        out.append("vec4 _vg_gl_fragcoord_raw;\n");
        out.append("#define gl_FragCoord _vg_gl_fragcoord_raw\n");
    }

    private static void emitDispatchMain(StringBuilder out, RwExtractMode mode, List<VertexInput> inputs, Set<String> quadInputs,
                                         CompositeVaryings quad, FragmentResults fragment, FragmentGradients gradients) {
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
                if (quad != null) quad.capture(out);
                if (fragment != null) fragment.writeViewport(out);
                out.append("    ivec2 _vg_pixel = ivec2(gl_GlobalInvocationID.xy) + max(_vg_viewport_origin, ivec2(0));\n");
                out.append("    if (any(greaterThanEqual(_vg_pixel, _vg_viewport_end))) return;\n");
                if (fragment != null) fragment.beginPixel(out);
                if (gradients != null) gradients.begin(out);
                out.append("    ivec2 px = _vg_pixel - _vg_viewport_origin;\n");
                out.append("    _vg_gl_fragcoord_raw = vec4(vec2(_vg_pixel) + 0.5, 0.5, 1.0);\n");
                if (quad != null) quad.interpolate(out, gradients);
                if (gradients != null) gradients.verify();
                out.append("    _vg_body();\n");
                if (fragment != null) fragment.store(out);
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
