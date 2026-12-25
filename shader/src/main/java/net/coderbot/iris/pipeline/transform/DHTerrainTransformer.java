package net.coderbot.iris.pipeline.transform;

import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

public class DHTerrainTransformer {
    private static final String TEXTURE_DATA = " { vec3 blockPos; vec2 modelUv; flat uvec3 tile; } ";

    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        transformer.replaceExpression("gl_TextureMatrix[0]", "mat4(1.0)");
        transformer.replaceExpression("gl_TextureMatrix[1]", "mat4(1.0)");
        transformer.rename("gl_ProjectionMatrix", "iris_ProjectionMatrix");

        if (parameters.type == ShaderType.VERTEX) {
            transformer.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");

            transformer.replaceExpression("gl_MultiTexCoord0", "vec4(0.0, 0.0, 0.0, 1.0)");
            transformer.replaceExpression("gl_MultiTexCoord1", "vec4(_vert_tex_light_coord, 0.0, 1.0)");

            replaceGlMultiTexCoordBounded(transformer, 4, 7);
        }

        transformer.rename("gl_Color", "_vert_color");

        if (parameters.type == ShaderType.VERTEX) {
            transformer.replaceExpression("gl_Normal", "_vert_normal");
        }

        transformer.replaceExpression("gl_NormalMatrix", "iris_NormalMatrix");
        addIfNotExists(transformer, "iris_NormalMatrix", "uniform mat3 iris_NormalMatrix;");
        addIfNotExists(transformer, "iris_ModelViewMatrixInverse", "uniform mat4 iris_ModelViewMatrixInverse;");
        addIfNotExists(transformer, "iris_ProjectionMatrixInverse", "uniform mat4 iris_ProjectionMatrixInverse;");

        transformer.rename("gl_ModelViewMatrix", "iris_ModelViewMatrix");
        transformer.rename("gl_ModelViewMatrixInverse", "iris_ModelViewMatrixInverse");
        transformer.rename("gl_ProjectionMatrixInverse", "iris_ProjectionMatrixInverse");

