package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SamplerToStorageImageRewriter {

    public record Candidate(String samplerName, String imageName, String layoutQualifier, int dim, boolean signedInt) {}

    private static volatile Set<Candidate> activeCandidates = Set.of();

    public static void setActiveCandidates(Set<Candidate> candidates) {
        activeCandidates = (candidates == null) ? Set.of() : Set.copyOf(candidates);
    }

    public static Set<Candidate> activeCandidates() {
        return activeCandidates;
    }

    /** SDL_GPU forbids sampler usage on integer formats */
    public static Set<Candidate> buildCandidates(Iterable<ImageInformation> infos) {
        if (!BackendManager.RENDER_BACKEND.isSDLGPU()) return Set.of();
        final ObjectOpenHashSet<Candidate> out = new ObjectOpenHashSet<>();
        for (ImageInformation info : infos) {
            if (info.samplerName() == null || info.samplerName().isEmpty()) continue;
            if (!info.format().isInteger()) continue;
            final int dim = switch (info.target()) {
                case TEXTURE_1D -> 1;
                case TEXTURE_2D, TEXTURE_RECTANGLE -> 2;
                case TEXTURE_3D -> 3;
            };
            final InternalTextureFormat fmt = info.internalTextureFormat();
            final String layout = fmt.name().toLowerCase(Locale.ROOT);
            final boolean signed = fmt.name().endsWith("I") && !fmt.name().endsWith("UI");
            out.add(new Candidate(info.samplerName(), info.name(), layout, dim, signed));
        }
        return out;
    }

    private SamplerToStorageImageRewriter() {}

    public static void transformGrouped(Map<PatchShaderType, Transformer> trees, Parameters parameters) {
        final Set<Candidate> candidates = activeCandidates;
        if (candidates.isEmpty()) return;

        for (Candidate candidate : candidates) validateCandidate(trees, candidate);
        for (Candidate candidate : candidates) applyCandidate(trees, candidate);
    }

    private static int samplerType(Candidate candidate) {
        return candidate.signedInt ? lexerTypeForISampler(candidate.dim) : lexerTypeForUSampler(candidate.dim);
    }

    private static void validateCandidate(Map<PatchShaderType, Transformer> trees, Candidate candidate) {
        for (Transformer transformer : trees.values()) {
            if (transformer == null || transformer.findType(candidate.samplerName) != samplerType(candidate)) continue;
            transformer.mutateTree(tree -> {
                for (var call : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                    final String function = GlslAstHelpers.extractCallName(call);
                    if (function == null || !candidate.samplerName.equals(GlslAstHelpers.firstArgIdentifier(call))) continue;
                    if (!StorageImageReads.isLevelZeroRead(function, GlslAstHelpers.argsOf(call))) {
                        throw new IllegalArgumentException("SDL_GPU integer image " + candidate.imageName
                            + " supports only texelFetch and textureSize at LOD 0, found " + call.getText());
                    }
                }
            });
        }
    }

    private static void applyCandidate(Map<PatchShaderType, Transformer> trees, Candidate candidate) {
        for (Transformer transformer : trees.values()) {
            if (transformer == null || transformer.findType(candidate.samplerName) != samplerType(candidate)) continue;
            final String imageType = (candidate.signedInt ? "iimage" : "uimage") + candidate.dim + "D";
            transformer.mutateTree(tree -> {
                if (makeReadable(tree, candidate, imageType)) return;
                transformer.variable = null;
                transformer.injectVariable("layout(" + candidate.layoutQualifier + ") readonly uniform " + imageType + " " + candidate.imageName + ";");
            });
            transformer.removeVariable(candidate.samplerName);
            transformer.rename(candidate.samplerName, candidate.imageName);
            rewriteImageCalls(transformer, candidate.imageName);
        }
    }

    private static boolean makeReadable(GLSLParser.Translation_unitContext tree, Candidate candidate, String imageType) {
        boolean written = false;
        for (var call : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
            final String function = GlslAstHelpers.extractCallName(call);
            if (function != null && RwImageStoreExtractor.RW_CALLS.contains(function)
                && candidate.imageName.equals(GlslAstHelpers.firstArgIdentifier(call))) {
                written = true;
                break;
            }
        }
        final var declarations = tree.children.listIterator();
        while (declarations.hasNext()) {
            if (!(declarations.next() instanceof GLSLParser.External_declarationContext external) || external.declaration() == null) continue;
            final var list = external.declaration().init_declarator_list();
            if (list == null || list.single_declaration() == null) continue;
            final var type = list.single_declaration().fully_specified_type();
            final var variables = ShaderIndex.declarators(list);
            for (var variable : variables) {
                if (variable.IDENTIFIER() == null || !candidate.imageName.equals(variable.IDENTIFIER().getText())) continue;
                if (variable.array_specifier() != null || !imageType.equals(type.type_specifier().getText())
                    || !ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")) {
                    throw new IllegalArgumentException("SDL_GPU integer image " + candidate.imageName + " has an incompatible declaration");
                }
                final String qualifiers = RwImageStoreExtractor.readableQualifiers(type.type_qualifier(), candidate.layoutQualifier, written);
                // Siblings can still be write-only even when this image becomes readable.
                declarations.remove();
                for (var sibling : variables) {
                    final String prefix = sibling == variable ? qualifiers + imageType : GlslTransformUtils.getFormattedShader(type, "").trim();
                    final String source = prefix + " " + GlslTransformUtils.getFormattedShader(sibling, "").trim() + ";";
                    final var replacement = ShaderParser.parseSnippet(source, GLSLParser::external_declaration);
                    replacement.setParent(tree);
                    declarations.add(replacement);
                }
                return true;
            }
        }
        return false;
    }

    private static int lexerTypeForUSampler(int dim) {
        return switch (dim) {
            case 1 -> GLSLLexer.USAMPLER1D;
            case 2 -> GLSLLexer.USAMPLER2D;
            case 3 -> GLSLLexer.USAMPLER3D;
            default -> 0;
        };
    }

    private static int lexerTypeForISampler(int dim) {
        return switch (dim) {
            case 1 -> GLSLLexer.ISAMPLER1D;
            case 2 -> GLSLLexer.ISAMPLER2D;
            case 3 -> GLSLLexer.ISAMPLER3D;
            default -> 0;
        };
    }

    private static void rewriteImageCalls(Transformer transformer, String imageName) {
        transformer.mutateTree(tree -> {
            final var calls = GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class);
            // Rewrite nested textureSize calls before replacing their enclosing texelFetch.
            for (int i = calls.size() - 1; i >= 0; i--) {
                final var call = calls.get(i);
                final String function = GlslAstHelpers.extractCallName(call);
                if (function == null || !imageName.equals(GlslAstHelpers.firstArgIdentifier(call))) continue;
                final String replacement = switch (function) {
                    case "texelFetch" -> "imageLoad(" + imageName + ", " + GlslAstHelpers.secondArgText(call) + ")";
                    case "textureSize" -> "imageSize(" + imageName + ")";
                    default -> null;
                };
                if (replacement != null) {
                    GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(replacement, GLSLParser::postfix_expression));
                }
            }
        });
    }
}
