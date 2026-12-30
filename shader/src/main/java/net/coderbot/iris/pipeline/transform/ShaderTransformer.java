package net.coderbot.iris.pipeline.transform;

import com.google.common.base.Stopwatch;
import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.AdaptiveShadowBoundsStats;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.ComputeParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNodeImpl;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser.parseShader;

public class ShaderTransformer {
    private static final Pattern versionPattern = Pattern.compile("#version[ \\t]+(\\d+)(?:[ \\t]+(core|compatibility|es)\\b)?");

    // Track logged negotiations to avoid spam - cleared on shader pack reload
    private static final Set<String> loggedNegotiations = new ObjectOpenHashSet<>();

    static boolean canEmitImageOps() {
        return RenderSystem.supportsImageLoadStore() && RenderSystem.getMaxShaderSourceVersion() >= 420;
    }

    static void clearSessionState() {
        loggedNegotiations.clear();
    }


    private record VersionRequirement(String keyword, int minVersion, BooleanSupplier supported) {}


    private static final VersionRequirement[] VERSION_REQUIREMENTS = {
        new VersionRequirement("std430", 430, RenderSystem::supportsSSBO),
        new VersionRequirement("iimage", 420, RenderSystem::supportsImageLoadStore),
        new VersionRequirement("uimage", 420, RenderSystem::supportsImageLoadStore),
        new VersionRequirement("imageLoad", 420, RenderSystem::supportsImageLoadStore),
        new VersionRequirement("imageStore", 420, RenderSystem::supportsImageLoadStore),

        new VersionRequirement("uint", 130, () -> RenderSystem.getMaxShaderSourceVersion() >= 130),
        new VersionRequirement("uvec2", 130, () -> RenderSystem.getMaxShaderSourceVersion() >= 130),
        new VersionRequirement("uvec3", 130, () -> RenderSystem.getMaxShaderSourceVersion() >= 130),
        new VersionRequirement("uvec4", 130, () -> RenderSystem.getMaxShaderSourceVersion() >= 130),
        new VersionRequirement("flat", 130, () -> RenderSystem.getMaxShaderSourceVersion() >= 130),
    };


    record NegotiationResult(int targetVersion, String profile, String error) {
        static NegotiationResult error(String message) {
            return new NegotiationResult(-1, "", message);
        }

        static NegotiationResult noop(int version, String profile) {
            return new NegotiationResult(version, profile, null);
        }

        boolean isError() { return error != null; }
    }

    private static int getStageMinimumVersion(PatchShaderType stage) {
        return switch (stage) {
            case COMPUTE -> 330;
            case TESS_CONTROL, TESS_EVAL -> useTessellationExtension() ? 330 : 400;
            case GEOMETRY -> 330;
            default -> 330;
        };
    }

    private static boolean useTessellationExtension() {
        return RenderSystem.getMaxShaderSourceVersion() < 400 && RenderSystem.supportsTesselation();
    }

    static NegotiationResult negotiateVersion(int effectiveVersion, PatchShaderType stage) {
        final int maxGlsl = RenderSystem.getMaxShaderSourceVersion();

        if (effectiveVersion <= maxGlsl) {
            return NegotiationResult.noop(effectiveVersion, effectiveVersion >= 150 ? "core" : "");
        }

        final int stageMin = getStageMinimumVersion(stage);
        if (maxGlsl < stageMin) {
            return NegotiationResult.error("Hardware GLSL " + maxGlsl + " below stage minimum " + stageMin + " for " + stage.name());
        }

        return NegotiationResult.error("Shader requires GLSL " + effectiveVersion + " but hardware max is " + maxGlsl);
    }

    private static Pattern hoistPattern;
    private static Object2IntMap<String> keywordToVersion;
    private static int maxSupportedHoistVersion;

    public static void init() {
        final StringBuilder patternBuilder = new StringBuilder();
        final Object2IntOpenHashMap<String> versionMap = new Object2IntOpenHashMap<>();
        int maxVersion = 0;

        for (VersionRequirement req : VERSION_REQUIREMENTS) {
            if (req.supported.getAsBoolean()) {
                if (!patternBuilder.isEmpty()) patternBuilder.append('|');

                patternBuilder.append("\\b").append(Pattern.quote(req.keyword)).append(req.keyword.endsWith("image") ? "\\w*\\b" : "\\b");
                versionMap.put(req.keyword, req.minVersion);
                maxVersion = Math.max(maxVersion, req.minVersion);
            }
        }

        if (!patternBuilder.isEmpty()) {
            hoistPattern = Pattern.compile(patternBuilder.toString());
            keywordToVersion = versionMap;
        }
        maxSupportedHoistVersion = maxVersion;

        Iris.logger.info("Shader version hoisting: {} feature(s) GLSL {}", versionMap.size(), maxVersion > 0 ? maxVersion : "N/A");
    }

    private static int getRequiredVersion(String shaderSource, int declaredVersion) {
        if (hoistPattern == null || declaredVersion >= maxSupportedHoistVersion) {
            return declaredVersion;
        }

        final Matcher m = hoistPattern.matcher(shaderSource);
        int required = declaredVersion;
        while (m.find()) {
            final int ver = keywordToVersion.getInt(m.group().startsWith("iimage") ? "iimage" : m.group().startsWith("uimage") ? "uimage" : m.group());
            if (ver > required) {
                required = ver;
                if (required >= maxSupportedHoistVersion) break;
            }
        }
        return required;
    }

