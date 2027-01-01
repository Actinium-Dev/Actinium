package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.ungroup;

/** A helper can discard while evaluating a storage index or value, before the caller checks its discard flag. */
final class FragmentStorage {
    private record Field(String type, int rank) {
        Field element() {
            if (rank > 0) return new Field(type, rank - 1);
            if (type.contains("mat")) return new Field((type.startsWith("d") ? "dvec" : "vec") + type.charAt(type.length() - 1), 0);
            return swizzle(1);
        }

        Field swizzle(int width) {
            int vec = type.indexOf("vec");
            if (vec < 0) throw new IllegalArgumentException("Cannot select a vector component of " + type);
            String scalar = switch (type.charAt(0)) {
                case 'i' -> "int";
                case 'u' -> "uint";
                case 'd' -> "double";
                case 'b' -> "bool";
                default -> "float";
            };
            return new Field(width == 1 ? scalar : type.substring(0, vec) + "vec" + width, 0);
        }
    }

    private final Map<String, Field> variables = new Object2ObjectOpenHashMap<>();
    private final Map<String, Map<String, Field>> structs = new Object2ObjectOpenHashMap<>();
    private final ShaderIndex index;
    private final StorageWrites.GuardedCalls calls;
    private final String flag;
    private int serial;

    FragmentStorage(ShaderIndex index, String flag, StorageWrites.GuardedCalls calls) {
        this.index = index;
        this.calls = calls;
        this.flag = flag;
        for (var d : index.globalDeclarations()) {
            if (d.struct_declaration_list() == null || !ShaderIndex.hasStorageQualifier(d.type_qualifier(), "buffer")) continue;
            if (d.IDENTIFIER().size() == 1) {
                variables.putAll(fields(d.struct_declaration_list()));
            } else {
                String block = d.IDENTIFIER(0).getText();
                structs.put(block, fields(d.struct_declaration_list()));
                variables.put(d.IDENTIFIER(1).getText(), new Field(block, rank(d.array_specifier())));
            }
        }
        for (var s : GlslAstHelpers.collectAll(index.root(), GLSLParser.Struct_specifierContext.class)) {
            if (s.IDENTIFIER() != null) structs.put(s.IDENTIFIER().getText(), fields(s.struct_declaration_list()));
        }
    }

    private static Map<String, Field> fields(GLSLParser.Struct_declaration_listContext list) {
        var result = new Object2ObjectOpenHashMap<String, Field>();
        for (var group : list.struct_declaration()) {
            var type = group.type_specifier();
            for (var d : group.struct_declarator_list().struct_declarator()) {
                result.put(d.IDENTIFIER().getText(), new Field(type.type_specifier_nonarray().getText(),
                    rank(type.array_specifier()) + rank(d.array_specifier())));
            }
        }
        return result;
    }

    private static int rank(GLSLParser.Array_specifierContext a) {
        return a == null ? 0 : a.dimension().size();
    }

    void guard(ParserRuleContext op) {
        if (variables.isEmpty()) return;
        ParserRuleContext target;
        if (op instanceof GLSLParser.Assignment_expressionContext a && a.assignment_operator() != null) {
            target = a.unary_expression();
        } else if (op instanceof GLSLParser.Unary_expressionContext u && (u.INC_OP() != null || u.DEC_OP() != null)) {
            target = u.unary_expression();
        } else if (op instanceof GLSLParser.Postfix_expressionContext p && (p.INC_OP() != null || p.DEC_OP() != null)) {
            target = p.postfix_expression();
        } else if (op instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_PAREN() != null) {
            var helper = calls.outputs.get(p);
            if (helper != null) {
                guardCopyOut(p, helper);
                return;
            }
            if (!calls.atomics.contains(p)) return;
            target = GlslAstHelpers.argsOf(p).get(0);
        } else {
            return;
        }
        var sequence = new ObjectArrayList<String>();
        var type = resolve(target, sequence, null);
        if (type == null) return;
        if (op instanceof GLSLParser.Assignment_expressionContext a) {
            String operator = a.assignment_operator().getText();
            String value = text(a.assignment_expression());
            if (!operator.equals("=")) value = text(target) + " " + operator.substring(0, operator.length() - 1) + " (" + value + ")";
            String tmp = capture(op, sequence, type, value);
            sequence.add(flag + " ? " + tmp + " : (" + text(target) + " = " + tmp + ")");
            GlslAstHelpers.replaceNode(op, ShaderParser.parseSnippet(group(sequence), GLSLParser::assignment_expression));
        } else if (op instanceof GLSLParser.Postfix_expressionContext call && call.LEFT_PAREN() != null) {
            var args = GlslAstHelpers.argsOf(call);
            String name = GlslAstHelpers.extractCallName(call);
            int values = "atomicCompSwap".equals(name) ? 2 : 1;
            for (int i = 1; i <= values; i++) {
                String tmp = capture(op, sequence, type, text(args.get(i)));
                GlslAstHelpers.replaceNode(args.get(i), ShaderParser.parseSnippet(tmp, GLSLParser::assignment_expression));
            }
            sequence.add("atomicStore".equals(name) ? "!" + flag + " && (" + text(op) + ", true)"
                : flag + " ? " + type + "(0) : " + text(op));
            GlslAstHelpers.replaceNode(op, ShaderParser.parseSnippet(group(sequence), GLSLParser::postfix_expression));
        } else {
            sequence.add(flag + " ? " + type + "(0) : " + text(op));
            GlslAstHelpers.replaceNode(op, op instanceof GLSLParser.Unary_expressionContext
                ? ShaderParser.parseSnippet(group(sequence), GLSLParser::unary_expression)
                : ShaderParser.parseSnippet(group(sequence), GLSLParser::postfix_expression));
        }
    }

