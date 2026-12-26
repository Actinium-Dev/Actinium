package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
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
        if (glShaderType == GL20.GL_VERTEX_SHADER) return Shaderc.shaderc_vertex_shader;
        if (glShaderType == GL32.GL_GEOMETRY_SHADER) return Shaderc.shaderc_geometry_shader;
        if (glShaderType == GL40.GL_TESS_CONTROL_SHADER) return Shaderc.shaderc_tess_control_shader;
        if (glShaderType == GL40.GL_TESS_EVALUATION_SHADER) return Shaderc.shaderc_tess_evaluation_shader;
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return Shaderc.shaderc_compute_shader;
        return Shaderc.shaderc_fragment_shader;
    }

    public static boolean isGraphics(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER || glShaderType == GL20.GL_FRAGMENT_SHADER;
    }

    public record Transformed(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults,
                              Set<String> explicitVsInputs) {
        private Transformed(String source, GlslVulkanPreprocess.Metadata metadata) {
            this(source, metadata.boolUniforms(), metadata.uniformDefaults(), metadata.explicitVsInputs());
        }
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String source, int glShaderType,
                                                        PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final Transformed result = transformOrNull(options, source, glShaderType, "prewarm", perFrame, perPass);
        return result != null ? result : new Transformed(source, Set.of(), Map.of(), Set.of());
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String source,
                                                        GLSLParser.Translation_unitContext bodyTree, int headerLen,
                                                        int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transform(options, source, headerLen, bodyTree, glShaderType, "prewarm", perFrame, perPass);
    }

    public static Transformed transformOrNull(TransformOptions options, String source, int glShaderType, String debugName,
                                              PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String preprocessed = preprocessed(options, source, glShaderType);
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(preprocessed);
        } catch (Exception e) {
            LOG.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }
        return transform(options, preprocessed, 0, root, glShaderType, debugName, perFrame, perPass);
    }

    public static String preprocessed(TransformOptions options, String source, int glShaderType) {
        final String preprocessed = SpirvCompiler.preprocess(source, shaderKindFor(glShaderType), "transform", options.compileOptions());
        return preprocessed != null ? preprocessed : source;
    }

    private static Transformed transform(TransformOptions options, String source, int headerLen, GLSLParser.Translation_unitContext tree,
                                         int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String body = source.substring(headerLen);
        final ShaderIndex index = new ShaderIndex(tree, body);
        final List<Edit> edits = new ObjectArrayList<>();
        final boolean graphics = isGraphics(glShaderType);
        if (graphics) {
            PerFrameBlockInjector.collectEdits(index, perFrame, perPass, edits);
        }
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(index, glShaderType, debugName,
            options.samplerlessReadonlyImages(), edits);
        if (glShaderType == GL20.GL_VERTEX_SHADER) {
            // At the same insertion point, gl_PerVertex must precede precise gl_Position.
            ClipDistanceDeclaration.collectEdits(index, edits);
            if (options.clipZRemap() && !ClipZRemap.collectEdits(tree, edits)) {
                LOG.warn("No main() found in vertex shader '{}'; its clip-space depth stays in OpenGL's -1..1 range", debugName);
            }
        }
        final List<TextureDeclarations.Declaration> declarations = TextureDeclarations.collect(index);
        final Set<String> strippedSamplers = options.stripUnusedSamplers()
            ? SamplerStripper.collectEdits(index, declarations, edits) : Set.of();
        final boolean compute = glShaderType == GL43.GL_COMPUTE_SHADER;
        final boolean movedSamplers = (compute || graphics) && SamplerOverflow.collectEdits(index, declarations, strippedSamplers,
            compute, debugName, options.samplerSlots(), options.textureSlots(), edits);
        if (glShaderType == GL20.GL_FRAGMENT_SHADER && options.hoistDerivatives()) {
            DerivativeHoisting.collectEdits(index, edits);
        }
        if (headerLen == 0) {
            if (movedSamplers && !meta.needsSamplerless()) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
            return new Transformed(GlslVulkanPreprocess.applyEdits(source, edits), meta);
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
        return new Transformed(header + GlslVulkanPreprocess.applyEdits(body, edits), meta);
    }
}