    static <P extends Parameters> Map<PatchShaderType, String> transform(@Nullable String name, String vertex, String geometry, String tessControl,
                                                                         String tessEval, String fragment, P parameters,
                                                                         Map<String, InternalTextureFormat> glesImageFormats) {
        if (vertex == null && geometry == null && tessControl == null && tessEval == null && fragment == null) {
            return null;
        }

        final EnumMap<PatchShaderType, String> inputs = new EnumMap<>(PatchShaderType.class);
        inputs.put(PatchShaderType.VERTEX, vertex);
        inputs.put(PatchShaderType.GEOMETRY, geometry);
        inputs.put(PatchShaderType.TESS_CONTROL, tessControl);
        inputs.put(PatchShaderType.TESS_EVAL, tessEval);
        inputs.put(PatchShaderType.FRAGMENT, fragment);
        try {
            return transformInternal(inputs, parameters.patch, parameters, glesImageFormats);
        } catch (RuntimeException error) {
            if (name == null) throw error;
            String file = parameters.type == null ? name : parameters.type.fileName(name);
            throw ShaderCompileException.wrap(file, error);
        } finally {
            parameters.type = null;
        }
    }

    // The GLSL parser omits the statement list for an empty main, but the transformer inserts into it.
    private static void prepareMainBody(GLSLParser.Translation_unitContext tree) {
        if (tree.children == null) return;
        for (var child : tree.children) {
            if (!(child instanceof GLSLParser.External_declarationContext external)) continue;
            var function = external.function_definition();
            if (function == null || !"main".equals(function.function_prototype().IDENTIFIER().getText())) continue;
            var body = function.compound_statement_no_new_scope();
            if (body.statement_list() == null) {
                var statements = new GLSLParser.Statement_listContext(body, -1);
                statements.children = new ArrayList<>();
                body.children.add(1, statements);
            }
            return;
        }
    }

    public static <P extends Parameters> Map<PatchShaderType, String> transformCompute(String compute, P parameters) {
        if (compute == null) {
            return null;
        }

        try {
            return transformComputeInternal(compute, parameters.patch, parameters);
        } finally {
            parameters.type = null;
        }
    }

    private static <P extends Parameters> Map<PatchShaderType, String> transformComputeInternal(String compute, Patch patchType, P parameters) {
        final EnumMap<PatchShaderType, String> result = new EnumMap<>(PatchShaderType.class);

        final Stopwatch watch = Stopwatch.createStarted();

        parameters.type = ShaderType.COMPUTE;

        final Matcher matcher = versionPattern.matcher(compute);
        if (!matcher.find()) {
            throw new IllegalArgumentException("No #version directive found in compute shader source code!");
        }

        String versionString = matcher.group(1);
        int versionInt = Integer.parseInt(versionString);

        final int requiredVersion = getRequiredVersion(compute, versionInt);
        if (requiredVersion > versionInt) {
            Iris.logger.debug("Compute shader requires GLSL {} for detected features, hoisting from {}", requiredVersion, versionInt);
            versionInt = requiredVersion;
            versionString = String.valueOf(versionInt);
        }

        if (versionInt < 330) {
            versionString = "330";
            versionInt = 330;
        }

        final NegotiationResult negotiation = negotiateVersion(versionInt, PatchShaderType.COMPUTE);
        if (negotiation.isError()) {
            throw new RuntimeException("Compute shader version negotiation failed: " + negotiation.error());
        }
        if (negotiation.targetVersion() != versionInt) {
            Iris.logger.debug("Negotiated compute shader from GLSL {} to {}", versionInt, negotiation.targetVersion());
            versionInt = negotiation.targetVersion();
            versionString = String.valueOf(versionInt);
        }

        final String profileString = "#version " + versionString + " core\n";

        String input = GlslTransformUtils.replaceTexture(GlslTransformUtils.protectUserNames(compute));
        input = GlslTransformUtils.renameReservedWords(input, versionInt);

        final var parsedShader = GlslTransformUtils.parseShader(input);
        prepareMainBody(parsedShader.full());
        final var transformer = new Transformer(parsedShader.full());

        if (GlintTransformer.mentionsGlint(input)) GlintTransformer.transform(transformer, PatchShaderType.COMPUTE, null);
        doTransform(transformer, patchType, parameters, versionInt);

        final EnumMap<PatchShaderType, Transformer> computeTypes = new EnumMap<>(PatchShaderType.class);
        computeTypes.put(PatchShaderType.COMPUTE, transformer);
        if (canEmitImageOps()) {
            SamplerToStorageImageRewriter.transformGrouped(computeTypes, parameters);
        }
        if (parameters instanceof ComputeParameters computeParameters) {
            if (RenderSystem.isGLES()) {
                StorageImageLayouts.prepareGlesImages(computeTypes.values(), computeParameters.getColorImageFormats());
            } else {
                StorageImageLayouts.addFormats(transformer, computeParameters.getColorImageFormats());
            }
        }
        if (RenderSystem.requiresLocalZeroInit()) {
            LocalZeroInitTransformer.transformGrouped(computeTypes);
        }

        final var extensions = versionPattern.matcher(GlslTransformUtils.getFormattedShader(parsedShader.pre(), "")).replaceFirst("").trim();

        final String finalHeader = profileString + (extensions.isEmpty() ? "" : "\n" + GlslTransformUtils.restorePreprocessorNames(extensions));
        final StringBuilder formattedShaderBuilder = new StringBuilder();

        transformer.mutateTree(tree -> {
            GlslTransformUtils.restoreReservedWordsInTree(tree);
            formattedShaderBuilder.append(GlslTransformUtils.getFormattedShader(tree, finalHeader));
        });

        String formattedShader = hoistTransformedVersion(GlslTransformUtils.restoreUserNames(formattedShaderBuilder.toString()), parameters.type);

        result.put(PatchShaderType.COMPUTE, formattedShader);

        watch.stop();
        Iris.logger.info("[Load #{}] Transformed compute shader for {} in {}", Iris.getShaderPackLoadId(), patchType.name(), watch);
        return result;
    }