    // Exiting a lowered helper still performs GLSL copy-out. Only the caller knows if that exit was a discard.
    private void guardCopyOut(GLSLParser.Postfix_expressionContext call, GLSLParser.Function_prototypeContext helper) {
        var params = helper.function_parameters().parameter_declaration();
        var args = GlslAstHelpers.argsOf(call);
        var sequence = new ObjectArrayList<String>();
        var writes = new ObjectArrayList<String>();
        for (int i = 0; i < params.size(); i++) {
            var param = params.get(i);
            boolean inout = ShaderIndex.hasStorageQualifier(param.type_qualifier(), "inout");
            if (!inout && !ShaderIndex.hasStorageQualifier(param.type_qualifier(), "out")) continue;
            var arg = args.get(i);
            String type = resolve(arg, sequence, param);
            if (type == null) continue;
            String target = text(arg);
            String tmp = inout ? capture(call, sequence, type, target) : declare(call, type);
            GlslAstHelpers.replaceNode(arg, ShaderParser.parseSnippet(tmp, GLSLParser::assignment_expression));
            writes.add("!" + flag + " && (" + target + " = " + tmp + ", true)");
        }
        if (writes.isEmpty()) return;
        String resultType = helper.fully_specified_type().type_specifier().getText();
        String result = null;
        if (resultType.equals("void")) sequence.add(text(call));
        else result = capture(call, sequence, resultType, text(call));
        sequence.addAll(writes);
        if (result != null) sequence.add(result);
        GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(group(sequence), GLSLParser::postfix_expression));
    }

    private String resolve(ParserRuleContext target, List<String> sequence, GLSLParser.Parameter_declarationContext param) {
        var path = new ArrayDeque<GLSLParser.Postfix_expressionContext>();
        var base = ungroup(target);
        while (base instanceof GLSLParser.Postfix_expressionContext p && (p.LEFT_BRACKET() != null || p.DOT() != null)) {
            path.addFirst(p);
            base = ungroup(p.postfix_expression());
        }
        var field = variables.get(base.getText());
        if (field == null || ShaderIndex.variableAt(base, base.getText()) != null) return null;
        for (var part : path) {
            if (part.LEFT_BRACKET() != null) {
                var subscript = part.integer_expression();
                String tmp = capture(target, sequence, "int", "int(" + text(subscript) + ")");
                GlslAstHelpers.replaceNode(subscript, ShaderParser.parseSnippet(tmp, GLSLParser::integer_expression));
                field = field.element();
            } else {
                var members = structs.get(field.type());
                String member = part.field_selection().getText();
                field = members == null ? field.swizzle(member.length()) : members.get(member);
            }
        }
        if (field.rank() != 0) {
            if (param == null) throw new IllegalArgumentException("Cannot guard a whole SSBO array assignment after discard");
            return StorageWrites.parameterType(param);
        }
        return field.type();
    }

    private String capture(ParserRuleContext op, List<String> sequence, String type, String value) {
        String name = declare(op, type);
        sequence.add(name + " = (" + value + ")");
        return name;
    }

    private String declare(ParserRuleContext op, String type) {
        String name;
        do name = "_vg_discardValue" + serial++; while (!index.occurrences(name).isEmpty());
        var function = GlslAstHelpers.enclosingOfType(op, GLSLParser.Function_definitionContext.class);
        var list = function.compound_statement_no_new_scope().statement_list();
        var declaration = ShaderParser.parseSnippet(type + " " + name + ";", GLSLParser::statement);
        declaration.setParent(list);
        list.children.add(0, declaration);
        return name;
    }

    private static String group(List<String> sequence) {
        return "(" + String.join(", ", sequence) + ")";
    }

    private static String text(ParserRuleContext node) {
        return GlslTransformUtils.getFormattedShader(node, "").trim();
    }
}
