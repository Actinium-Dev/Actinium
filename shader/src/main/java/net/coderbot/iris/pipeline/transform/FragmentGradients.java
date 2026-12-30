package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderIndex.hasStorageQualifier;

/** Reconstructs texture coordinate differences within the same primitive and framebuffer-aligned 2x2 pixel group. */
final class FragmentGradients {
    private record Shape(String coordinate, String gradient) {}

    private final ShaderIndex index;
    private final String prefix;
    private final Map<String, CompositeInterface.Slot> inputs = new Object2ObjectOpenHashMap<>();
    private final Map<String, String> neighbors = new Object2ObjectLinkedOpenHashMap<>();
    private final Set<String> functions = new ObjectOpenHashSet<>();
    private final Map<GLSLParser.Typeless_declarationContext, String> aliases = new Object2ObjectOpenHashMap<>();
    private final StringBuilder declarations = new StringBuilder();
    private boolean linked;
    private int serial;

    static boolean usesImplicitLod(ShaderIndex index) {
        return !index.callsTo("texture").isEmpty() || !index.callsTo("textureOffset").isEmpty()
            || !index.callsTo("textureProj").isEmpty() || !index.callsTo("textureProjOffset").isEmpty();
    }

    FragmentGradients(ShaderIndex index) {
        this.index = index;
        String candidate = "_vg_grad_";
        while (index.source().contains(candidate)) candidate += "_";
        prefix = candidate;
    }

    void rewrite(Transformer transformer) {
        for (String name : List.of("textureProj", "textureProjOffset")) {
            if (!index.callsTo(name).isEmpty()) throw unsupported(index.callsTo(name).get(0));
        }
        if (index.callsTo("texture").isEmpty() && index.callsTo("textureOffset").isEmpty()) return;
        for (var slot : new CompositeInterface(index, false).slots) inputs.put(slot.expression(), slot);
        for (var external : index.root().external_declaration()) {
            var fn = external.function_definition();
            if (fn != null) functions.add(fn.function_prototype().IDENTIFIER().getText());
        }
        for (var call : index.callsTo("texture")) rewrite(call, false);
        for (var call : index.callsTo("textureOffset")) rewrite(call, true);
        declarations().lines().forEach(transformer::injectVariable);
    }

    private static IllegalArgumentException unsupported(ParseTree expression) {
        return new IllegalArgumentException("Composite replay requires explicit textureGrad or textureLod for " + expression.getText());
    }