    private static <P extends Parameters> Map<PatchShaderType, String> transformInternal(EnumMap<PatchShaderType, String> inputs,
                                                                                          Patch patchType, P parameters,
                                                                                          Map<String, InternalTextureFormat> glesImageFormats) {
         final EnumMap<PatchShaderType, String> result = new EnumMap<>(PatchShaderType.class);
         final EnumMap<PatchShaderType, Transformer> types = new EnumMap<>(PatchShaderType.class);
         final EnumMap<PatchShaderType, String> prepatched = new EnumMap<>(PatchShaderType.class);
        final boolean hasIntermediateStages = inputs.get(PatchShaderType.GEOMETRY) != null || inputs.get(PatchShaderType.TESS_EVAL) != null;

        final Stopwatch watch = Stopwatch.createStarted();

        GlintTransformer glint = GlintTransformer.forProgram(inputs, parameters);
        for (PatchShaderType type : PatchShaderType.VALUES) {
            parameters.type = type.glShaderType;
            if (inputs.get(type) == null) {
                continue;
            }

            String input = inputs.get(type);

            final Matcher matcher = versionPattern.matcher(input);
            if (!matcher.find()) {
                throw new IllegalArgumentException("No #version directive found in source code!");
            }

            String versionString = matcher.group(1);
            if (versionString == null) {
                continue;
            }

            int versionInt = Integer.parseInt(versionString);
            final boolean coreInputs = CoreProfileTransformer.applies(versionInt, matcher.group(2), parameters);

            // The terrain header contributes unsigned types before it is injected.
            String scanSource = (patchType == Patch.CELERITAS_TERRAIN && type == PatchShaderType.VERTEX) ? input + computeCeleritasHeader() : input;
            if (type == PatchShaderType.FRAGMENT
                && AdaptiveShadowBoundsStats.isInstrumentationEnabled()
                && AdaptiveShadowBoundsTransformer.mayInjectRuntimeStats(input)) {
                scanSource += "\n" + AdaptiveShadowBoundsStats.shaderVersionMarker();
            }
            final int requiredVersion = getRequiredVersion(scanSource, versionInt);
            if (requiredVersion > versionInt) {
                Iris.logger.debug("Shader requires GLSL {} for detected features, hoisting from {}", requiredVersion, versionInt);
                versionInt = requiredVersion;
                versionString = String.valueOf(versionInt);
            }

            final int stageMin = type == PatchShaderType.VERTEX && parameters instanceof AttributeParameters attributes
                && attributes.instancing.usesVertexStorage() ? 430 : getStageMinimumVersion(type);
            if (versionInt < stageMin) {
                versionInt = stageMin;
                versionString = String.valueOf(versionInt);
            }

            final NegotiationResult negotiation = negotiateVersion(versionInt, type);
            if (negotiation.isError()) {
                throw new RuntimeException("Shader version negotiation failed for " + type.name() + ": " + negotiation.error());
            }

            final boolean tessellation = type == PatchShaderType.TESS_CONTROL || type == PatchShaderType.TESS_EVAL;
            final String profileString = "#version " + versionString + " core\n"
                + (tessellation && useTessellationExtension() ? "#extension GL_ARB_tessellation_shader : require\n" : "");

            input = GlslTransformUtils.replaceTexture(GlslTransformUtils.protectUserNames(input));
            input = GlslTransformUtils.renameReservedWords(input, versionInt);
            input = CompatShaderTransformer.fixupQualifiers(input, parameters.type == ShaderType.FRAGMENT);
            if (patchType == Patch.COMPOSITE && parameters.type == ShaderType.FRAGMENT) {
                input = CompatibilityTransformer.patchCaveSkyholeClouds(input);
                input = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(input);
            }
            if (parameters.type == ShaderType.FRAGMENT) {
                input = CompatibilityTransformer.patchCloudMovementTime(input);
            }

            final var parsedShader = GlslTransformUtils.parseShader(input);
            prepareMainBody(parsedShader.full());
            CoreProfileTransformer.transform(input, parsedShader.full(), parameters, coreInputs);
            final var transformer = new Transformer(parsedShader.full());

            boolean patchGlint = glint != null || GlintTransformer.mentionsGlint(input);
            if (patchGlint && type != PatchShaderType.GEOMETRY) GlintTransformer.transform(transformer, type, glint);
            doTransform(transformer, patchType, parameters, versionInt);
            // Insert EmitVertex forwarding after dead function removal, which only indexes the original calls.
            if (patchGlint && type == PatchShaderType.GEOMETRY) GlintTransformer.transform(transformer, type, glint);

            final var extensions = versionPattern.matcher(GlslTransformUtils.getFormattedShader(parsedShader.pre(), "")).replaceFirst("").trim();

            // The insertion point may have been removed when pruning unused functions.
            types.put(type, patchType == Patch.DH_TERRAIN || hasIntermediateStages ? new Transformer(parsedShader.full()) : transformer);
            prepatched.put(type, profileString + (extensions.isEmpty() ? "" : "\n" + GlslTransformUtils.restorePreprocessorNames(extensions)));
        }
        // Cross-stage failures belong to the program as a whole.
        parameters.type = null;
        String vertex = inputs.get(PatchShaderType.VERTEX);
        if (vertex != null && vertex.contains("gl_TexCoord")) VaryingTransformer.connectTextureCoords(types);
        if (hasIntermediateStages) VaryingTransformer.connectLegacyInputs(types);
        if (parameters instanceof AttributeParameters attributes && attributes.hasGeometry) {
            EntityPatcher.connectGeometry(types, attributes);
        }
        CompatibilityTransformer.transformGrouped(types, parameters);
        if (patchType == Patch.DH_TERRAIN) {
            DHTerrainTransformer.connectTextureInputs(types);
        }
        if (RenderSystem.requiresSamplerAliasDedup()) {
            SamplerAliasDeduplicator.transformGrouped(types, patchType);
        }
        if (canEmitImageOps()) {
            SamplerToStorageImageRewriter.transformGrouped(types, parameters);
        }
        if (RenderSystem.isGLES()) StorageImageLayouts.prepareGlesImages(types.values(), glesImageFormats);
        if (RenderSystem.requiresLocalZeroInit()) {
            LocalZeroInitTransformer.transformGrouped(types);
        }
        for (var entry : types.entrySet()) {
            final PatchShaderType shaderType = entry.getKey();
            parameters.type = shaderType.glShaderType;
            final Transformer transformer = entry.getValue();
            String header = prepatched.get(shaderType);

            if (patchType == Patch.CELERITAS_TERRAIN && shaderType == PatchShaderType.VERTEX) {
                header += computeCeleritasHeader();
            }

            final String finalHeader = header;
            final StringBuilder formattedShaderBuilder = new StringBuilder();

            transformer.mutateTree(tree -> {
                GlslTransformUtils.restoreReservedWordsInTree(tree);
                formattedShaderBuilder.append(GlslTransformUtils.getFormattedShader(tree, finalHeader));
            });

            String formattedShader = hoistTransformedVersion(GlslTransformUtils.restoreUserNames(formattedShaderBuilder.toString()), shaderType.glShaderType);

            result.put(shaderType, formattedShader);
        }
        parameters.type = null;
        if (!RenderSystem.supportsGraphicsStageStorageWrites()) {
            extractRwImageStores(result, patchType, RwImageStoreExtractor::supportsAtomics);
        }
        watch.stop();
        Iris.logger.info("[Load #{}] Transformed shader for {} in {}", Iris.getShaderPackLoadId(), patchType.name(), watch);
        return result;
    }