        if (parameters.type == ShaderType.VERTEX) {
            if (transformer.containsCall("ftransform")) {
                transformer.injectFunction("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
            }

            addIfNotExists(transformer, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
            addIfNotExists(transformer, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            transformer.injectFunction("vec4 getVertexPosition() { return vec4(modelOffset + _vert_position, 1.0); }");
            transformer.replaceExpression("gl_Vertex", "getVertexPosition()");

            injectVertInit(transformer);
        } else {
            addIfNotExists(transformer, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            addIfNotExists(transformer, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
        }

        transformer.replaceExpression("gl_ModelViewProjectionMatrix", "(iris_ProjectionMatrix * iris_ModelViewMatrix)");
        ShaderTransformer.applyIntelHd4000Workaround(transformer);
    }

    public static void injectVertInit(Transformer transformer) {
        addIfNotExists(transformer, "_vert_position", "vec3 _vert_position;");
        addIfNotExists(transformer, "_vert_tex_light_coord", "vec2 _vert_tex_light_coord;");
        addIfNotExists(transformer, "dhMaterialId", "int dhMaterialId;");
        addIfNotExists(transformer, "_vert_color", "vec4 _vert_color;");
        addIfNotExists(transformer, "_vert_normal", "vec3 _vert_normal;");
        addIfNotExists(transformer, "mircoOffset", "uniform float mircoOffset;");
        addIfNotExists(transformer, "modelOffset", "uniform vec3 modelOffset;");
        addIfNotExists(transformer, "iris_color", "in vec4 iris_color;");
        addIfNotExists(transformer, "vPosition", "in uvec4 vPosition;");
        addIfNotExists(transformer, "irisExtra", "in uvec4 irisExtra;");
        transformer.injectVariable("uniform bool iris_DhHasOffsetData;");
        transformer.injectVariable("in uvec4 irisOffsetData;");
        transformer.injectVariable("in uvec4 irisUvNormal;");
        transformer.injectVariable("out IrisDhVertex" + TEXTURE_DATA + "iris_dh;");

        transformer.injectVariable("const vec3 irisNormals[6] = vec3[](vec3(0,-1,0), vec3(0,1,0), vec3(0,0,-1), vec3(0,0,1), vec3(-1,0,0), vec3(1,0,0));");
        transformer.injectFunction("""
            void _vert_init() {
                uint micro = vPosition.a >> 8u;
                float mx = (micro & 1u) != 0u ? mircoOffset : 0.0;
                mx = (micro & 2u) != 0u ? -mx : mx;
                float my = (micro & 4u) != 0u ? mircoOffset : 0.0;
                my = (micro & 8u) != 0u ? -my : my;
                float mz = (micro & 16u) != 0u ? mircoOffset : 0.0;
                mz = (micro & 32u) != 0u ? -mz : mz;
                uvec4 offsetData = iris_DhHasOffsetData ? irisOffsetData : uvec4(0u);
                uint model = offsetData.w & 1u;
                vec3 position = vec3(vPosition.xyz) + vec3(offsetData.xyz) / 256.0;
                if (model != 0u) {
                    position -= vec3(greaterThan(vPosition.xyz, uvec3(32767u))) * 65536.0;
                }
                _vert_position = position + vec3(mx, my, mz);
                if ((offsetData.w & 2u) != 0u) {
                    _vert_position -= (modelOffset + _vert_position) * 0.001;
                }
                _vert_normal = model != 0u && micro == 0u ? iris_decodeDhNormal(irisUvNormal.zw) : irisNormals[irisExtra.y];
                iris_dh.blockPos = position;
                iris_dh.modelUv = model != 0u ? vec2(irisUvNormal.xy) / 255.0 : vec2(0.0);
                iris_dh.tile = uvec3(iris_DhHasOffsetData ? irisExtra.z | (irisExtra.w << 8u) : 0u, irisExtra.y, model);
                dhMaterialId = int(irisExtra.x);
                uint lights = vPosition.a & 0xFFu;
                _vert_tex_light_coord = (vec2(lights >> 4u, lights & 15u) + 0.5) / 16.0;
                _vert_color = iris_color;
            }
            """);
        transformer.injectFunction("""
            vec3 iris_decodeDhNormal(uvec2 packedNormal) {
                vec2 oct = vec2(packedNormal) * (2.0 / 255.0) - 1.0;
                vec3 normal = vec3(oct, 1.0 - abs(oct.x) - abs(oct.y));
                if (normal.z < 0.0) {
                    normal.xy = (1.0 - abs(oct.yx)) * (2.0 * step(vec2(0.0), oct) - 1.0);
                }
                return normalize(normal);
            }
            """);
        transformer.prependMain("_vert_init();");
    }

    static void connectTextureInputs(Map<PatchShaderType, Transformer> stages) {
        Transformer fragment = stages.get(PatchShaderType.FRAGMENT);
        if (fragment == null) return;

        String input = "IrisDhVertex";
        Transformer control = stages.get(PatchShaderType.TESS_CONTROL);
        if (control != null) {
            control.injectVariable("in " + input + TEXTURE_DATA + "iris_dhIn[];");
            input = "IrisDhControl";
            control.injectVariable("out " + input + TEXTURE_DATA + "iris_dh[];");
            control.prependMain("""
                {
                    iris_dh[gl_InvocationID].blockPos = iris_dhIn[gl_InvocationID].blockPos;
                    iris_dh[gl_InvocationID].modelUv = iris_dhIn[gl_InvocationID].modelUv;
                    iris_dh[gl_InvocationID].tile = iris_dhIn[gl_InvocationID].tile;
                }
                """);
        }
        Transformer evaluation = stages.get(PatchShaderType.TESS_EVAL);
        if (evaluation != null) {
            evaluation.injectVariable("in " + input + TEXTURE_DATA + "iris_dhIn[];");
            input = "IrisDhEval";
            evaluation.injectVariable("out " + input + TEXTURE_DATA + "iris_dh;");
            evaluation.mutateTree(tree -> {
                String domain = GlslAstHelpers.collectAll(tree, GLSLParser.Layout_qualifier_idContext.class).stream()
                    .map(GLSLParser.Layout_qualifier_idContext::getText)
                    .filter(id -> id.equals("triangles") || id.equals("quads") || id.equals("isolines"))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("Missing tessellation domain"));
                evaluation.prependMain("{ iris_dh.tile = iris_dhIn[0].tile; " + interpolate(domain, "blockPos")
                    + interpolate(domain, "modelUv") + " }");
            });
        }
        Transformer geometry = stages.get(PatchShaderType.GEOMETRY);
        if (geometry != null) {
            geometry.injectVariable("in " + input + TEXTURE_DATA + "iris_dhIn[];");
            input = "IrisDhGeometry";
            geometry.injectVariable("out " + input + TEXTURE_DATA + "iris_dh;");
            forwardGeometry(geometry);
        }
        fragment.injectVariable("in " + input + TEXTURE_DATA + "iris_dh;");
        injectTextureFunctions(fragment);
    }

    private static String interpolate(String domain, String field) {
        String expression = switch (domain) {
            case "triangles" -> "iris_dhIn[0].%1$s * gl_TessCoord.x + iris_dhIn[1].%1$s * gl_TessCoord.y + iris_dhIn[2].%1$s * gl_TessCoord.z";
            case "quads" -> "mix(mix(iris_dhIn[0].%1$s, iris_dhIn[1].%1$s, gl_TessCoord.x), mix(iris_dhIn[2].%1$s, iris_dhIn[3].%1$s, gl_TessCoord.x), gl_TessCoord.y)";
            default -> "mix(iris_dhIn[0].%1$s, iris_dhIn[1].%1$s, gl_TessCoord.x)";
        };
        return "iris_dh." + field + " = " + expression.formatted(field) + ";";
    }

    private static void forwardGeometry(Transformer geometry) {
        geometry.injectVariable("int iris_dhInputIndex = 0;");
        geometry.injectVariable("int iris_dhVertexIndex = 0;");
        geometry.mutateTree(tree -> {
            for (var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                if (expression.field_selection() == null || !expression.field_selection().getText().equals("gl_Position")) continue;
                var array = expression.postfix_expression();
                if (array.integer_expression() == null || !array.postfix_expression().getText().equals("gl_in")) continue;
                var index = array.integer_expression();
                String value = ShaderPrinter.getFormattedShader(index);
                GlslAstHelpers.replaceNode(index, ShaderParser.parseSnippet("(iris_dhInputIndex = int(" + value + "))", GLSLParser::integer_expression));
            }
            // EmitVertex has no index. Preserve the input selected by the last position assignment.
            for (var assignment : GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class)) {
                if (assignment.unary_expression() == null || !assignment.unary_expression().getText().equals("gl_Position")) continue;
                String value = ShaderPrinter.getFormattedShader(assignment);
                String tracked = "(" + value + ", iris_dhVertexIndex = iris_dhInputIndex, gl_Position)";
                GlslAstHelpers.replaceNode(assignment, ShaderParser.parseSnippet(tracked, GLSLParser::assignment_expression));
            }
            for (var call : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                String name = GlslAstHelpers.extractCallName(call);
                if (!"EmitVertex".equals(name) && !"EmitStreamVertex".equals(name)) continue;
                String emit = "(iris_dhForward(), " + ShaderPrinter.getFormattedShader(call) + ")";
                GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(emit, GLSLParser::postfix_expression));
            }
        });
        geometry.injectFunction("""
            void iris_dhForward() {
                iris_dh.blockPos = iris_dhIn[iris_dhVertexIndex].blockPos;
                iris_dh.modelUv = iris_dhIn[iris_dhVertexIndex].modelUv;
                iris_dh.tile = iris_dhIn[iris_dhVertexIndex].tile;
            }
            """);
    }

    private static void injectTextureFunctions(Transformer fragment) {
        addIfNotExists(fragment, "dhBlockAtlas", "uniform sampler2D dhBlockAtlas;");
        // Model cutouts also apply to legacy and shadow packs that never sample the atlas themselves.
        fragment.prependMain("""
            if (iris_dh.tile.z != 0u && dh_hasTexture()) {
                ivec2 texel = ivec2(iris_dhTileOrigin() + min(iris_dh.modelUv, vec2(0.999)) * 16.0);
                if (texelFetch(dhBlockAtlas, texel, 0).a == 0.0) discard;
            }
            """);
        fragment.injectFunction("""
            vec4 dh_sampleTexture() {
                vec2 size = vec2(textureSize(dhBlockAtlas, 0));
                if (size.x <= 1.0) return vec4(1.0);
                bool model = iris_dh.tile.z != 0u;
                vec2 faceUv = model ? min(iris_dh.modelUv, vec2(0.999)) : dh_blockFaceUv();
                vec2 uv = (iris_dhTileOrigin() + fract(faceUv) * 16.0) / size;
                return textureGrad(dhBlockAtlas, uv, dFdx(faceUv) * 16.0 / size, dFdy(faceUv) * 16.0 / size);
            }
            """);
        fragment.injectFunction("vec2 iris_dhTileOrigin() { return vec2(iris_dh.tile.x % 256u, iris_dh.tile.x / 256u) * 16.0; }");
        fragment.injectFunction("""
            vec2 dh_blockFaceUv() {
                vec3 pos = iris_dh.blockPos;
                switch (iris_dh.tile.y) {
                    case 0u: return vec2(pos.x, 1.0 - pos.z);
                    case 1u: return pos.xz;
                    case 2u: return vec2(1.0 - pos.x, 1.0 - pos.y);
                    case 3u: return vec2(pos.x, 1.0 - pos.y);
                    case 4u: return vec2(pos.z, 1.0 - pos.y);
                    default: return vec2(1.0 - pos.z, 1.0 - pos.y);
                }
            }
            """);
        fragment.injectFunction("bool dh_hasTexture() { return iris_dh.tile.x != 0u && textureSize(dhBlockAtlas, 0).x > 1; }");
    }

    private static void addIfNotExists(Transformer transformer, String name, String code) {
        if (!transformer.hasVariable(name)) {
            transformer.injectVariable(code);
        }
    }

    private static void replaceGlMultiTexCoordBounded(Transformer transformer, int from, int to) {
        for (int i = from; i <= to; i++) {
            transformer.replaceExpression("gl_MultiTexCoord" + i, "vec4(0.0, 0.0, 0.0, 1.0)");
        }
    }
}