    private void rewrite(GLSLParser.Postfix_expressionContext call, boolean offset) {
        var args = GlslAstHelpers.argsOf(call);
        String sampler = GlslAstHelpers.firstImageIdentifier(call);
        var variable = ShaderIndex.variableAt(call, sampler);
        if (variable == null) throw unsupported(call);
        String type = variable.type().type_specifier_nonarray().getText();
        if (type.startsWith("isampler") || type.startsWith("usampler")) type = type.substring(1);
        if (!type.startsWith("sampler") && functions.contains(GlslAstHelpers.extractCallName(call))) return;
        if (type.startsWith("sampler2DRect")) return;
        Shape shape = switch (type) {
            case "sampler1D" -> new Shape("float", "");
            case "sampler1DArray" -> new Shape("vec2", ".x");
            case "sampler1DShadow", "sampler1DArrayShadow" -> new Shape("vec3", ".x");
            case "sampler2D" -> new Shape("vec2", "");
            case "sampler2DArray", "sampler2DShadow" -> new Shape("vec3", ".xy");
            case "sampler2DArrayShadow" -> new Shape("vec4", ".xy");
            case "sampler3D", "samplerCube" -> new Shape("vec3", "");
            case "samplerCubeArray", "samplerCubeShadow" -> new Shape("vec4", ".xyz");
            default -> throw unsupported(call);
        };
        int biasIndex = offset ? 3 : 2;
        if (args.size() < biasIndex || args.size() > biasIndex + 1) throw unsupported(call);
        for (var nested : GlslAstHelpers.collectAll(call, GLSLParser.Postfix_expressionContext.class)) {
            if (nested == call) continue;
            String name = GlslAstHelpers.extractCallName(nested);
            if ("texture".equals(name) || "textureOffset".equals(name)) throw unsupported(nested);
        }
        String base = prefix + "base" + serial++;
        declarations.append(shape.coordinate).append(' ').append(base).append(";\n");
        String factor = prefix + "step";
        StringBuilder sample = new StringBuilder("(").append(base).append(" = (").append(text(args.get(1))).append("), ");
        if (args.size() > biasIndex) {
            factor = base + "Scale";
            declarations.append("vec2 ").append(factor).append(";\n");
            // Uniformly scaling the gradients shifts log2(rho) by the supplied bias.
            sample.append(factor).append(" = ").append(prefix).append("step * exp2(float(").append(text(args.get(biasIndex))).append(")), ");
        }
        sample.append(offset ? "textureGradOffset(" : "textureGrad(").append(text(args.get(0))).append(", ").append(base);
        for (String axis : List.of("x", "y")) {
            String point = neighbor(args.get(1), axis);
            sample.append(", ((").append(point).append(')').append(shape.gradient).append(" - ").append(base)
                .append(shape.gradient).append(") * ").append(factor).append('.').append(axis);
        }
        if (offset) sample.append(", ").append(text(args.get(2)));
        sample.append("))");
        GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(sample.toString(), GLSLParser::postfix_expression));
    }

    private String neighbor(ParseTree node, String axis) {
        if (node instanceof GLSLParser.Field_selectionContext) return node.getText();
        if (node instanceof GLSLParser.Assignment_operatorContext) throw unsupported(node);
        if (node instanceof GLSLParser.Postfix_expressionContext p) {
            if (p.INC_OP() != null || p.DEC_OP() != null) throw unsupported(p);
            if (p.LEFT_PAREN() != null && p.type_specifier() == null) throw unsupported(p);
            var slot = inputs.get(p.getText());
            if (slot != null) {
                var variable = ShaderIndex.variableAt(p, p.getStart().getText());
                if (variable == null || variable.global()) {
                    if ("flat".equals(slot.interpolation())) return text(p);
                    return neighbors.computeIfAbsent(slot.expression(), key -> {
                        String name = prefix + "input" + neighbors.size();
                        declarations.append(slot.type()).append(' ').append(name).append("x, ").append(name).append("y;\n");
                        return name;
                    }) + axis;
                }
            }
        }
        if (node instanceof GLSLParser.Unary_expressionContext u && (u.INC_OP() != null || u.DEC_OP() != null)) throw unsupported(u);
        if (node instanceof GLSLParser.Variable_identifierContext v) {
            String name = v.getText();
            if (name.equals("gl_FragCoord")) {
                var parent = v.getParent().getParent().getParent();
                if (!(parent instanceof GLSLParser.Postfix_expressionContext p) || p.DOT() == null
                    || !p.field_selection().getText().matches("[xy]{1,4}")) throw unsupported(parent);
                String step = axis.equals("x") ? ".x, 0.0" : ".y, 0.0";
                return "(gl_FragCoord + vec4(" + prefix + "step" + step + ", 0.0, 0.0))";
            }
            var variable = ShaderIndex.variableAt(v, name);
            if (variable == null) throw unsupported(v);
            var spec = GlslAstHelpers.enclosingOfType(variable.type(), GLSLParser.Fully_specified_typeContext.class);
            if (spec == null) throw unsupported(v);
            var q = spec.type_qualifier();
            if (variable.global() && (hasStorageQualifier(q, "uniform") || hasStorageQualifier(q, "const"))) return name;
            var list = GlslAstHelpers.enclosingOfType(spec, GLSLParser.Init_declarator_listContext.class);
            if (list == null || variable.array()) throw unsupported(v);
            for (var alias : ShaderIndex.declarators(list)) {
                if (alias.IDENTIFIER() == null || !name.equals(alias.IDENTIFIER().getText()) || alias.initializer() == null) continue;
                String temp = aliases.get(alias);
                if (temp == null) {
                    checkImmutable(name, variable);
                    // Evaluate in the declaration's scope, before a nested block can shadow any initializer input.
                    var init = alias.initializer();
                    String dx = neighbor(init, "x");
                    String dy = neighbor(init, "y");
                    temp = prefix + "alias" + aliases.size();
                    aliases.put(alias, temp);
                    declarations.append(variable.type().getText()).append(' ').append(temp).append("x, ").append(temp).append("y;\n");
                    String replacement = "(" + temp + "x = (" + dx + "), " + temp + "y = (" + dy + "), " + text(init) + ")";
                    GlslAstHelpers.replaceNode(init, ShaderParser.parseSnippet(replacement, GLSLParser::initializer));
                }
                return temp + axis;
            }
            throw unsupported(v);
        }
        if (node.getChildCount() == 0) return node.getText();
        var out = new StringJoiner(" ");
        for (int i = 0; i < node.getChildCount(); i++) out.add(neighbor(node.getChild(i), axis));
        return out.toString();
    }

    private void checkImmutable(String name, ShaderIndex.Variable target) {
        for (var ref : GlslAstHelpers.collectAll(index.root(), GLSLParser.Variable_identifierContext.class)) {
            if (!name.equals(ref.getText())) continue;
            var variable = ShaderIndex.variableAt(ref, name);
            if (variable == null || variable.type() != target.type()) continue;
            for (ParseTree child = ref, parent = ref.getParent(); parent != null; child = parent, parent = parent.getParent()) {
                if (parent instanceof GLSLParser.Assignment_expressionContext a && a.unary_expression() == child
                    || parent instanceof GLSLParser.Unary_expressionContext u && (u.INC_OP() != null || u.DEC_OP() != null)
                    || parent instanceof GLSLParser.Postfix_expressionContext p && (p.INC_OP() != null || p.DEC_OP() != null))
                    throw unsupported(parent);
                if (parent instanceof GLSLParser.Function_call_parametersContext args
                    && args.getParent() instanceof GLSLParser.Postfix_expressionContext call) {
                    String callee = GlslAstHelpers.extractCallName(call);
                    if (callee != null && (functions.contains(callee) || switch (callee) {
                        case "modf", "frexp", "uaddCarry", "usubBorrow", "umulExtended", "imulExtended" -> true;
                        default -> false;
                    })) throw unsupported(call);
                }
                if (parent instanceof GLSLParser.Simple_statementContext) break;
            }
        }
    }

    private String declarations() {
        return serial == 0 ? "" : "vec2 " + prefix + "step;\n" + declarations;
    }

    void begin(StringBuilder out) {
        if (serial != 0) out.append(prefix).append("step = vec2(1 - 2 * (_vg_pixel & 1));\n");
    }

    void interpolate(StringBuilder out, String quad, List<CompositeVaryings.Link> links) {
        if (neighbors.isEmpty()) return;
        int resolved = 0;
        for (String axis : List.of("x", "y")) {
            // Helper pixels can lie outside the triangle. Extrapolate its plane even across the strip diagonal.
            out.append("""
                {
                ivec2 delta = ivec2(%s);
                vec3 point = vec3((vec2(px + delta) * 2.0 + 1.0 - vec2(_vg_target_size)) / vec2(_vg_target_size), 1.0);
                vec3 affineWeights, smoothWeights;
                vec2 depth;
                @coverage(@tri, point, affineWeights, smoothWeights, depth, false);
                """.formatted(axis.equals("x") ? "int(" + prefix + "step.x), 0" : "0, int(" + prefix + "step.y)").replace("@", quad));
            for (var link : links) {
                String name = neighbors.get(link.input().expression());
                if (name == null) continue;
                resolved++;
                String weights = "noperspective".equals(link.input().interpolation()) ? "affineWeights" : "smoothWeights";
                out.append(name).append(axis).append(" = ");
                for (String component : List.of("x", "y", "z")) {
                    if (!component.equals("x")) out.append(" + ");
                    out.append(link.name()).append('[').append(quad).append("tri.").append(component).append("] * ")
                        .append(weights).append('.').append(component);
                }
                out.append(";\n");
            }
            out.append("}\n");
        }
        linked = resolved == neighbors.size() * 2;
    }

    void verify() {
        if (!neighbors.isEmpty() && !linked) {
            throw new IllegalArgumentException("Composite texture gradients require linked vertex outputs for " + neighbors.keySet());
        }
    }

    private static String text(ParseTree node) {
        return GlslTransformUtils.getFormattedShader(node, "").trim();
    }
}