    private static String hoistTransformedVersion(String source, ShaderType stage) {
        final Matcher version = versionPattern.matcher(source);
        if (!version.find()) throw new IllegalArgumentException("Transformed shader has no version directive");
        final int declared = Integer.parseInt(version.group(1));
        final int required = getRequiredVersion(source, declared);
        if (required <= declared) return source;
        final NegotiationResult negotiation = negotiateVersion(required, PatchShaderType.fromGlShaderType(stage)[0]);
        if (negotiation.isError()) throw new IllegalStateException(negotiation.error());
        return version.replaceFirst("#version " + required + " core");
    }

    static void extractRwImageStores(EnumMap<PatchShaderType, String> result, Patch patchType, Predicate<String> imageAtomics) {
        if (result.containsKey(PatchShaderType.COMPUTE)) return;
        // SDL executes the original vertex shader in compute before tessellation or geometry expansion.
        String vertex = result.containsKey(PatchShaderType.GEOMETRY) || result.containsKey(PatchShaderType.TESS_EVAL)
            ? null : result.get(PatchShaderType.VERTEX);
        if (patchType == Patch.ATTRIBUTES) {
            extractVertexReplay(result, vertex, imageAtomics);
            return;
        }

        final String fsh = result.get(PatchShaderType.FRAGMENT);
        final RwImageStoreExtractor.RwExtractMode vertexMode = switch (patchType) {
            case CELERITAS_TERRAIN -> RwImageStoreExtractor.RwExtractMode.CHUNK;
            case COMPOSITE -> RwImageStoreExtractor.RwExtractMode.COMPOSITE_VSH;
            default -> null;
        };
        final RwImageStoreExtractor.Result vshResult = vertex != null ? RwImageStoreExtractor.tryExtract(vertex, PatchShaderType.VERTEX, patchType.name(), vertexMode) : null;
        final RwImageStoreExtractor.Result fshResult = (fsh != null) ? RwImageStoreExtractor.tryExtract(fsh, PatchShaderType.FRAGMENT, patchType.name()) : null;

        if (vshResult != null && fshResult != null) {
            throw new IllegalArgumentException("Program " + patchType.name() + " needs both vertex and fragment storage write replays");
        }
        final RwImageStoreExtractor.Result extracted = vshResult != null ? vshResult : fshResult;
        if (extracted == null) return;
        final PatchShaderType stage = vshResult != null ? PatchShaderType.VERTEX : PatchShaderType.FRAGMENT;
        if (!extracted.writtenBuffers().isEmpty() && patchType != Patch.COMPOSITE
            && (patchType != Patch.CELERITAS_TERRAIN || stage != PatchShaderType.VERTEX)) {
            throw new IllegalArgumentException("Cannot replay " + patchType + " " + stage + " SSBO writes to " + extracted.writtenBuffers());
        }
        result.put(stage, extracted.strippedSource());
        if (patchType != Patch.COMPOSITE && patchType != Patch.CELERITAS_TERRAIN) {
            Iris.logger.info("[RwImageStoreExtractor] Dropped image writes from {} (written={})", patchType.name(), extracted.writtenImages());
        } else if (needsUnsupportedAtomics(extracted, imageAtomics)) {
            Iris.logger.info("[RwImageStoreExtractor] Dropped image writes from {}, they need image atomics this backend cannot run (written={})", patchType.name(), extracted.writtenImages());
        } else {
            result.put(PatchShaderType.COMPUTE, extracted.computeSource());
            Iris.logger.info("[RwImageStoreExtractor] Extracted compute pre-pass for {} (mode={}, images={}, buffers={})",
                patchType.name(), extracted.mode(), extracted.writtenImages(), extracted.writtenBuffers());
        }
    }

