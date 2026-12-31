package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

/**
 * Derivatives inside divergent branches can read stale values from inactive lanes of a 2x2 quad.
 * Hoist calls only across branches that preserve their operands.
 */
public final class DerivativeHoisting {

    private static final String PREFIX = "angelica_derivative_";

    private static final Set<String> DERIVATIVES = Set.of(
        "dFdx", "dFdy", "fwidth",
        "dFdxFine", "dFdyFine", "fwidthFine",
        "dFdxCoarse", "dFdyCoarse", "fwidthCoarse");

    private static final Object2ObjectMap<String, IntSet> BUILTIN_OUT_PARAMS = Object2ObjectMaps.unmodifiable(
        new Object2ObjectOpenHashMap<>(Map.of(
            "modf", IntSets.singleton(1),
            "frexp", IntSets.singleton(1),
            "uaddCarry", IntSets.singleton(2),
            "usubBorrow", IntSets.singleton(2),
            "umulExtended", ReadOnlyIntSets.view(new IntOpenHashSet(new int[]{2, 3})),
            "imulExtended", ReadOnlyIntSets.view(new IntOpenHashSet(new int[]{2, 3})))));

    private static final String UNKNOWN = "*";

    private DerivativeHoisting() {}

    private record Operand(String name, @Nullable String swizzle) {}

    private record DerivativeCall(GLSLParser.Postfix_expressionContext call, String callee) {}

