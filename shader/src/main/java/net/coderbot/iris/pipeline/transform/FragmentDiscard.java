package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.ungroup;

/** Compute has no discard instruction. A private flag unwinds helper calls for just the discarded pixel. */
final class FragmentDiscard {
    private final ShaderIndex index;
    private final String flag;
    private final List<String> declarations = new ObjectArrayList<>();
    private final Set<String> discarding = new ObjectOpenHashSet<>();
    private final Set<String> guardedEntries = new ObjectOpenHashSet<>();
    private final Set<ParserRuleContext> before = new ObjectLinkedOpenHashSet<>();
    private final Set<ParserRuleContext> after = new ObjectLinkedOpenHashSet<>();

    private FragmentDiscard(GLSLParser.Translation_unitContext root) {
        index = new ShaderIndex(root, "");
        flag = unique("_vg_discarded");
        declarations.add("bool " + flag + " = false;");
    }

    static void lower(Transformer transformer, ImageArguments images, Map<String, RwImageStoreExtractor.ImageDecl> declared,
                      FragmentResults fragment) {
        transformer.mutateTree(root -> {
            var jumps = GlslAstHelpers.collectAll(root, GLSLParser.Jump_statementContext.class);
            jumps.removeIf(j -> j.DISCARD() == null || fragment == null && "main".equals(name(function(j))));
            if (jumps.isEmpty()) return;
            var pass = new FragmentDiscard(root);
            if (fragment != null) fragment.discardFlag(pass.flag);
            pass.rewrite(jumps, images, declared);
            // Removing a legacy fragment-output assignment would also remove calls in its right-hand side.
            pass.keepOutputExpression(transformer, "gl_FragColor", "");
            pass.keepOutputExpression(transformer, "gl_FragData", "[gl_MaxDrawBuffers]");
            for (String declaration : pass.declarations) transformer.injectVariable(declaration);
        });
    }

    private void keepOutputExpression(Transformer transformer, String builtin, String suffix) {
        if (index.occurrences(builtin).isEmpty()) return;
        String name = unique("_vg_" + builtin);
        transformer.rename(builtin, name);
        declarations.add("vec4 " + name + suffix + ";");
    }

    private void rewrite(List<GLSLParser.Jump_statementContext> jumps, ImageArguments images,
                         Map<String, RwImageStoreExtractor.ImageDecl> declared) {
        var pending = new ArrayDeque<String>();
        for (var jump : jumps) {
            var function = function(jump);
            pending.add(name(function));
            replace(jump.getParent().getParent(), "{ " + flag + " = true; " + exit(function) + " }");
        }
        while (!pending.isEmpty()) {
            String callee = pending.remove();
            if (!discarding.add(callee)) continue;
            for (var call : index.callsTo(callee)) {
                var caller = function(call);
                if (caller != null) pending.add(name(caller));
            }
        }
        var statements = new ObjectOpenHashSet<GLSLParser.Simple_statementContext>();
        for (String callee : discarding) {
            for (var call : index.callsTo(callee)) {
                var statement = GlslAstHelpers.enclosingOfType(call, GLSLParser.Simple_statementContext.class);
                if (statement != null && statements.add(statement)) check(statement);
            }
        }
        if (!statements.isEmpty()) {
            var storage = new FragmentStorage(index, flag, new StorageWrites.GuardedCalls(index.root()));
            for (var statement : statements) guardEffects(statement, storage, images, declared);
        }
        for (var definition : GlslAstHelpers.collectAll(index.root(), GLSLParser.Function_definitionContext.class)) {
            if (!guardedEntries.contains(name(definition))) continue;
            var body = definition.compound_statement_no_new_scope().statement_list();
            if (body != null) before.add(body.statement(0));
        }
        var checks = new ObjectLinkedOpenHashSet<>(before);
        checks.addAll(after);
        // A single-statement branch may enclose other calls. Preserve their guards when wrapping it.
        var order = new ObjectArrayList<>(checks);
        order.sort(Comparator.comparingInt(ParserRuleContext::depth).reversed());
        for (var statement : order) {
            String guard = "if (" + flag + ") { " + exit(function(statement)) + " }";
            if (statement.getParent() instanceof GLSLParser.Statement_listContext list) {
                int position = list.children.indexOf(statement);
                if (after.contains(statement)) insert(list, position + 1, guard);
                if (before.contains(statement)) insert(list, position, guard);
            } else {
                replace(statement, "{ " + (before.contains(statement) ? guard : "") + text(statement)
                    + (after.contains(statement) ? guard : "") + " }");
            }
        }
    }