    private static boolean needsUnsupportedAtomics(RwImageStoreExtractor.Result extracted, Predicate<String> imageAtomics) {
        if (extracted.atomicImages().stream().allMatch(imageAtomics)) return false;
        if (!extracted.writtenBuffers().isEmpty()) {
            throw new IllegalArgumentException("SSBO writes to " + extracted.writtenBuffers()
                + " require unsupported image atomics on " + extracted.atomicImages());
        }
        return true;
    }

    private static void extractVertexReplay(EnumMap<PatchShaderType, String> result, String vertex, Predicate<String> imageAtomics) {
        final String fsh = result.get(PatchShaderType.FRAGMENT);
        final RwImageStoreExtractor.Result fshResult = (fsh != null) ? RwImageStoreExtractor.tryExtract(fsh, PatchShaderType.FRAGMENT, Patch.ATTRIBUTES.name()) : null;
        if (fshResult != null) {
            if (!fshResult.writtenBuffers().isEmpty()) {
                throw new IllegalArgumentException("Cannot replay per-fragment SSBO writes to " + fshResult.writtenBuffers() + " without raster coverage");
            }
            result.put(PatchShaderType.FRAGMENT, fshResult.strippedSource());
            Iris.logger.info("[RwImageStoreExtractor] Dropped fragment image writes from ATTRIBUTES (written={})", fshResult.writtenImages());
        }

        final RwImageStoreExtractor.Result vshResult = vertex != null ? RwImageStoreExtractor.tryExtractVertexReplay(vertex) : null;
        if (vshResult == null) return;
        result.put(PatchShaderType.VERTEX, vshResult.strippedSource());
        if (vshResult.computeSource() == null) {
            Iris.logger.info("[RwImageStoreExtractor] Dropped vertex image writes from ATTRIBUTES, an input cannot be replayed (written={})", vshResult.writtenImages());
            return;
        }
        if (needsUnsupportedAtomics(vshResult, imageAtomics)) {
            Iris.logger.info("[RwImageStoreExtractor] Dropped vertex image writes from ATTRIBUTES, they need image atomics this backend cannot run (written={})", vshResult.writtenImages());
            return;
        }
        result.put(PatchShaderType.COMPUTE, vshResult.computeSource());
        Iris.logger.info("[RwImageStoreExtractor] Extracted vertex replay for ATTRIBUTES (images={}, buffers={})",
            vshResult.writtenImages(), vshResult.writtenBuffers());
    }

