package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import net.coderbot.iris.uniforms.GlintMode;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.Transformer;

import java.util.Map;

/** Projects a separate animated UV for glint without changing the base texture matrix. */
final class GlintTransformer {
    private final Instancing layout;
    private final boolean control;
    private final boolean evaluation;
    private final boolean geometry;

    private GlintTransformer(Map<PatchShaderType, String> sources, Instancing layout) {
        this.layout = layout;
        control = sources.get(PatchShaderType.TESS_CONTROL) != null;
        evaluation = sources.get(PatchShaderType.TESS_EVAL) != null;
        geometry = sources.get(PatchShaderType.GEOMETRY) != null;
    }

    @Nullable
    static GlintTransformer forProgram(Map<PatchShaderType, String> sources, Parameters parameters) {
        if (!(parameters instanceof AttributeParameters attributes) || attributes.inputs == null || !attributes.inputs.texture
            || attributes.lineMode != AttributeParameters.LineMode.NONE
            || attributes.instancing != Instancing.NONE && !attributes.instancing.hasInstanceHead()) return null;
        for (String source : sources.values()) {
            if (source != null && mentionsGlint(source)) {
                return new GlintTransformer(sources, attributes.instancing);
            }
        }
        return null;
    }

    static boolean mentionsGlint(String source) {
        return source.contains("mc_hasGlint") || source.contains("mc_sampleGlint");
    }

    static void transform(Transformer shader, PatchShaderType stage, @Nullable GlintTransformer program) {
        String coord = program == null ? null : program.connect(shader, stage);
        if (needsFunction(shader, "mc_hasGlint")) {
            shader.injectFunction(coord == null ? "bool mc_hasGlint() { return false; }"
                : "bool mc_hasGlint() { return " + coord + ".z > 0.5; }");
        }
        if (!needsFunction(shader, "mc_sampleGlint")) return;
        if (coord == null) {
            shader.injectFunction("vec3 mc_sampleGlint() { return vec3(0.0); }");
            return;
        }
        if (!shader.hasVariable("glintTexture")) shader.injectVariable("uniform sampler2D glintTexture;");
        if (!shader.hasVariable("glintAlpha")) shader.injectVariable("uniform float glintAlpha;");
        // Pack declarations may follow the first helper function.
        shader.injectVariable("vec3 mc_sampleGlint();");
        shader.injectAtEnd("vec3 mc_sampleGlint() { return " + coord
            + ".z > 0.5 ? glintAlpha * texture(glintTexture, " + coord + ".xy).rgb : vec3(0.0); }");
    }

    private static boolean needsFunction(Transformer shader, String name) {
        if (!shader.containsCall(name)) return false;
        boolean[] defined = { false };
        shader.mutateTree(tree -> {
            for (var declaration : tree.external_declaration()) {
                var function = declaration.function_definition();
                if (function != null && name.equals(function.function_prototype().IDENTIFIER().getText())) {
                    defined[0] = true;
                    return;
                }
            }
        });
        return !defined[0];
    }

    private String connect(Transformer shader, PatchShaderType stage) {
        String beforeGeometry = evaluation ? "iris_glintCoordTES" : "iris_glintCoord";
        return switch (stage) {
            case VERTEX -> {
                vertex(shader);
                yield "iris_glintCoord";
            }
            case TESS_CONTROL -> {
                shader.injectVariable("in vec3 iris_glintCoord[];");
                shader.injectVariable("out vec3 iris_glintCoordTCS[];");
                shader.prependMain("iris_glintCoordTCS[gl_InvocationID] = iris_glintCoord[gl_InvocationID];");
                yield "iris_glintCoord[gl_InvocationID]";
            }
            case TESS_EVAL -> {
                String input = control ? "iris_glintCoordTCS" : "iris_glintCoord";
                shader.injectVariable("in vec3 " + input + "[];");
                shader.injectVariable("out vec3 iris_glintCoordTES;");
                shader.mutateTree(tree -> shader.prependMain("iris_glintCoordTES = "
                    + VaryingTransformer.interpolate(VaryingTransformer.domain(tree), input + "[%d]") + ";"));
                yield "iris_glintCoordTES";
            }
            case GEOMETRY -> {
                shader.injectVariable("in vec3 " + beforeGeometry + "[];");
                shader.injectVariable("out vec3 iris_glintCoordGS;");
                String input = beforeGeometry + "[iris_VaryingVertexIndex]";
                VaryingTransformer.forwardGeometry(shader, "iris_glintCoordGS = " + input + ";");
                yield input;
            }
            case FRAGMENT -> {
                String input = geometry ? "iris_glintCoordGS" : beforeGeometry;
                shader.injectVariable("in vec3 " + input + ";");
                yield input;
            }
            default -> throw new IllegalArgumentException("Unexpected glint stage " + stage);
        };
    }

    private void vertex(Transformer shader) {
        String entity = layout.hasInstanceHead() ? "iris_InstEntity" : "iris_Entity";
        String uv = layout == Instancing.TEMPLATE_ATLAS ? "iris_TemplateTexCoord" : "iris_MultiTexCoord0";
        shader.injectVariable("uniform vec4 iris_GlintTransform;");
        shader.injectVariable("out vec3 iris_glintCoord;");
        // The inverse pose in the compass and clock decal projection cancels the model-view transform.
        shader.injectFunction("""
            vec2 iris_glintDecal(vec3 p, vec3 n) {
                vec3 a = abs(n);
                if (a.y >= a.x && a.y >= a.z) return vec2(p.x, n.y < 0.0 ? -p.z : p.z);
                if (a.z >= a.x) return vec2(n.z < 0.0 ? -p.x : p.x, -p.y);
                return vec2(n.x < 0.0 ? -p.z : p.z, -p.y);
            }
            """);
        shader.prependMain("""
            {
                int mode = %1$s.w == 1.0 ? 0 : int(round(%1$s.w * 65535.0)) & 255;
                vec2 uv = %2$s.xy;
                if (mode == %3$d) uv *= 8.0;
                if (mode == %4$d) uv *= 0.16;
                if (mode == %5$d || mode == %6$d) {
                    uv = iris_glintDecal(iris_Vertex.xyz, iris_Normal) / (mode == %6$d ? 12.0 : 16.0);
                }
                if (mode == %7$d) uv *= 0.5;
                vec4 t = iris_GlintTransform;
                bool enabled = mode != 0 && t.z > 0.0;
                iris_glintCoord = vec3(mat2(t.z, t.w, -t.w, t.z) * uv + t.xy, enabled ? 1.0 : 0.0);
            }
            """.formatted(entity, uv, GlintMode.ITEM.ordinal(), GlintMode.ARMOR.ordinal(), GlintMode.DECAL.ordinal(),
                GlintMode.HAND_DECAL.ordinal(), GlintMode.ENTITY.ordinal()));
    }
}
