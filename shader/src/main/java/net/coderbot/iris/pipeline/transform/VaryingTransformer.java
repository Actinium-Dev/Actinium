package net.coderbot.iris.pipeline.transform;

import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

/** Interpolation and geometry emission for generated varyings. */
final class VaryingTransformer {
    private VaryingTransformer() {}

    private static int textureCoordCount(Transformer vertex) {
        // The default vertex writes three sets. A dynamic writer can use any legacy texture unit.
        int[] count = {0};
        vertex.mutateTree(tree -> {
            for (var access : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                if (access.integer_expression() == null || !access.postfix_expression().getText().equals("gl_TexCoord")) continue;
                String index = access.integer_expression().getText();
                if (index.length() != 1 || index.charAt(0) < '0' || index.charAt(0) > '7') {
                    count[0] = 8;
                    return;
                }
                count[0] = Math.max(count[0], index.charAt(0) - '0' + 1);
            }
        });
        return count[0] == 0 ? 8 : count[0];
    }

    static void connectTextureCoords(Map<PatchShaderType, Transformer> stages) {
        Transformer vertex = stages.get(PatchShaderType.VERTEX);
        if (!vertex.containsCall("gl_TexCoord")) return;
        Transformer fragment = stages.get(PatchShaderType.FRAGMENT);
        int count = textureCoordCount(vertex);
        String declaration = "vec4[" + count + "] iris_TexCoord;";
        vertex.rename("gl_TexCoord", "iris_TexCoord");
        if (fragment == null || !fragment.containsCall("gl_TexCoord")) {
            vertex.injectVariable(declaration);
            return;
        }
        fragment.rename("gl_TexCoord", "iris_TexCoord");
        Transformer control = stages.get(PatchShaderType.TESS_CONTROL);
        Transformer evaluation = stages.get(PatchShaderType.TESS_EVAL);
        Transformer geometry = stages.get(PatchShaderType.GEOMETRY);
        if (control == null && evaluation == null && geometry == null) {
            vertex.injectVariable("out " + declaration);
            fragment.injectVariable("in " + declaration);
            return;
        }

        // Interface blocks keep the per-vertex array indexable before GLSL 4.30 arrays of arrays.
        String fields = " { " + declaration + " }";
        String input = "IrisTexVertex";
        vertex.injectVariable("out " + input + fields + ";");
        if (control != null) {
            control.injectVariable("in " + input + fields + " iris_TexIn[];");
            input = "IrisTexControl";
            control.injectVariable("out " + input + fields + " iris_TexOut[];");
            control.prependMain("iris_TexOut[gl_InvocationID].iris_TexCoord = iris_TexIn[gl_InvocationID].iris_TexCoord;");
        }
        if (evaluation != null) {
            evaluation.injectVariable("in " + input + fields + " iris_TexIn[];");
            input = "IrisTexEval";
            evaluation.injectVariable("out " + input + fields + ";");
            evaluation.mutateTree(tree -> {
                // Dynamic indexing here can corrupt neighboring varyings on NVIDIA without a control stage.
                String domain = domain(tree);
                for (int i = 0; i < count; i++) {
                    String value = interpolate(domain, "iris_TexIn[%d].iris_TexCoord[" + i + "]");
                    evaluation.prependMain("iris_TexCoord[" + i + "] = " + value + ";");
                }
            });
        }
        if (geometry != null) {
            geometry.injectVariable("in " + input + fields + " iris_TexIn[];");
            input = "IrisTexGeometry";
            geometry.injectVariable("out " + input + fields + ";");
            forwardGeometry(geometry, "iris_TexCoord = iris_TexIn[iris_VaryingVertexIndex].iris_TexCoord;");
        }
        fragment.injectVariable("in " + input + fields + ";");
    }

    static void connectLegacyInputs(Map<PatchShaderType, Transformer> stages) {
        Transformer fragment = stages.get(PatchShaderType.FRAGMENT);
        if (fragment == null) return;
        connect(stages, fragment, "vec4", "iris_FrontColor");
        connect(stages, fragment, "float", "iris_FogFragCoord");
    }

