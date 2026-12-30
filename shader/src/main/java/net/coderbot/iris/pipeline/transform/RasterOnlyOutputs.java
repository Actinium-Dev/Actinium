package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Set;

import static net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.mayChangeState;

/** Keeps raster-only sampling out of the independent post-draw compute shader. */
final class RasterOnlyOutputs {
    private RasterOnlyOutputs() {}

    static ShaderIndex remove(ShaderIndex index) {
        var root = index.root();
        var outputs = new ObjectOpenHashSet<>(Set.of("gl_FragColor", "gl_FragData", "gl_FragDepth"));
        var effects = new ObjectOpenHashSet<>(RwImageStoreExtractor.RW_CALLS);
        var functions = root.external_declaration();
        for (var external : functions) {
            var d = external.declaration();
            var list = d == null ? null : d.init_declarator_list();
            if (list == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (type == null || !ShaderIndex.hasStorageQualifier(type.type_qualifier(), "out")) continue;
            for (var variable : ShaderIndex.declarators(list)) {
                if (variable.IDENTIFIER() != null) outputs.add(variable.IDENTIFIER().getText());
            }
        }
        for (var call : GlslAstHelpers.collectAll(root, GLSLParser.Postfix_expressionContext.class)) {
            String name = GlslAstHelpers.extractCallName(call);
            if (name != null && (name.startsWith("atomic") || name.contains("Barrier") || name.equals("barrier"))) effects.add(name);
        }
        boolean changed;
        do {
            changed = false;
            for (var external : functions) {
                var fn = external.function_definition();
                if (fn == null) continue;
                String name = fn.function_prototype().IDENTIFIER().getText();
                if (effects.contains(name)) continue;
                if (mayChangeState(fn, effects) || GlslAstHelpers.collectAll(fn, GLSLParser.Jump_statementContext.class)
                    .stream().anyMatch(j -> j.DISCARD() != null)) changed |= effects.add(name);
            }
        } while (changed);

        var assignments = new Object2ObjectOpenHashMap<GLSLParser.Variable_identifierContext, GLSLParser.Assignment_expressionContext>();
        for (var assign : GlslAstHelpers.collectAll(root, GLSLParser.Assignment_expressionContext.class)) {
            if (assign.assignment_operator() == null || !assign.assignment_operator().getText().equals("=")) continue;
            var statement = GlslAstHelpers.enclosingOfType(assign, GLSLParser.Expression_statementContext.class);
            if (statement == null || !(statement.getParent() instanceof GLSLParser.Simple_statementContext)
                || !statement.getText().equals(assign.getText() + ";")) continue;
            var lhs = GlslAstHelpers.collectAll(assign.unary_expression(), GLSLParser.Variable_identifierContext.class);
            if (lhs.isEmpty() || !outputs.contains(lhs.get(0).getText())) continue;
            var target = ShaderIndex.variableAt(lhs.get(0), lhs.get(0).getText());
            if (target != null && !target.global()) continue;
            if (!mayChangeState(assign.unary_expression(), effects) && !mayChangeState(assign.assignment_expression(), effects))
                assignments.put(lhs.get(0), assign);
        }
        for (var ref : GlslAstHelpers.collectAll(root, GLSLParser.Variable_identifierContext.class)) {
            if (!assignments.containsKey(ref)) outputs.remove(ref.getText());
        }
        assignments.forEach((ref, assignment) -> {
            if (!outputs.contains(ref.getText())) return;
            var statement = GlslAstHelpers.enclosingOfType(assignment, GLSLParser.Expression_statementContext.class);
            GlslAstHelpers.replaceNode(statement, ShaderParser.parseSnippet(";", GLSLParser::expression_statement));
        });

        // Dependencies of a removed output can themselves reference fragment-only builtins.
        do {
            changed = false;
            index = new ShaderIndex(root, index.source());
            for (var external : functions) {
                var fn = external.function_definition();
                if (fn == null) continue;
                String name = fn.function_prototype().IDENTIFIER().getText();
                if (!"main".equals(name) && index.callsTo(name).isEmpty()) {
                    external.children.clear();
                    changed = true;
                    continue;
                }
                for (var d : GlslAstHelpers.collectAll(fn, GLSLParser.Init_declarator_listContext.class)) {
                    var vars = ShaderIndex.declarators(d);
                    if (vars.size() != 1 || vars.get(0).IDENTIFIER() == null || vars.get(0).initializer() == null) continue;
                    if (index.occurrences(vars.get(0).IDENTIFIER().getText()).size() != 1 || mayChangeState(d, effects)) continue;
                    var stmt = GlslAstHelpers.enclosingOfType(d, GLSLParser.StatementContext.class);
                    if (stmt != null && stmt.simple_statement() != null && stmt.simple_statement().declaration_statement() != null)
                        changed |= GlslAstHelpers.deleteStatementContaining(d);
                }
            }
        } while (changed);
        return index;
    }
}
