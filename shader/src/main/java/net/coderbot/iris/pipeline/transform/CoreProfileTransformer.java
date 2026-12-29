package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Maps shader-pack core inputs before the active vertex layout expands the legacy built-ins. */
final class CoreProfileTransformer {
    private static final Pattern ATTRIBUTES = Pattern.compile("va(?:Position|Color|Normal|UV[012])");
    private static final Pattern NAMES = Pattern.compile("\\b(?:" + ATTRIBUTES.pattern() + "|"
        + "(?:modelView|projection)Matrix(?:Inverse)?|normalMatrix|textureMatrix|chunkOffset|outColor[0-7])\\b");
    private static final String IDENTITY = "mat4(1.0)";
    private static final String QUAD_PROJECTION =
        "mat4(2,0,0,0, 0,2,0,0, 0,0,1,0, -1,-1,0,1)";
    private static final String QUAD_INVERSE =
        "mat4(0.5,0,0,0, 0,0.5,0,0, 0,0,1,0, 0.5,0.5,0,1)";

    private CoreProfileTransformer() {}

    static boolean applies(int version, String profile, Parameters parameters) {
        return "core".equals(profile) || profile == null && version >= 150
            || parameters instanceof AttributeParameters attributes && attributes.lineMode != AttributeParameters.LineMode.NONE;
    }

    static void transform(String source, GLSLParser.Translation_unitContext tree, Parameters parameters, boolean coreInputs) {
        if (!coreInputs && (parameters.patch != Patch.ATTRIBUTES || parameters.type != ShaderType.VERTEX)) return;
        if (!coreInputs && !ATTRIBUTES.matcher(source).find()) return;
        boolean modulate = coreInputs && modulateColor(parameters);
        Map<String, String> replacements = new HashMap<>();
        boolean outputs = false;
        var names = NAMES.matcher(source);
        while (coreInputs && names.find()) {
            String name = names.group();
            if (name.startsWith("outColor")) {
                outputs = parameters.type == ShaderType.FRAGMENT;
            } else if (name.startsWith("va")) {
                if (parameters.type == ShaderType.VERTEX) replacements.put(name, vertexInput(name, null, parameters, modulate));
            } else {
                replacements.put(name, uniform(name, parameters.patch));
            }
        }
        if (coreInputs && replacements.isEmpty() && !outputs) return;

        List<String> declarations = new ArrayList<>();
        for (var external : tree.external_declaration()) {
            var declaration = external.declaration();
            if (declaration == null || declaration.init_declarator_list() == null) continue;
            var list = declaration.init_declarator_list();
            var type = list.single_declaration().fully_specified_type();
            var qualifiers = type.type_qualifier();
            boolean input = ShaderIndex.hasStorageQualifier(qualifiers, "in")
                || ShaderIndex.hasStorageQualifier(qualifiers, "attribute");
            // Compatibility packs can assign custom locations to inputs that share a core name.
            if (!coreInputs && (!input || qualifiers.single_type_qualifier().stream().anyMatch(q -> q.layout_qualifier() != null))) {
                continue;
            }
            boolean uniform = ShaderIndex.hasStorageQualifier(qualifiers, "uniform");
            boolean output = outputs && ShaderIndex.hasStorageQualifier(qualifiers, "out")
                && qualifiers.single_type_qualifier().stream().noneMatch(q -> q.layout_qualifier() != null);
            for (var variable : ShaderIndex.declarators(list)) {
                if (variable.IDENTIFIER() == null) continue;
                String name = variable.IDENTIFIER().getText();
                if (output && name.matches("outColor[0-7]")) {
                    declarations.add("layout(location=" + name.charAt(8) + ") "
                        + ShaderPrinter.getFormattedShader(type) + " " + ShaderPrinter.getFormattedShader(variable) + ";");
                } else if (coreInputs ? replacements.containsKey(name) : ATTRIBUTES.matcher(name).matches()) {
                    boolean attribute = name.startsWith("va");
                    if (!(attribute ? input : uniform) || variable.array_specifier() != null
                        || type.type_specifier().array_specifier() != null) {
                        replacements.remove(name);
                        continue;
                    }
                    if (attribute) {
                        String inputType = type.type_specifier().getText();
                        if (!coreInputs && !inputType.matches("[iu]?vec[234]")) continue;
                        replacements.put(name, vertexInput(name, inputType, parameters, modulate));
                    }
                } else {
                    continue;
                }
                GlslAstHelpers.removeGlobalDeclarator(external, list, variable);
            }
        }

        if (replacements.isEmpty() && declarations.isEmpty()) return;
        var transformer = new Transformer(tree);
        if (parameters.type == ShaderType.VERTEX && !replacements.isEmpty()) {
            // Instanced and terrain values become available only in the generated main prologue.
            String initializers = ShaderTransformer.takeVertexInitializers(transformer, replacements.keySet());
            if (!initializers.isEmpty()) transformer.prependMain("{ " + initializers + " }");
        }
        Set<String> used = new HashSet<>();
        if (!replacements.isEmpty()) {
            for (var external : tree.external_declaration()) {
                replaceReferences(external, replacements, new HashSet<>(), used);
            }
        }
        if (used.contains("vaColor") && modulate) {
            ShaderTransformer.addIfNotExists(transformer, "iris_ColorModulator", "uniform vec4 iris_ColorModulator;");
        }
        if (used.contains("vaUV1") && overlayInput(parameters) != null) {
            // Zero is an unmodified draw. An unset generic attribute has w = 1.0.
            transformer.injectFunction("""
                vec4 iris_overlayUV(float material) {
                    int uv = int(round(material * 65535.0)) >> 8;
                    return uv == 0 || uv == 255 ? vec4(0, 10, 0, 1) : vec4(uv & 15, uv >> 4, 0, 1);
                }
                """);
        }
        if (used.contains("chunkOffset") && parameters.type != ShaderType.VERTEX) {
            if (parameters.patch == Patch.CELERITAS_TERRAIN) {
                ShaderTransformer.addIfNotExists(transformer, "u_RegionOffset", "uniform vec3 u_RegionOffset;");
            } else if (parameters.patch == Patch.DH_TERRAIN) {
                ShaderTransformer.addIfNotExists(transformer, "modelOffset", "uniform vec3 modelOffset;");
            }
        }
        declarations.forEach(transformer::injectVariable);
    }