    private static void doTransform(Transformer transformer, Patch patchType, Parameters parameters, int versionInt) {
        switch (patchType) {
            case CELERITAS_TERRAIN:
                patchMultiTexCoord3(transformer, parameters);
                CeleritasTransformer.transform(transformer, parameters, versionInt);
                if (parameters.type == ShaderType.VERTEX) {
                    replaceMidTexCoord(transformer, ExtendedChunkVertexType.MID_TEX_SCALE);
                    replaceMCEntity(transformer, parameters);
                    applyIntelHd4000Workaround(transformer);
                    if (transformer.findQualifiers(GLSLLexer.UNIFORM).containsKey("iris_ChunkFade")) {
                        String initializers = takeVertexInitializers(transformer, Set.of());
                        transformer.prependMain("{ _celeritas_init();\n" + initializers + "}");
                    }
                }
                break;
            case COMPOSITE:
                CompositeDepthTransformer.transform(transformer, parameters, versionInt);
                break;
            case ATTRIBUTES:
                AttributeTransformer.transform(transformer, (AttributeParameters) parameters, versionInt);
                break;
            case COMPUTE:
                ComputeTransformer.transform(transformer, parameters, versionInt);
                break;
            case DH_TERRAIN:
                DHTerrainTransformer.transform(transformer, parameters, versionInt);
                break;
            case DH_GENERIC:
                DHGenericTransformer.transform(transformer, parameters, versionInt);
                break;
            default:
                throw new IllegalStateException("Unknown patch type: " + patchType.name());
        }
        TextureTransformer.transform(transformer, parameters);
        CompatibilityTransformer.transformEach(transformer, parameters);
    }

    public static void applyIntelHd4000Workaround(Transformer transformer) {
        transformer.renameFunctionCall("ftransform", "iris_ftransform");
    }

    public static void patchMultiTexCoord3(Transformer transformer, Parameters parameters) {
        if (parameters.type != ShaderType.VERTEX || !transformer.containsCall("gl_MultiTexCoord3")) return;
        final int midType = transformer.findType("mc_midTexCoord");
        if (midType == 0) {
            transformer.rename("gl_MultiTexCoord3", "mc_midTexCoord");
            transformer.injectVariable("in vec4 mc_midTexCoord;");
            return;
        }
        final String alias = switch (midType) {
            case GLSLLexer.VEC2 -> "vec4(mc_midTexCoord, 0.0, 1.0)";
            case GLSLLexer.VEC3 -> "vec4(mc_midTexCoord, 1.0)";
            case GLSLLexer.VEC4 -> "mc_midTexCoord";
            default -> throw new IllegalStateException("Unsupported mc_midTexCoord type token " + midType + " for its legacy alias");
        };
        transformer.replaceExpression("gl_MultiTexCoord3", alias);
    }

    public static void replaceMidTexCoord(Transformer transformer, float textureScale) {
        final int type = transformer.findType("mc_midTexCoord");
        if (type != 0) {
            transformer.removeVariable("mc_midTexCoord");
        }
        transformer.replaceExpression("mc_midTexCoord", "iris_MidTex");
        switch (type) {
            case 0:
                return;
            case GLSLLexer.BOOL:
                return;
            case GLSLLexer.FLOAT:
                transformer.injectFunction("float iris_MidTex = (mc_midTexCoord.x * " + textureScale + ").x;"); //TODO go back to variable if order is fixed
                break;
            case GLSLLexer.VEC2:
                transformer.injectFunction("vec2 iris_MidTex = (mc_midTexCoord.xy * " + textureScale + ").xy;");
                break;
            case GLSLLexer.VEC3:
                transformer.injectFunction("vec3 iris_MidTex = vec3(mc_midTexCoord.xy * " + textureScale + ", 0.0);");
                break;
            case GLSLLexer.VEC4:
                transformer.injectFunction("vec4 iris_MidTex = vec4(mc_midTexCoord.xy * " + textureScale + ", 0.0, 1.0);");
                break;
            default:

        }

        transformer.injectVariable("in vec2 mc_midTexCoord;"); //TODO why is this inserted oddly?

    }

    /**
     * Replaces shader-declared mc_Entity (vec2/ivec2/float/int/etc.) with upstream-compatible unpacking
     * from a single uint attribute. The uint is packed as ((blockId + 1) << 1) | (renderType & 1).
     */
    public static void replaceMCEntity(Transformer transformer, Parameters parameters) {
        if (parameters.type != ShaderType.VERTEX) return;

        final int type = transformer.findType("mc_Entity");
        if (type != 0) {
            transformer.removeVariable("mc_Entity");
        }
        transformer.replaceExpression("mc_Entity", "iris_Entity");
        switch (type) {
            case 0:
            case GLSLLexer.BOOL:
                return;
            case GLSLLexer.FLOAT:
                transformer.injectFunction("float iris_Entity = float(int(mc_Entity >> 1u) - 1);");
                break;
            case GLSLLexer.VEC2:
                transformer.injectFunction("vec2 iris_Entity = vec2(int(mc_Entity >> 1u) - 1, mc_Entity & 1u);");
                break;
            case GLSLLexer.VEC3:
                transformer.injectFunction("vec3 iris_Entity = vec3(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0);");
                break;
            case GLSLLexer.VEC4:
                transformer.injectFunction("vec4 iris_Entity = vec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0, 1.0);");
                break;
            case GLSLLexer.UINT:
                transformer.injectFunction("uint iris_Entity = uint(int(mc_Entity >> 1u) - 1);");
                break;
            case GLSLLexer.INT:
                transformer.injectFunction("int iris_Entity = int(mc_Entity >> 1u) - 1;");
                break;
            case GLSLLexer.IVEC2:
                transformer.injectFunction("ivec2 iris_Entity = ivec2(int(mc_Entity >> 1u) - 1, mc_Entity & 1u);");
                break;
            case GLSLLexer.IVEC3:
                transformer.injectFunction("ivec3 iris_Entity = ivec3(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0);");
                break;
            case GLSLLexer.IVEC4:
                transformer.injectFunction("ivec4 iris_Entity = ivec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0, 1);");
                break;
            default:
                throw new IllegalStateException("Got an invalid format mc_Entity (type token " + type + ").");
        }
        transformer.injectVariable("in uint mc_Entity;");
    }