    private static void connect(Map<PatchShaderType, Transformer> stages, Transformer fragment, String type, String name) {
        if (!fragment.containsCall(name)) return;
        String input = name;
        Transformer control = stages.get(PatchShaderType.TESS_CONTROL);
        if (control != null) {
            control.injectVariable("in " + type + " " + name + "[];");
            control.injectVariable("out " + type + " " + name + "TCS[];");
            control.prependMain(name + "TCS[gl_InvocationID] = " + name + "[gl_InvocationID];");
            input = name + "TCS";
        }
        Transformer evaluation = stages.get(PatchShaderType.TESS_EVAL);
        if (evaluation != null) {
            String indexed = input + "[%d]";
            evaluation.injectVariable("in " + type + " " + input + "[];");
            evaluation.injectVariable("out " + type + " " + name + "TES;");
            evaluation.mutateTree(tree -> evaluation.prependMain(name + "TES = " + interpolate(domain(tree), indexed) + ";"));
            input = name + "TES";
        }
        Transformer geometry = stages.get(PatchShaderType.GEOMETRY);
        if (geometry != null) {
            geometry.injectVariable("in " + type + " " + input + "[];");
            geometry.injectVariable("out " + type + " " + name + "GS;");
            forwardGeometry(geometry, name + "GS = " + input + "[iris_VaryingVertexIndex];");
            input = name + "GS";
        }
        fragment.rename(name, input);
    }

    static String domain(ParseTree evaluation) {
        return GlslAstHelpers.collectAll(evaluation, GLSLParser.Layout_qualifier_idContext.class).stream()
            .map(GLSLParser.Layout_qualifier_idContext::getText)
            .filter(id -> id.equals("triangles") || id.equals("quads") || id.equals("isolines"))
            .findFirst().orElseThrow(() -> new IllegalArgumentException("Missing tessellation domain"));
    }

    static String interpolate(String domain, String indexedInput) {
        String expression = switch (domain) {
            case "triangles" -> "%1$s * gl_TessCoord.x + %2$s * gl_TessCoord.y + %3$s * gl_TessCoord.z";
            case "quads" -> "mix(mix(%1$s, %2$s, gl_TessCoord.x), mix(%3$s, %4$s, gl_TessCoord.x), gl_TessCoord.y)";
            case "isolines" -> "mix(%1$s, %2$s, gl_TessCoord.x)";
            default -> throw new IllegalArgumentException("Unknown tessellation domain " + domain);
        };
        return expression.formatted(indexedInput.formatted(0), indexedInput.formatted(1),
            indexedInput.formatted(2), indexedInput.formatted(3));
    }

    static void forwardGeometry(Transformer geometry, String assignments) {
        // All generated outputs must be written before each emission, including glint and DH data.
        boolean[] extended = {false};
        geometry.mutateTree(tree -> {
            for (var external : tree.external_declaration()) {
                var function = external.function_definition();
                if (function == null || !"iris_VaryingForward".equals(function.function_prototype().IDENTIFIER().getText())) continue;
                var body = function.compound_statement_no_new_scope();
                var previous = ShaderPrinter.getFormattedShader(body);
                var combined = previous.substring(0, previous.lastIndexOf('}')) + assignments + " }";
                GlslAstHelpers.replaceNode(body, ShaderParser.parseSnippet(combined, GLSLParser::compound_statement_no_new_scope));
                extended[0] = true;
                return;
            }
        });
        if (extended[0]) return;
        geometry.injectVariable("int iris_VaryingInputIndex = 0;");
        geometry.injectVariable("int iris_VaryingVertexIndex = 0;");
        geometry.mutateTree(tree -> {
            for (var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                if (expression.field_selection() == null || !expression.field_selection().getText().equals("gl_Position")) continue;
                var array = expression.postfix_expression();
                if (array.integer_expression() == null || !array.postfix_expression().getText().equals("gl_in")) continue;
                var index = array.integer_expression();
                String value = ShaderPrinter.getFormattedShader(index);
                GlslAstHelpers.replaceNode(index, ShaderParser.parseSnippet("(iris_VaryingInputIndex = int(" + value + "))", GLSLParser::integer_expression));
            }
            // EmitVertex has no index. Preserve the input selected by the last position assignment.
            for (var assignment : GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class)) {
                if (assignment.unary_expression() == null || !assignment.unary_expression().getText().equals("gl_Position")) continue;
                String value = ShaderPrinter.getFormattedShader(assignment);
                String tracked = "(" + value + ", iris_VaryingVertexIndex = iris_VaryingInputIndex, gl_Position)";
                GlslAstHelpers.replaceNode(assignment, ShaderParser.parseSnippet(tracked, GLSLParser::assignment_expression));
            }
            for (var call : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                String name = GlslAstHelpers.extractCallName(call);
                if (!"EmitVertex".equals(name) && !"EmitStreamVertex".equals(name)) continue;
                String emit = "(iris_VaryingForward(), " + ShaderPrinter.getFormattedShader(call) + ")";
                GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(emit, GLSLParser::postfix_expression));
            }
        });
        geometry.injectFunction("void iris_VaryingForward() { " + assignments + " }");
    }
}