    private static void replaceReferences(ParseTree node, Map<String, String> replacements, Set<String> locals, Set<String> used) {
        if (node instanceof GLSLParser.Primary_expressionContext expression && expression.variable_identifier() != null) {
            String name = expression.variable_identifier().getText();
            String value = replacements.get(name);
            if (value != null && !locals.contains(name)) {
                GlslAstHelpers.replaceNode(expression, ShaderParser.parseSnippet("(" + value + ")", GLSLParser::primary_expression));
                used.add(name);
            }
            return;
        }
        if (node instanceof GLSLParser.Compound_statementContext || node instanceof GLSLParser.Iteration_statementContext
            || node instanceof GLSLParser.Selection_statementContext || node instanceof GLSLParser.Switch_statementContext) {
            locals = new HashSet<>(locals);
        } else if (node instanceof GLSLParser.Parameter_declaratorContext parameter && parameter.IDENTIFIER() != null) {
            locals.add(parameter.IDENTIFIER().getText());
        } else if (node instanceof GLSLParser.Typeless_declarationContext variable && variable.IDENTIFIER() != null) {
            locals.add(variable.IDENTIFIER().getText());
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            replaceReferences(node.getChild(i), replacements, locals, used);
        }
    }

    private static String uniform(String name, Patch patch) {
        boolean composite = patch == Patch.COMPOSITE;
        return switch (name) {
            case "modelViewMatrix" -> composite ? IDENTITY : "iris_ModelViewMatrix";
            case "modelViewMatrixInverse" -> composite ? IDENTITY : "iris_ModelViewMatrixInverse";
            case "projectionMatrix" -> composite ? QUAD_PROJECTION : "iris_ProjectionMatrix";
            case "projectionMatrixInverse" -> composite ? QUAD_INVERSE : "iris_ProjectionMatrixInverse";
            case "normalMatrix" -> composite ? "mat3(1.0)" : "iris_NormalMatrix";
            case "textureMatrix" -> patch == Patch.ATTRIBUTES ? "iris_TextureMatrix" : IDENTITY;
            case "chunkOffset" -> switch (patch) {
                case CELERITAS_TERRAIN -> "u_RegionOffset";
                case DH_TERRAIN -> "modelOffset";
                default -> "vec3(0.0)";
            };
            default -> throw new IllegalArgumentException("Unknown core uniform " + name);
        };
    }

    private static boolean modulateColor(Parameters parameters) {
        return parameters instanceof AttributeParameters attributes && attributes.instancing == Instancing.NONE
            && attributes.inputs.color && attributes.lineMode == AttributeParameters.LineMode.NONE;
    }

    private static String overlayInput(Parameters parameters) {
        if (!(parameters instanceof AttributeParameters attributes)
            || attributes.lineMode != AttributeParameters.LineMode.NONE) return null;
        if (attributes.instancing == Instancing.NONE) return "iris_Entity";
        return attributes.instancing.hasInstanceMaterial() ? "iris_InstEntity" : null;
    }

    private static String vertexInput(String name, String type, Parameters parameters, boolean modulate) {
        Patch patch = parameters.patch;
        String value = switch (name) {
            case "vaPosition" -> switch (patch) {
                case CELERITAS_TERRAIN -> "vec4(_vert_position + _get_draw_translation(_draw_id), 1.0)";
                case DH_TERRAIN -> "vec4(_vert_position, 1.0)";
                default -> "gl_Vertex";
            };
            case "vaNormal" -> patch == Patch.COMPOSITE ? "vec4(0,0,1,0)" : "vec4(gl_Normal, 0.0)";
            case "vaColor" -> modulate ? "(gl_Color * iris_ColorModulator)" : "gl_Color";
            case "vaUV0" -> patch == Patch.DH_TERRAIN ? "vec4(iris_dh.modelUv, 0.0, 1.0)" : "gl_MultiTexCoord0";
            case "vaUV1" -> {
                String input = overlayInput(parameters);
                yield input == null ? "vec4(0,10,0,1)" : "iris_overlayUV(" + input + ".w)";
            }
            case "vaUV2" -> switch (patch) {
                case DH_TERRAIN, DH_GENERIC -> "vec4(_vert_tex_light_coord * 256.0 - 8.0, 0.0, 1.0)";
                case COMPOSITE -> "vec4(240,240,0,1)";
                default -> "gl_MultiTexCoord1";
            };
            default -> throw new IllegalArgumentException("Unknown core vertex input " + name);
        };
        if (type == null) type = switch (name) {
            case "vaPosition", "vaNormal" -> "vec3";
            case "vaColor" -> "vec4";
            case "vaUV0" -> "vec2";
            default -> "ivec2";
        };
        String components = switch (type) {
            case "vec4", "ivec4", "uvec4" -> "";
            case "vec3", "ivec3", "uvec3" -> ".xyz";
            case "vec2", "ivec2", "uvec2" -> ".xy";
            default -> throw new IllegalArgumentException("Unsupported core input " + type + " " + name);
        };
        return type.startsWith("vec") ? value + components : type + "(" + value + components + ")";
    }
}