    public static void addIfNotExists(Transformer transformer, String name, String code) {
        if (!transformer.hasVariable(name)) {
            transformer.injectVariable(code);
        }
    }

    private static String computeCeleritasHeader() {
        final ShaderConstants constants = ShaderConstants.builder()
            .add("VERT_POS_SCALE", "1.0")
            .add("VERT_POS_OFFSET", "0.0")
            .add("VERT_TEX_SCALE", "1.0")
            .build();

        return "\n\n" + loadCeleritasHeader(constants) + "\n\n";
    }

    private static String loadCeleritasHeader(ShaderConstants constants) {
        return parseShader(
                ShaderLoader.getShaderSource("actinium:include/chunk_vertex.glsl"), ShaderLoader::getShaderSource, constants)
                .replace("_get_relative_chunk_coord(pos) * vec3(16.0)", "vec3(_get_relative_chunk_coord(pos)) * 16.0");
    }

    /**
     * Specializes the transformed terrain source for the layout shared by the active render passes.
     * Layout selection follows the attribute analysis of the transformed source.
     */
    public static String useTerrainVertexPulling(String source, TerrainRenderPass pass) {
        return useTerrainVertexPulling(source, pass.vertexType(), pass.primitiveType(), pass.vertexFetchMode());
    }

    static String useTerrainVertexPulling(String source, ChunkVertexType vertexType,
                                          ChunkPrimitiveType primitiveType, VertexFetchMode mode) {
        if (!mode.isPulled()) {
            return source;
        }

        String attributeHeader = computeCeleritasHeader();
        int headerStart = source.indexOf(attributeHeader);
        if (headerStart < 0) {
            throw new IllegalStateException("Celeritas terrain source is missing its vertex header");
        }
        var parsed = GlslTransformUtils.parseShader(source.substring(0, headerStart)
                + "\n" + source.substring(headerStart + attributeHeader.length()));
        var transformer = new Transformer(parsed.full());
        var inputs = new HashMap<>(transformer.findQualifiers(GLSLLexer.IN));
        inputs.putAll(transformer.findQualifiers(GLSLLexer.ATTRIBUTE));
        var layout = vertexType.getLayout();
        var declaredTypes = new HashMap<String, VertexFetchGenerator.GlslType>();
        for (var element : VertexFetchGenerator.plan(layout)) {
            var input = inputs.get(element.name());
            if (input != null) {
                declaredTypes.put(element.name(), VertexFetchGenerator.GlslType.parse(input.fully_specified_type().type_specifier().getText()));
                transformer.removeVariable(element.name());
            }
        }

        if (!transformer.findQualifiers(GLSLLexer.UNIFORM).containsKey("iris_ChunkFade")) {
            moveTerrainInitializersAfterFetch(transformer);
        }
        int versionEnd = source.indexOf('\n') + 1;
        var header = new StringBuilder(source.substring(0, versionEnd));
        for (String extension : VertexFetchGenerator.requiredExtensions(mode)) {
            header.append("#extension ").append(extension).append(" : require\n");
        }
        header.append(source, versionEnd, headerStart).append('\n');
        header.append(VertexFetchGenerator.generate(layout, primitiveType.getVerticesPerPrimitive(),
                mode, false, declaredTypes));
        header.append(loadCeleritasHeader(ShaderConstants.builder().addAll(vertexType.getDefines()).build())).append('\n');

        var result = new StringBuilder();
        transformer.mutateTree(tree -> result.append(GlslTransformUtils.getFormattedShader(tree, header.toString())));
        return result.toString();
    }

    private record TerrainInitializer(GLSLParser.Type_specifierContext type,
                                      GLSLParser.Typeless_declarationContext variable, Set<String> dependencies) {
        String name() {
            return variable.IDENTIFIER().getText();
        }
    }

