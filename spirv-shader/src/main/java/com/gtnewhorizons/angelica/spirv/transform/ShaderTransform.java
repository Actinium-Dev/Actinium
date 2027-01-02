package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShaderTransform {

    private static final Logger LOG = LogManager.getLogger("Actinium-SPIRV");

    private ShaderTransform() {}

    public static int shaderKindFor(int glShaderType) {
        return switch (shaderTypeFor(glShaderType)) {
            case VERTEX -> Shaderc.shaderc_vertex_shader;
            case TESSELATION_CONTROL -> Shaderc.shaderc_tess_control_shader;
            case TESSELATION_EVAL -> Shaderc.shaderc_tess_evaluation_shader;
            case GEOMETRY -> Shaderc.shaderc_geometry_shader;
            case FRAGMENT -> Shaderc.shaderc_fragment_shader;
            case COMPUTE -> Shaderc.shaderc_compute_shader;
        };
    }

    public static ShaderType shaderTypeFor(int glShaderType) {
        return switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER -> ShaderType.VERTEX;
            case GL40.GL_TESS_CONTROL_SHADER -> ShaderType.TESSELATION_CONTROL;
            case GL40.GL_TESS_EVALUATION_SHADER -> ShaderType.TESSELATION_EVAL;
            case GL32.GL_GEOMETRY_SHADER -> ShaderType.GEOMETRY;
            case GL20.GL_FRAGMENT_SHADER -> ShaderType.FRAGMENT;
            case GL43.GL_COMPUTE_SHADER -> ShaderType.COMPUTE;
            default -> throw new IllegalArgumentException("Unknown GL shader type " + glShaderType);
        };
    }

    public record Transformed(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults,
                              Set<String> explicitVsInputs) {
        public Transformed(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults) {
            this(source, boolUniforms, uniformDefaults, Set.of());
        }

        private Transformed(String source, GlslVulkanPreprocess.Metadata metadata) {
            this(source, metadata.boolUniforms(), metadata.uniformDefaults(), metadata.explicitVsInputs());
        }
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String source, int glShaderType,
                                                        PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return applyPrewarmTransformsFull(options, source, null, 0, glShaderType, perFrame, perPass, false);
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String source,
                                                        GLSLParser.Translation_unitContext bodyTree, int headerLen,
                                                        int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return applyPrewarmTransformsFull(options, source, bodyTree, headerLen, glShaderType, perFrame, perPass, false);
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String source,
                                                        GLSLParser.Translation_unitContext bodyTree, int headerLen,
                                                        int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                                                        boolean relativeInstanceId) {
        if (bodyTree != null) {
            return transform(options, source, source, headerLen, bodyTree, glShaderType, "prewarm", perFrame, perPass, relativeInstanceId);
        }
        final Transformed result = transformOrNull(options, source, glShaderType, "prewarm", perFrame, perPass, relativeInstanceId);
        return result != null ? result : new Transformed(source, Set.of(), Map.of(), Set.of());
    }

    public static Transformed transformOrNull(TransformOptions options, String source, int glShaderType, String debugName,
                                              PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transformOrNull(options, source, glShaderType, debugName, perFrame, perPass, false);
    }

    public static Transformed transformOrNull(TransformOptions options, String source, int glShaderType, String debugName,
                                              PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean relativeInstanceId) {
        final String preprocessed = preprocessed(options, source, glShaderType);
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(preprocessed);
        } catch (Exception e) {
            LOG.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }
        return transform(options, source, preprocessed, 0, root, glShaderType, debugName, perFrame, perPass, relativeInstanceId);
    }

    public static String preprocessed(TransformOptions options, String source, int glShaderType) {
        final String preprocessed = SpirvCompiler.preprocess(source, shaderKindFor(glShaderType), "transform", options.compileOptions());
        return preprocessed != null ? preprocessed : source;
    }

    // shaderc shares auto-assigned bindings across resource types. GL starts each unqualified SSBO at zero.
    private static void bindStorageBlocks(ShaderIndex index, List<Edit> edits) {
        declarations: for (var declaration : index.globalDeclarations()) {
            if (declaration.struct_declaration_list() == null || !ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "buffer")) continue;
            for (var qualifier : declaration.type_qualifier().single_type_qualifier()) {
                if (qualifier.layout_qualifier() == null) continue;
                for (var id : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                    if ("binding".equals(id.getStart().getText())) continue declarations;
                }
            }
            int start = GlslVulkanPreprocess.startIdx(declaration);
            edits.add(new Edit(start, start - 1, "layout(binding = 0) "));
        }
    }

    private static Transformed transform(TransformOptions options, String original, String source, int headerLen, GLSLParser.Translation_unitContext tree,
                                         int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                                         boolean relativeInstanceId) {
        final String body = source.substring(headerLen);
        final ShaderIndex index = new ShaderIndex(tree, body);
        final List<Edit> edits = new ObjectArrayList<>();
        final ShaderType stage = shaderTypeFor(glShaderType);
        final boolean injected = options.injectedStages().contains(stage);
        if (injected) {
            PerFrameBlockInjector.collectEdits(index, perFrame, perPass, edits);
        }
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(index, glShaderType,
            options.samplerlessReadonlyImages(), relativeInstanceId || options.instanceIdFromZero(), edits);
        if (relativeInstanceId && stage == ShaderType.VERTEX) VertexDrawParameters.collectEdits(index, original, edits);
        if (stage == options.clipZStage()) {
            // At the same insertion point, gl_PerVertex must precede precise gl_Position.
            if (stage == ShaderType.VERTEX) ClipDistanceDeclaration.collectEdits(index, edits);
            if (options.clipZRemap() && !ClipZRemap.collectEdits(index, stage, edits)) {
                LOG.warn("No {} found in {} shader '{}'; its clip-space depth stays in OpenGL's -1..1 range",
                    stage == ShaderType.GEOMETRY ? "EmitVertex()" : "main()", stage, debugName);
            }
        }
        // A qualifier on the first declaration must follow injected uniforms and gl_PerVertex.
        bindStorageBlocks(index, edits);
        final List<TextureDeclarations.Declaration> declarations = TextureDeclarations.collect(index);
        final Set<String> strippedSamplers = options.stripUnusedSamplers()
            ? SamplerStripper.collectEdits(index, declarations, edits) : Set.of();
        final boolean compute = stage == ShaderType.COMPUTE;
        if (!options.nativeBufferTextures() && (compute || injected) && body.contains("samplerBuffer")) {
            BufferSamplers.collectEdits(index, declarations, strippedSamplers, stage, edits);
        }
        final boolean movedSamplers = (compute || injected) && SamplerOverflow.collectEdits(index, declarations, strippedSamplers,
            compute, debugName, options.samplerSlots(), options.textureSlots(), edits);
        if (stage == ShaderType.FRAGMENT && options.hoistDerivatives()) {
            DerivativeHoisting.collectEdits(index, edits);
        }
        if (headerLen == 0) {
            if (movedSamplers && !meta.needsSamplerless()) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
            return new Transformed(meta.apply(index, edits), meta);
        }
        final boolean needsSamplerless = meta.needsSamplerless() || movedSamplers;
        if (edits.isEmpty() && !needsSamplerless) {
            return new Transformed(source, meta);
        }
        String header = source.substring(0, headerLen);
        if (needsSamplerless) {
            final int nl = header.indexOf('\n');
            header = header.substring(0, nl) + "\n" + GlslVulkanPreprocess.SAMPLERLESS_EXTENSION + header.substring(nl);
        }
        return new Transformed(header + meta.apply(index, edits), meta);
    }
}
