package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.Map;

class CeleritasTransformer {
    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        switch (parameters.type) {
            case VERTEX -> transformVertex(transformer, parameters);
            case TESSELATION_CONTROL, TESSELATION_EVAL, GEOMETRY, FRAGMENT -> CoreTransformHelper.injectMatrixUniforms(transformer);
            default -> throw new IllegalStateException("Unexpected Celeritas terrain patching shader type: " + parameters.type);
        }
    }

    static void connectFrontColor(Map<PatchShaderType, Transformer> stages) {
        Transformer fragment = stages.get(PatchShaderType.FRAGMENT);
        if (fragment == null || !fragment.containsCall("iris_FrontColor")) return;
        String input = "iris_FrontColor";
        Transformer control = stages.get(PatchShaderType.TESS_CONTROL);
        if (control != null) {
            control.injectVariable("in vec4 iris_FrontColor[];");
            control.injectVariable("out vec4 iris_FrontColorTCS[];");
            control.prependMain("iris_FrontColorTCS[gl_InvocationID] = iris_FrontColor[gl_InvocationID];");
            input = "iris_FrontColorTCS";
        }
        Transformer evaluation = stages.get(PatchShaderType.TESS_EVAL);
        if (evaluation != null) {
            String indexed = input + "[%d]";
            evaluation.injectVariable("in vec4 " + input + "[];");
            evaluation.injectVariable("out vec4 iris_FrontColorTES;");
            evaluation.mutateTree(tree -> evaluation.prependMain("iris_FrontColorTES = "
                + VaryingTransformer.interpolate(VaryingTransformer.domain(tree), indexed) + ";"));
            input = "iris_FrontColorTES";
        }
        Transformer geometry = stages.get(PatchShaderType.GEOMETRY);
        if (geometry != null) {
            geometry.injectVariable("in vec4 " + input + "[];");
            geometry.injectVariable("out vec4 iris_FrontColorGS;");
            VaryingTransformer.forwardGeometry(geometry, "iris_FrontColorGS = " + input + "[iris_VaryingVertexIndex];");
            input = "iris_FrontColorGS";
        }
        fragment.rename("iris_FrontColor", input);
    }

    public static void transformVertex(Transformer transformer, Parameters parameters) {
        transformer.injectVariable("uniform vec3 u_RegionOffset;");
        transformer.injectVariable("vec4 iris_LightTexCoord;");
        final boolean readsFade = CoreTransformHelper.takeChunkFadeInput(transformer);
        final boolean fades = readsFade && ((CeleritasTerrainParameters) parameters).chunkFade;
        if (fades) {
            transformer.injectVariable("uniform vec4 iris_ChunkFade[" + (RenderRegion.REGION_SIZE / 4) + "];");
            transformer.injectVariable("float mc_chunkFade;");
        } else if (readsFade) {
            transformer.injectVariable("const float mc_chunkFade = -1.0;");
        }
        transformer.injectFunction("vec4 iris_ftransform() { return gl_ModelViewProjectionMatrix * _celeritas_getVertexPosition(); }");
        transformer.injectFunction(
            "vec4 _celeritas_getVertexPosition() { " +
            "return vec4(_vert_position + u_RegionOffset + _get_draw_translation(_draw_id), 1.0); }");
        transformer.injectFunction(
            "void _celeritas_init() { " +
            "_vert_init(); " +
            "iris_LightTexCoord = vec4(vec2(_vert_tex_light_coord), 0.0, 1.0); " +
            (fades ? "mc_chunkFade = iris_ChunkFade[_draw_id >> 2u][_draw_id & 3u]; " : "") + "}");
        if (!fades) transformer.prependMain("_celeritas_init();");
        CoreTransformHelper.injectMatrixUniforms(transformer);

        final Map<String, String> vertexReplacements = new Object2ObjectOpenHashMap<>();
        vertexReplacements.put("gl_Vertex", "_celeritas_getVertexPosition()");
        vertexReplacements.put("gl_MultiTexCoord0", "vec4(_vert_tex_diffuse_coord, 0.0, 1.0)");
        vertexReplacements.put("gl_MultiTexCoord1", "iris_LightTexCoord");
        vertexReplacements.put("gl_MultiTexCoord2", "iris_LightTexCoord");
        vertexReplacements.forEach(transformer::replaceExpression);
        GlslTransformUtils.replaceUnusedMultiTexCoords(transformer, 4);

        if (transformer.hasVariable("chunkOffset")) {
            transformer.removeVariable("chunkOffset");
        }

        final Map<String, String> vertexRenames = new Object2ObjectOpenHashMap<>();
        vertexRenames.put("gl_Color", "_vert_color");
        vertexRenames.put("ftransform", "iris_ftransform");
        vertexRenames.put("gl_Normal", "iris_Normal");
        vertexRenames.put("chunkOffset", "u_RegionOffset");
        transformer.rename(vertexRenames);

        transformer.injectVariable("in vec3 iris_Normal;");
    }
}