    // Visit nested effects before their enclosing expressions are replaced.
    private void guardEffects(ParserRuleContext expression, FragmentStorage storage, ImageArguments images,
                              Map<String, RwImageStoreExtractor.ImageDecl> declared) {
        for (int i = 0; i < expression.getChildCount(); i++) {
            if (expression.getChild(i) instanceof ParserRuleContext child && !(child instanceof GLSLParser.Simple_statementContext)) {
                guardEffects(child, storage, images, declared);
            }
        }
        if (expression instanceof GLSLParser.Postfix_expressionContext call) {
            String callee = GlslAstHelpers.extractCallName(call);
            if (callee != null) {
                if (images.stores.containsKey(call)) {
                    guardWrite(call, declared.get(images.stores.get(call)).glslType());
                    return;
                }
                guardedEntries.add(callee);
            }
        }
        storage.guard(expression);
    }

    private void check(GLSLParser.Simple_statementContext statement) {
        if (statement.jump_statement() == null) after.add(statement.getParent());
        if (statement.selection_statement() != null) {
            before.addAll(statement.selection_statement().selection_rest_statement().statement());
        } else if (statement.iteration_statement() != null) {
            var loop = statement.iteration_statement();
            before.add(loop.statement() != null ? loop.statement() : loop.statement_no_new_scope());
        } else if (statement.switch_statement() != null) {
            for (var label : GlslAstHelpers.collectAll(statement.switch_statement(), GLSLParser.Case_labelContext.class)) {
                after.add(label.getParent().getParent());
            }
        }
    }

    // Store arguments can discard after the statement has already started. Evaluate each once before testing the flag.
    private void guardWrite(GLSLParser.Postfix_expressionContext call, String type) {
        String name = GlslAstHelpers.extractCallName(call);
        boolean store = "imageStore".equals(name);
        boolean returnsVoid = store || "imageAtomicStore".equals(name);
        var arguments = GlslAstHelpers.argsOf(call);
        String scalar = type.startsWith("uimage") ? "uint" : type.startsWith("iimage") ? "int" : "float";
        String coord = type.contains("1D") ? "int" : type.contains("2D") ? "ivec2" : "ivec3";
        var sequence = new ObjectArrayList<String>();
        var values = new ObjectArrayList<String>();
        for (var image = ungroup(arguments.get(0)); image instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_BRACKET() != null;
             image = ungroup(p.postfix_expression())) {
            var subscript = p.integer_expression();
            String temp = capture(sequence, "int", "int(" + text(subscript) + ")");
            GlslAstHelpers.replaceNode(subscript, ShaderParser.parseSnippet(temp, GLSLParser::integer_expression));
        }
        values.add(text(arguments.get(0)));
        int valueEnd = "imageAtomicCompSwap".equals(name) ? 3 : 2;
        for (int i = 1; i < arguments.size(); i++) {
            String argumentType = i == 1 ? coord : store ? GlslAstHelpers.componentTypeFor(type) : scalar;
            // Memory scope and semantics must remain compile-time constants.
            String expression = text(arguments.get(i));
            values.add(i <= valueEnd ? capture(sequence, argumentType, expression) : expression);
        }
        String invoke = name + "(" + String.join(", ", values) + ")";
        sequence.add(returnsVoid ? "!" + flag + " && (" + invoke + ", true)" : flag + " ? " + scalar + "(0) : " + invoke);
        String replacement = "(" + String.join(", ", sequence) + ")";
        GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(replacement, GLSLParser::postfix_expression));
    }

    private String capture(List<String> sequence, String type, String expression) {
        String name = unique("_vg_discardArg" + declarations.size());
        declarations.add(type + " " + name + ";");
        sequence.add(name + " = (" + expression + ")");
        return name;
    }

    private String exit(GLSLParser.Function_definitionContext function) {
        var type = function.function_prototype().fully_specified_type().type_specifier();
        if (type.getStart().getType() == GLSLLexer.VOID) return "return;";
        if (type.array_specifier() == null && type.getStart().getType() != GLSLLexer.IDENTIFIER) {
            return "return " + type.getText() + "(0);";
        }
        String result = unique("_vg_discardResult");
        return text(type) + " " + result + "; return " + result + ";";
    }

    private String unique(String name) {
        while (!index.occurrences(name).isEmpty()) name += "_";
        return name;
    }

    private static GLSLParser.Function_definitionContext function(ParserRuleContext node) {
        return GlslAstHelpers.enclosingOfType(node, GLSLParser.Function_definitionContext.class);
    }

    private static String name(GLSLParser.Function_definitionContext function) {
        return function.function_prototype().IDENTIFIER().getText();
    }

    private static void insert(GLSLParser.Statement_listContext list, int position, String source) {
        var guard = ShaderParser.parseSnippet(source, GLSLParser::statement);
        guard.setParent(list);
        list.children.add(position, guard);
    }

    private static String text(ParserRuleContext node) {
        return GlslTransformUtils.getFormattedShader(node, "").trim();
    }

    private static void replace(ParserRuleContext statement, String source) {
        if (statement instanceof GLSLParser.Statement_no_new_scopeContext) {
            GlslAstHelpers.replaceNode(statement, ShaderParser.parseSnippet(source, GLSLParser::statement_no_new_scope));
        } else {
            GlslAstHelpers.replaceNode(statement, ShaderParser.parseSnippet(source, GLSLParser::statement));
        }
    }
}
