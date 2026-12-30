package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderIndex.hasStorageQualifier;

/** Keeps raster-only sampling out of the independent post-draw compute shader. */
final class RasterOnlyOutputs {
    private final Set<ParseTree> effects = new ObjectOpenHashSet<>();
    private final Set<String> functions = new ObjectOpenHashSet<>();
    private final Set<String> required = new ObjectOpenHashSet<>();
    private final List<Group> groups = new ObjectArrayList<>();

    // Keep control flow intact and follow both reads and writes, including out/inout calls.
    private record Group(ParseTree node, Set<String> names) {}

    private RasterOnlyOutputs(ShaderIndex index, StorageWrites storage, ImageArguments images) {
        effects.addAll(images.stores.keySet());
        for (var write : storage.writes()) effects.add(write.statement());
        for (var external : index.root().external_declaration()) {
            var fn = external.function_definition();
            if (fn != null) functions.add(fn.function_prototype().IDENTIFIER().getText());
        }
    }

    static ShaderIndex remove(ShaderIndex index, StorageWrites storage, ImageArguments images) {
        var pass = new RasterOnlyOutputs(index, storage, images);
        for (var external : index.root().external_declaration()) {
            var fn = external.function_definition();
            if (fn == null) {
                // Global initializers run before main and may invoke pack functions.
                for (var init : GlslAstHelpers.collectAll(external, GLSLParser.InitializerContext.class)) {
                    pass.collect(init, pass.required, false);
                }
                continue;
            }
            String name = fn.function_prototype().IDENTIFIER().getText();
            if ("main".equals(name)) {
                var body = fn.compound_statement_no_new_scope().statement_list();
                if (body != null) for (var statement : body.statement()) pass.group(statement, null);
            } else {
                pass.group(external, name);
            }
        }
        boolean changed;
        do {
            changed = false;
            for (var group : pass.groups) {
                if (!Collections.disjoint(group.names, pass.required)) changed |= pass.required.addAll(group.names);
            }
        } while (changed);
        for (var group : pass.groups) {
            if (!Collections.disjoint(group.names, pass.required)) continue;
            if (group.node instanceof GLSLParser.External_declarationContext external) external.children.clear();
            else GlslAstHelpers.deleteStatementContaining(group.node);
        }
        return new ShaderIndex(index.root(), index.source());
    }

    private void group(ParseTree node, String function) {
        Set<String> names = new ObjectOpenHashSet<>();
        if (function != null) names.add(function);
        if (collect(node, names, function == null)) required.addAll(names);
        else groups.add(new Group(node, names));
    }

    private boolean collect(ParseTree node, Set<String> names, boolean main) {
        boolean effect = effects.contains(node);
        if (node instanceof GLSLParser.Field_selectionContext) return false;
        if (node instanceof GLSLParser.Jump_statementContext jump) {
            effect |= jump.DISCARD() != null || main && jump.RETURN() != null;
        } else if (node instanceof GLSLParser.Postfix_expressionContext call && call.LEFT_PAREN() != null) {
            String name = GlslAstHelpers.extractCallName(call);
            if (name != null) {
                if (functions.contains(name)) names.add(name);
                effect |= name.startsWith("atomic") || name.contains("Barrier") || name.equals("barrier");
                var args = call.function_call_parameters();
                if (args != null) effect |= collect(args, names, main);
                return effect;
            }
        } else if (node instanceof GLSLParser.Typeless_declarationContext d && main && d.IDENTIFIER() != null) {
            names.add(d.IDENTIFIER().getText());
        } else if (node instanceof GLSLParser.Variable_identifierContext use) {
            String name = use.getText();
            if ("gl_FragCoord".equals(name)) return false;
            var variable = ShaderIndex.variableAt(use, name);
            if (variable != null) {
                if (!variable.global() && !main) return false;
                var type = GlslAstHelpers.enclosingOfType(variable.type(), GLSLParser.Fully_specified_typeContext.class);
                var q = type == null ? null : type.type_qualifier();
                if (variable.global() && (hasStorageQualifier(q, "uniform") || hasStorageQualifier(q, "const")
                    || hasStorageQualifier(q, "in") || hasStorageQualifier(q, "varying"))) return false;
            }
            names.add(name);
        }
        for (int i = 0; i < node.getChildCount(); i++) effect |= collect(node.getChild(i), names, main);
        return effect;
    }
}