    static String takeVertexInitializers(Transformer transformer, Set<String> inputs) {
        var aliases = new StringBuilder();
        var assignments = new StringBuilder();
        transformer.mutateTree(root -> {
            var pending = new ArrayList<TerrainInitializer>();
            Map<String, Set<String>> dependencies = new HashMap<>();
            Set<String> late = new ObjectOpenHashSet<>(inputs);
            Collections.addAll(late, "mc_chunkFade", "_vert_position", "_vert_tex_diffuse_coord", "_vert_tex_light_coord",
                    "_vert_color", "_vert_rdh_factor", "_draw_id", "_material_params", "iris_LightTexCoord",
                    "gl_VertexID", "gl_InstanceID");
            for (var external : root.external_declaration()) {
                var declaration = external.declaration();
                if (declaration == null || declaration.init_declarator_list() == null) continue;
                var list = declaration.init_declarator_list();
                var type = list.single_declaration().fully_specified_type();
                var qualifiers = type.type_qualifier();
                boolean vertexInput = ShaderIndex.hasStorageQualifier(qualifiers, "in")
                        || ShaderIndex.hasStorageQualifier(qualifiers, "attribute");
                for (var variable : ShaderIndex.declarators(list)) {
                    if (variable.IDENTIFIER() == null) continue;
                    String name = variable.IDENTIFIER().getText();
                    if (vertexInput) late.add(name);
                    if (variable.initializer() == null || ShaderIndex.hasStorageQualifier(qualifiers, "const")) continue;
                    Set<String> reads = initializerDependencies(variable.initializer());
                    if (reads.isEmpty()) continue;
                    pending.add(new TerrainInitializer(type.type_specifier(), variable, reads));
                    dependencies.put(name, reads);
                }
            }
            if (pending.isEmpty()) return;
            for (var external : root.external_declaration()) {
                var function = external.function_definition();
                if (function == null || function.function_prototype().IDENTIFIER() == null) continue;
                var name = function.function_prototype().IDENTIFIER().getText();
                dependencies.computeIfAbsent(name, key -> new ObjectOpenHashSet<>())
                        .addAll(initializerDependencies(function.compound_statement_no_new_scope()));
            }
            int before;
            do {
                before = late.size();
                for (var entry : dependencies.entrySet()) {
                    if (!Collections.disjoint(late, entry.getValue())) late.add(entry.getKey());
                }
            } while (late.size() != before);
            for (var initializer : pending) {
                if (!Collections.disjoint(late, initializer.dependencies())) {
                    String name = initializer.name();
                    // The generated aliases must precede pack initializers even if inserted later in the source.
                    var target = name.equals("iris_Entity") || name.equals("iris_MidTex") ? aliases : assignments;
                    moveFadeInitializer(target, initializer);
                }
            }
        });
        return aliases.append(assignments).toString();
    }

    private static Set<String> initializerDependencies(ParseTree tree) {
        Set<String> reads = new ObjectOpenHashSet<>();
        for (var id : GlslAstHelpers.collectAll(tree, GLSLParser.Variable_identifierContext.class)) {
            reads.add(id.getText());
        }
        for (var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
            String callee = GlslAstHelpers.extractCallName(expression);
            if (callee != null) reads.add(callee);
        }
        return reads;
    }

    private static void moveFadeInitializer(StringBuilder target, TerrainInitializer initializer) {
        var variable = initializer.variable();
        var value = variable.initializer();
        var type = initializer.type();
        var typeArray = type.array_specifier();
        var variableArray = variable.array_specifier();
        String name = initializer.name();
        String expression = GlslTransformUtils.getFormattedShader(value, "").strip();
        if (value.initializer_list() != null || variableArray != null || typeArray != null) {
            // Only the outermost array dimension can be inferred from the initializer.
            var outerArray = variableArray != null ? variableArray : typeArray;
            if (outerArray != null && outerArray.dimension(0).constant_expression() == null) {
                String size = value.initializer_list() != null
                        ? Integer.toString(value.initializer_list().initializer().size())
                        : "(" + expression + ").length()";
                var dimension = ShaderParser.parseSnippet("[" + size + "]", GLSLParser::dimension);
                GlslAstHelpers.replaceNode(outerArray.dimension(0), dimension);
            }
            var elementType = type.type_specifier_nonarray();
            var struct = elementType.struct_specifier();
            if (struct != null && struct.IDENTIFIER() == null) {
                // Both declarations must refer to the same structure type.
                var identifier = new TerminalNodeImpl(new CommonToken(GLSLLexer.IDENTIFIER, "iris_InitType_" + name));
                struct.children.add(1, identifier);
                identifier.setParent(struct);
            }
            String temporary = "iris_InitValue_" + name;
            while (initializer.dependencies().contains(temporary)) temporary += "_";
            target.append("{ ").append(struct == null ? elementType.getText() : struct.IDENTIFIER().getText());
            if (typeArray != null) target.append(GlslTransformUtils.getFormattedShader(typeArray, ""));
            target.append(' ').append(temporary);
            if (variableArray != null) target.append(GlslTransformUtils.getFormattedShader(variableArray, ""));
            target.append(" = ").append(expression).append("; ").append(name).append(" = ")
                    .append(temporary).append("; }\n");
        } else {
            target.append(name).append(" = ").append(expression).append(";\n");
        }
        variable.children.remove(variable.EQUAL());
        variable.children.remove(value);
    }

    private static void moveTerrainInitializersAfterFetch(Transformer transformer) {
        String initializers = RwImageStoreExtractor.takeNonConstGlobalInitializers(transformer,
                Set.of("iris_Entity", "iris_MidTex"));
        if (initializers.isEmpty()) return;

        var replacement = ShaderParser.parseSnippet("{ _celeritas_init();\n" + initializers + "}", GLSLParser::statement);
        transformer.mutateTree(tree -> {
            for (var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                if ("_celeritas_init".equals(GlslAstHelpers.extractCallName(expression))) {
                    var statement = GlslAstHelpers.enclosingOfType(expression, GLSLParser.StatementContext.class);
                    GlslAstHelpers.replaceNode(statement, replacement);
                    return;
                }
            }
            throw new IllegalStateException("Celeritas terrain source is missing its vertex initialization");
        });
    }
}