    public static void collectEdits(ShaderIndex index, List<Edit> edits) {
        final ObjectArrayList<DerivativeCall> calls = new ObjectArrayList<>();
        for (String callee : DERIVATIVES) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(callee)) calls.add(new DerivativeCall(call, callee));
        }
        if (calls.isEmpty()) return;
        calls.sort(Comparator.comparingInt(c -> startIdx(c.call())));

        final String source = index.source();
        final Functions functions = new Functions(index);
        final int earlierEditCount = edits.size();
        final Map<GLSLParser.Selection_statementContext, Effects> ifEffects = new Object2ObjectOpenHashMap<>();
        final Object2ObjectMap<GLSLParser.Selection_statementContext, StringBuilder> declarations = new Object2ObjectLinkedOpenHashMap<>();
        final Map<String, String> hoisted = new Object2ObjectOpenHashMap<>();
        boolean checkedDirectives = false;

        final var calls1Size = calls.size();

        final Object[] calls1Array = calls.elements();

        for (int calls1Index = 0; calls1Index < calls1Size; calls1Index++) {

            DerivativeCall derivative = (DerivativeCall) calls1Array[calls1Index];
            final GLSLParser.Postfix_expressionContext call = derivative.call();
            final GLSLParser.Function_call_parametersContext params = call.function_call_parameters();
            if (params == null || params.assignment_expression().size() != 1) continue;
            final GLSLParser.Assignment_expressionContext arg = params.assignment_expression(0);
            final Operand operand = operand(arg);
            if (operand == null) continue;

            final var declared = ShaderIndex.variableAt(call, operand.name());
            if (declared == null || declared.array()) continue;
            final String type = resultType(declared.type().getText(), operand.swizzle());
            if (type == null) continue;

            final GLSLParser.Selection_statementContext target = outermostSafeIf(call, operand.name(), declared.global(), functions, ifEffects);
            if (target == null) continue;
            if (!checkedDirectives) {
                if (index.directives().hasConditionalOrMacro()) return;
                checkedDirectives = true;
            }

            final String callee = derivative.callee();
            final String argText = sliceWithEdits(source, startIdx(arg), stopIdx(arg), edits.subList(0, earlierEditCount));
            final String key = startIdx(target) + "|" + callee + "|" + argText;
            String variable = hoisted.get(key);
            if (variable == null) {
                variable = PREFIX + hoisted.size();
                hoisted.put(key, variable);
                declarations.computeIfAbsent(target, k -> new StringBuilder())
                    .append(type).append(' ').append(variable).append(" = ").append(callee).append('(').append(argText).append(");\n")
                    .append(indentBefore(source, startIdx(target)));
            }
            edits.add(new Edit(startIdx(call), stopIdx(call), variable));
        }

        for (var iterator = FastutilIterators.fastIterator(declarations); iterator.hasNext(); ) {
            var e = iterator.next();
            final int at = startIdx(e.getKey());
            edits.add(new Edit(at, at - 1, e.getValue().toString()));
        }
    }

    private static GLSLParser.@Nullable Selection_statementContext outermostSafeIf(ParserRuleContext call, String name, boolean global, Functions functions,
                                                                                   Map<GLSLParser.Selection_statementContext, Effects> ifEffects) {
        final ObjectArrayList<GLSLParser.Selection_statementContext> enclosing = new ObjectArrayList<>();
        for (ParserRuleContext p = call.getParent(); p != null; p = p.getParent()) {
            if (p instanceof GLSLParser.Selection_rest_statementContext rest) {
                enclosing.add((GLSLParser.Selection_statementContext) rest.getParent());
            } else if (p instanceof GLSLParser.Iteration_statementContext || p instanceof GLSLParser.Switch_statementContext
                || p instanceof GLSLParser.Function_definitionContext) {
                break;
            }
        }
        final var enclosingSize = enclosing.size();
        final Object[] enclosingArray = enclosing.elements();
        for (int i = enclosingSize - 1; i >= 0; i--) {
            final GLSLParser.Selection_statementContext candidate = ((GLSLParser.Selection_statementContext) enclosingArray[i]);
            if (!inStatementList(candidate)) continue;
            Effects effects = ifEffects.get(candidate);
            if (effects == null) {
                effects = new Effects();
                collectEffects(candidate, functions, effects);
                ifEffects.put(candidate, effects);
            }
            if (effects.declared().contains(name) || writes(effects, name, global, functions)) continue;
            return candidate;
        }
        return null;
    }

    private static void collectEffects(ParseTree node, Functions functions, Effects effects) {
        final Set<String> written = effects.written();
        if (node instanceof GLSLParser.Typeless_declarationContext d && d.IDENTIFIER() != null) {
            effects.declared().add(d.IDENTIFIER().getText());
        } else if (node instanceof GLSLParser.ConditionContext c && c.IDENTIFIER() != null) {
            effects.declared().add(c.IDENTIFIER().getText());
        } else if (node instanceof GLSLParser.Assignment_expressionContext a && a.assignment_operator() != null) {
            written.add(lvalueName(a.unary_expression()));
        } else if (node instanceof GLSLParser.Unary_expressionContext u && (u.INC_OP() != null || u.DEC_OP() != null)) {
            written.add(lvalueName(u.unary_expression()));
        } else if (node instanceof GLSLParser.Postfix_expressionContext p) {
            if (p.INC_OP() != null || p.DEC_OP() != null) written.add(lvalueName(p.postfix_expression()));
            final String callee = functions.calleeNames.get(p);
            if (callee != null) {
                if (functions.names.contains(callee)) effects.called().add(callee);
                IntSet positions = functions.outParams.get(callee);
                if (positions == null) positions = BUILTIN_OUT_PARAMS.get(callee);
                if (positions != null && p.function_call_parameters() != null) {
                    final List<GLSLParser.Assignment_expressionContext> args = p.function_call_parameters().assignment_expression();
                    for (var iterator = positions.iterator(); iterator.hasNext(); ) {
                        int i = iterator.nextInt();
                        if (i < args.size()) written.add(lvalueName(args.get(i)));
                    }
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectEffects(node.getChild(i), functions, effects);
        }
    }

    private static @Nullable Operand operand(GLSLParser.Assignment_expressionContext arg) {
        if (arg.assignment_operator() != null) return null;
        final GLSLParser.Constant_expressionContext c = arg.constant_expression();
        if (c == null || c.QUESTION() != null) return null;
        final GLSLParser.Unary_expressionContext u = c.binary_expression().unary_expression();
        if (u == null || u.postfix_expression() == null) return null;
        final GLSLParser.Postfix_expressionContext p = u.postfix_expression();

        final String name = variableName(p);
        if (name != null) return new Operand(name, null);
        if (p.DOT() == null || p.field_selection() == null || p.field_selection().variable_identifier() == null) return null;
        final String base = variableName(p.postfix_expression());
        return base == null ? null : new Operand(base, p.field_selection().variable_identifier().getText());
    }

    private static @Nullable String variableName(@Nullable GLSLParser.Postfix_expressionContext p) {
        if (p == null || p.primary_expression() == null || p.primary_expression().variable_identifier() == null) return null;
        return p.primary_expression().variable_identifier().getText();
    }

    private static @Nullable String resultType(String declaredType, @Nullable String swizzle) {
        final int size = switch (declaredType) {
            case "float" -> 1;
            case "vec2" -> 2;
            case "vec3" -> 3;
            case "vec4" -> 4;
            default -> 0;
        };
        if (size == 0) return null;
        if (swizzle == null) return declaredType;
        if (size == 1 || swizzle.isEmpty() || swizzle.length() > 4) return null;
        for (String set : new String[] { "xyzw", "rgba", "stpq" }) {
            boolean all = true;
            for (int i = 0; i < swizzle.length(); i++) {
                final int component = set.indexOf(swizzle.charAt(i));
                if (component < 0 || component >= size) { all = false; break; }
            }
            if (all) return swizzle.length() == 1 ? "float" : "vec" + swizzle.length();
        }
        return null;
    }

    private static List<GLSLParser.Parameter_declarationContext> parameters(GLSLParser.Function_prototypeContext prototype) {
        final GLSLParser.Function_parametersContext params = prototype.function_parameters();
        return params == null ? List.of() : params.parameter_declaration();
    }

    private static @Nullable String parameterName(GLSLParser.Parameter_declarationContext param) {
        final GLSLParser.Parameter_declaratorContext d = param.parameter_declarator();
        return d == null || d.IDENTIFIER() == null ? null : d.IDENTIFIER().getText();
    }

    private static String sliceWithEdits(String source, int start, int stop, List<Edit> edits) {
        final List<Edit> inside = new ObjectArrayList<>();
        for (Edit e : edits) {
            if (e.startIdx() >= start && e.startIdx() <= stop && e.stopIdx() <= stop) {
                inside.add(new Edit(e.startIdx() - start, e.stopIdx() - start, e.replacement()));
            }
        }
        return GlslVulkanPreprocess.applyEdits(source.substring(start, stop + 1), inside);
    }

    private static boolean inStatementList(GLSLParser.Selection_statementContext s) {
        return s.getParent() instanceof GLSLParser.Simple_statementContext simple
            && simple.getParent() instanceof GLSLParser.StatementContext statement
            && statement.getParent() instanceof GLSLParser.Statement_listContext list
            && !(list.getParent() instanceof GLSLParser.Switch_statementContext);
    }

    private static boolean writes(Effects effects, String name, boolean global, Functions functions) {
        if (effects.written().contains(name) || effects.written().contains(UNKNOWN)) return true;
        if (!global) return false;
        for (String callee : effects.called()) {
            final Set<String> w = functions.globalWrites(callee);
            if (w.contains(name) || w.contains(UNKNOWN)) return true;
        }
        return false;
    }

    private record Effects(Set<String> declared, Set<String> written, Set<String> called) {
        Effects() {
            this(new ObjectOpenHashSet<>(), new ObjectOpenHashSet<>(), new ObjectOpenHashSet<>());
        }
    }

    private static String lvalueName(@Nullable ParserRuleContext lvalue) {
        if (lvalue == null) return UNKNOWN;
        final Token start = lvalue.getStart();
        return start != null && start.getType() == GLSLLexer.IDENTIFIER ? start.getText() : UNKNOWN;
    }

    private static String indentBefore(String source, int at) {
        int lineStart = at;
        while (lineStart > 0 && (source.charAt(lineStart - 1) == ' ' || source.charAt(lineStart - 1) == '\t')) lineStart--;
        return source.substring(lineStart, at);
    }

    private static final class Functions {
        final Object2ObjectMap<String, IntSet> outParams = new Object2ObjectOpenHashMap<>();
        final Set<String> names = new ObjectOpenHashSet<>();
        final Map<GLSLParser.Postfix_expressionContext, String> calleeNames = new Object2ObjectOpenHashMap<>();
        private final ObjectArrayList<GLSLParser.Function_definitionContext> definitions = new ObjectArrayList<>();
        private @Nullable Map<String, Set<String>> globalWrites;

        Functions(ShaderIndex index) {
            for (GLSLParser.External_declarationContext external : index.root().external_declaration()) {
                final GLSLParser.Function_prototypeContext prototype;
                if (external.function_definition() != null) {
                    definitions.add(external.function_definition());
                    prototype = external.function_definition().function_prototype();
                } else if (external.declaration() != null) {
                    prototype = external.declaration().function_prototype();
                } else {
                    prototype = null;
                }
                if (prototype == null || prototype.IDENTIFIER() == null) continue;
                final String name = prototype.IDENTIFIER().getText();
                names.add(name);
                final List<GLSLParser.Parameter_declarationContext> params = parameters(prototype);
                for (int i = 0; i < params.size(); i++) {
                    final GLSLParser.Type_qualifierContext q = params.get(i).type_qualifier();
                    if (ShaderIndex.hasStorageQualifier(q, "out") || ShaderIndex.hasStorageQualifier(q, "inout")) {
                        outParams.computeIfAbsent(name, k -> new IntOpenHashSet()).add(i);
                    }
                }
            }
            for (String name : names) addCalls(index, name);
            for (String name : BUILTIN_OUT_PARAMS.keySet()) addCalls(index, name);
        }

        private void addCalls(ShaderIndex index, String name) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(name)) calleeNames.put(call, name);
        }

        Set<String> globalWrites(String function) {
            if (globalWrites == null) globalWrites = summarize();
            return globalWrites.getOrDefault(function, Set.of());
        }

        private Map<String, Set<String>> summarize() {
            final Map<String, Set<String>> writes = new Object2ObjectOpenHashMap<>();
            final Object2ObjectMap<String, Set<String>> callees = new Object2ObjectOpenHashMap<>();
            final var definitions2Size = definitions.size();
            final Object[] definitions2Array = definitions.elements();
            for (int definitions2Index = 0; definitions2Index < definitions2Size; definitions2Index++) {
                GLSLParser.Function_definitionContext definition = (GLSLParser.Function_definitionContext) definitions2Array[definitions2Index];
                final String name = definition.function_prototype().IDENTIFIER().getText();
                final Effects effects = new Effects();
                collectEffects(definition.compound_statement_no_new_scope(), this, effects);
                for (GLSLParser.Parameter_declarationContext param : parameters(definition.function_prototype())) {
                    final String parameter = parameterName(param);
                    if (parameter != null) effects.written().remove(parameter);
                }
                writes.computeIfAbsent(name, k -> new ObjectOpenHashSet<>()).addAll(effects.written());
                callees.computeIfAbsent(name, k -> new ObjectOpenHashSet<>()).addAll(effects.called());
            }
            boolean changed = true;
            while (changed) {
                changed = false;
                for (var iterator = FastutilIterators.fastIterator(callees); iterator.hasNext(); ) {
                    var e = iterator.next();
                    final Set<String> into = writes.get(e.getKey());
                    for (String callee : e.getValue()) {
                        final Set<String> from = writes.get(callee);
                        if (from != null) changed |= into.addAll(from);
                    }
                }
            }
            return writes;
        }
    }
}
