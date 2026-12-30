package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.apache.commons.lang3.StringUtils;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Raster statements whose SSBO effects can be replayed independently in compute. */
record StorageWrites(List<Write> writes, boolean readsModifiedField) {
    static final StorageWrites NONE = new StorageWrites(List.of(), false);

    private static boolean storageAtomic(String name, int arity) {
        return switch (name) {
            case "atomicStore" -> arity == 5;
            case "atomicCompSwap" -> arity == 3 || arity == 8;
            case "atomicAdd", "atomicMin", "atomicMax", "atomicAnd", "atomicOr", "atomicXor", "atomicExchange" ->
                arity == 2 || arity == 5;
            default -> false;
        };
    }

    record Write(String block, GLSLParser.Expression_statementContext statement) {
        GLSLParser.Function_definitionContext function() {
            return GlslAstHelpers.enclosingOfType(statement, GLSLParser.Function_definitionContext.class);
        }
    }

    static final class DependentWrite extends IllegalArgumentException {
        DependentWrite(String message) { super(message); }
    }

    private static DependentWrite unsupported(String block, ParserRuleContext op, String reason) {
        return new DependentWrite("SSBO " + block + " at line " + op.getStart().getLine() + ": " + reason);
    }

    boolean isEmpty() {
        return writes.isEmpty();
    }

    static StorageWrites analyze(GLSLParser.Translation_unitContext root) {
        var analyzer = new Analyzer();
        var declarations = root.external_declaration();
        for (var external : declarations) {
            var d = external.declaration();
            if (d == null || d.struct_declaration_list() == null || !ShaderIndex.hasStorageQualifier(d.type_qualifier(), "buffer")
                || ShaderIndex.hasStorageQualifier(d.type_qualifier(), "readonly")) continue;
            if (d.IDENTIFIER().size() > 1) {
                analyzer.blocks.put(d.IDENTIFIER(1).getText(), d);
            } else {
                for (var field : d.struct_declaration_list().struct_declaration()) {
                    for (var member : field.struct_declarator_list().struct_declarator()) {
                        analyzer.blocks.put(member.IDENTIFIER().getText(), d);
                    }
                }
            }
        }
        if (analyzer.blocks.isEmpty()) return NONE;
        analyzer.scan(declarations);
        if (analyzer.writes.isEmpty()) return NONE;
        var visited = new ObjectOpenHashSet<Effects>();
        boolean readsModified = analyzer.roots.stream().anyMatch(entry -> entry.readsModifiedField(analyzer.targets, visited));
        return new StorageWrites(List.copyOf(analyzer.writes), readsModified);
    }

    private record Signature(String name, int arity) {}

    private static final class Effects {
        final List<GLSLParser.Parameter_declarationContext> params;
        final BitSet outputs = new BitSet();
        final Set<Effects> callees = new ObjectOpenHashSet<>();
        final boolean returnsValue;
        Set<String> reads;
        boolean external;
        boolean storage;

        Effects(List<GLSLParser.Parameter_declarationContext> params, boolean returnsValue) {
            this.params = params;
            this.returnsValue = returnsValue;
            for (int i = 0; i < params.size(); i++) {
                var q = params.get(i).type_qualifier();
                if (ShaderIndex.hasStorageQualifier(q, "out") || ShaderIndex.hasStorageQualifier(q, "inout")) outputs.set(i);
            }
        }

        boolean readsModifiedField(Set<String> targets, Set<Effects> visited) {
            if (!visited.add(this)) return false;
            // A void helper whose only effects are storage updates cannot change raster outputs.
            if (!returnsValue && outputs.isEmpty() && !changesState(new ObjectOpenHashSet<>(), false)) return false;
            if (reads != null && reads.stream().anyMatch(targets::contains)) return true;
            for (var callee : callees) {
                if (callee.readsModifiedField(targets, visited)) return true;
            }
            return false;
        }

        boolean changesState(Set<Effects> visited, boolean includeStorage) {
            if (external || includeStorage && storage) return true;
            if (!visited.add(this)) return false;
            for (var callee : callees) {
                if (callee.changesState(visited, includeStorage)) return true;
            }
            return false;
        }
    }

    private record Dependency(Write write, String call, Effects effects) {}

    private static final class Analyzer {
        final Map<String, GLSLParser.DeclarationContext> blocks = new Object2ObjectOpenHashMap<>();
        final ObjectArrayList<String> locals = new ObjectArrayList<>();
        final List<Write> writes = new ObjectArrayList<>();
        final Map<Signature, List<Effects>> functions = new Object2ObjectOpenHashMap<>();
        final Set<String> targets = new ObjectOpenHashSet<>();
        final List<Effects> roots = new ObjectArrayList<>();
        final List<Dependency> dependencies = new ObjectArrayList<>();
        Effects current;

        void scan(List<GLSLParser.External_declarationContext> declarations) {
            for (var external : declarations) {
                if (external.function_definition() != null) {
                    var definition = external.function_definition();
                    current = register(definition.function_prototype());
                    if ("main".equals(definition.function_prototype().IDENTIFIER().getText())) roots.add(current);
                    visit(definition, null);
                } else if (external.declaration() != null) {
                    var declaration = external.declaration();
                    if (declaration.function_prototype() != null) register(declaration.function_prototype());
                    if (declaration.init_declarator_list() != null) {
                        for (var d : ShaderIndex.declarators(declaration.init_declarator_list())) {
                            if (d.initializer() == null) continue;
                            current = new Effects(List.of(), true);
                            roots.add(current);
                            visit(d.initializer(), null);
                        }
                    }
                }
            }
            for (var d : dependencies) {
                if (d.effects.changesState(new ObjectOpenHashSet<>(), true)) {
                    throw unsupported(d.write.block, d.write.statement, d.call + " can change raster state");
                }
            }
        }

        Effects register(GLSLParser.Function_prototypeContext prototype) {
            var params = prototype.function_parameters();
            var args = params == null ? List.<GLSLParser.Parameter_declarationContext>of() : params.parameter_declaration();
            if (args.size() == 1 && "void".equals(args.get(0).getText())) args = List.of();
            var signature = new Signature(prototype.IDENTIFIER().getText(), args.size());
            var overloads = functions.computeIfAbsent(signature, key -> new ObjectArrayList<>());
            for (var earlier : overloads) {
                if (sameTypes(earlier.params, args)) return earlier;
            }
            var effects = new Effects(args, prototype.fully_specified_type().type_specifier().getStart().getType() != GLSLLexer.VOID);
            overloads.add(effects);
            return effects;
        }

        private static boolean sameTypes(List<GLSLParser.Parameter_declarationContext> first,
                                         List<GLSLParser.Parameter_declarationContext> second) {
            for (int i = 0; i < first.size(); i++) {
                if (!parameterType(first.get(i)).equals(parameterType(second.get(i)))) return false;
            }
            return true;
        }

        private static String parameterType(GLSLParser.Parameter_declarationContext parameter) {
            var d = parameter.parameter_declarator();
            if (d == null) return parameter.parameter_type_specifier().getText();
            return d.type_specifier().getText() + (d.array_specifier() == null ? "" : d.array_specifier().getText());
        }

        void visit(ParserRuleContext node, Write enclosing) {
            final int mark = locals.size();
            if (node instanceof GLSLParser.Assignment_expressionContext a && a.assignment_operator() != null) {
                enclosing = inspect(node, a.unary_expression(), enclosing);
            } else if (node instanceof GLSLParser.Unary_expressionContext u && (u.INC_OP() != null || u.DEC_OP() != null)) {
                enclosing = inspect(node, u.unary_expression(), enclosing);
            } else if (node instanceof GLSLParser.Postfix_expressionContext p) {
                if (enclosing == null && p.primary_expression() != null && p.primary_expression().variable_identifier() != null) {
                    String name = p.primary_expression().variable_identifier().getText();
                    if (blocks.containsKey(name) && !locals.contains(name)) {
                        if (current.reads == null) current.reads = new ObjectOpenHashSet<>();
                        current.reads.add(field(p, name));
                    }
                }
                if (p.INC_OP() != null || p.DEC_OP() != null) {
                    enclosing = inspect(node, p.postfix_expression(), enclosing);
                } else if (p.LEFT_PAREN() != null) {
                    enclosing = call(p, enclosing);
                }
            } else if (node instanceof GLSLParser.Jump_statementContext j && j.DISCARD() != null) {
                current.external = true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (node.getChild(i) instanceof ParserRuleContext child) visit(child, enclosing);
            }
            // A declarator's initializer still resolves the outer name.
            if (node instanceof GLSLParser.Parameter_declaratorContext p && p.IDENTIFIER() != null) {
                locals.add(p.IDENTIFIER().getText());
            } else if (node instanceof GLSLParser.Typeless_declarationContext d && d.IDENTIFIER() != null) {
                locals.add(d.IDENTIFIER().getText());
            } else if (node instanceof GLSLParser.ConditionContext c && c.IDENTIFIER() != null) {
                locals.add(c.IDENTIFIER().getText());
            } else if (node instanceof GLSLParser.Function_definitionContext || node instanceof GLSLParser.Compound_statementContext
                || node instanceof GLSLParser.Iteration_statementContext || node instanceof GLSLParser.Switch_statementContext
                || node.getParent() instanceof GLSLParser.Selection_rest_statementContext) {
                while (locals.size() > mark) locals.pop();
            }
        }

        Write call(GLSLParser.Postfix_expressionContext call, Write enclosing) {
            var name = GlslAstHelpers.extractCallName(call);
            if (name == null) return enclosing;
            var args = GlslAstHelpers.argsOf(call);
            var overloads = functions.get(new Signature(name, args.size()));
            boolean atomic = storageAtomic(name, args.size());
            if (overloads != null) {
                var exact = !atomic && overloads.size() == 1 ? overloads.get(0) : match(overloads, args);
                if (exact != null) {
                    checkCall(exact, args, name, enclosing);
                    return enclosing;
                }
            }
            if (atomic) return inspect(call, args.get(0), enclosing);
            if (overloads != null) {
                for (var callee : overloads) checkCall(callee, args, name, enclosing);
            } else if (name.equals("imageStore") || name.startsWith("imageAtomic")
                || (name.startsWith("atomicCounter") && !name.equals("atomicCounter"))
                || name.startsWith("memoryBarrier") || name.equals("barrier") || name.equals("groupMemoryBarrier")) {
                current.external = true;
                if (enclosing != null) throw unsupported(enclosing.block, call, "nested " + name);
            } else {
                switch (name) {
                    case "modf", "frexp" -> output(args.get(1), enclosing, name);
                    case "uaddCarry", "usubBorrow" -> output(args.get(2), enclosing, name);
                    case "umulExtended", "imulExtended" -> {
                        output(args.get(2), enclosing, name);
                        output(args.get(3), enclosing, name);
                    }
                }
            }
            return enclosing;
        }

        private void checkCall(Effects callee, List<GLSLParser.Assignment_expressionContext> args, String name, Write enclosing) {
            current.callees.add(callee);
            if (enclosing != null) dependencies.add(new Dependency(enclosing, name, callee));
            var outputs = callee.outputs;
            for (int i = outputs.nextSetBit(0); i >= 0; i = outputs.nextSetBit(i + 1)) {
                output(args.get(i), enclosing, name);
            }
        }

        // Only exact argument types can rule out competing overloads without evaluating GLSL conversions.
        private Effects match(List<Effects> overloads, List<GLSLParser.Assignment_expressionContext> args) {
            var types = new String[args.size()];
            for (int i = 0; i < args.size(); i++) {
                types[i] = argumentType(args.get(i));
                if (types[i] == null) return null;
            }
            for (var candidate : overloads) {
                int i = 0;
                while (i < types.length && types[i].equals(parameterType(candidate.params.get(i)))) i++;
                if (i == types.length) return candidate;
            }
            return null;
        }

        private String argumentType(ParserRuleContext argument) {
            var expression = GlslVulkanPreprocess.ungroup(argument);
            if (expression instanceof GLSLParser.Postfix_expressionContext call && call.type_specifier() != null) {
                return call.type_specifier().getText();
            }
            if (expression.getStart() == expression.getStop()) {
                switch (expression.getStart().getType()) {
                    case GLSLLexer.INTCONSTANT -> { return "int"; }
                    case GLSLLexer.UINTCONSTANT -> { return "uint"; }
                    case GLSLLexer.FLOATCONSTANT -> { return "float"; }
                    case GLSLLexer.TRUE, GLSLLexer.FALSE -> { return "bool"; }
                }
            }
            String name = reference(argument, false);
            if (name == null) return null;
            var block = blocks.get(name);
            if (block == null || locals.contains(name)) {
                if (expression.getStart() != expression.getStop()) return null;
                var variable = ShaderIndex.variableAt(argument, name);
                return variable == null || variable.array() ? null : variable.type().getText();
            }
            String field = reference(argument, true);
            String prefix = block.IDENTIFIER().size() > 1 ? name + dimensions(block.array_specifier()) + "." : "";
            for (var group : block.struct_declaration_list().struct_declaration()) {
                var type = group.type_specifier();
                for (var d : group.struct_declarator_list().struct_declarator()) {
                    String path = prefix + d.IDENTIFIER().getText() + dimensions(d.array_specifier()) + dimensions(type.array_specifier());
                    if (field.equals(path)) return type.type_specifier_nonarray().getText();
                }
            }
            return null;
        }

        private static String dimensions(GLSLParser.Array_specifierContext array) {
            return array == null ? "" : StringUtils.repeat("[]", array.dimension().size());
        }

        // Any subscript, nested member or swizzle may alias another access to the same block field.
        private String field(ParseTree node, String name) {
            if (blocks.get(name).IDENTIFIER().size() == 1) return name;
            while (node.getParent() instanceof ParserRuleContext parent) {
                if (parent instanceof GLSLParser.Postfix_expressionContext p && p.DOT() != null)
                    return name + "." + p.field_selection().getText();
                if (parent.getChildCount() > 1 && !(parent instanceof GLSLParser.Primary_expressionContext)
                    && !(parent instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_BRACKET() != null)) break;
                node = parent;
            }
            return name;
        }

        void output(ParserRuleContext argument, Write enclosing, String call) {
            var block = writtenBlock(argument);
            if (block != null || enclosing != null) {
                throw unsupported(block != null ? block : enclosing.block, argument, "output argument of " + call);
            }
        }

        String writtenBlock(ParseTree target) {
            var name = reference(target, false);
            if (locals.contains(name)) return null;
            var block = blocks.get(name);
            if (block == null) {
                current.external = true;
                return null;
            }
            current.storage = true;
            return block.IDENTIFIER(0).getText();
        }

        Write inspect(ParserRuleContext op, ParserRuleContext target, Write enclosing) {
            if (enclosing != null) throw unsupported(enclosing.block, op, "nested write in index or value");
            var block = writtenBlock(target);
            if (block == null) return null;
            for (var parent = op.getParent(); parent != null; parent = parent.getParent()) {
                if (parent instanceof GLSLParser.Expression_statementContext statement
                    && parent.getParent() instanceof GLSLParser.Simple_statementContext) {
                    var base = GlslVulkanPreprocess.ungroup(target);
                    while (base instanceof GLSLParser.Postfix_expressionContext p && p.postfix_expression() != null) {
                        base = GlslVulkanPreprocess.ungroup(p.postfix_expression());
                    }
                    targets.add(field(base, base.getText()));
                    var write = new Write(block, statement);
                    writes.add(write);
                    return write;
                }
                if (parent.getChildCount() > 1 && !(parent instanceof GLSLParser.Primary_expressionContext)) break;
            }
            throw unsupported(block, op, "write is part of another expression");
        }
    }

    private static String reference(ParseTree node, boolean includePath) {
        String suffix = "";
        while (node != null) {
            if (node instanceof GLSLParser.Primary_expressionContext p) {
                if (p.variable_identifier() != null) return p.variable_identifier().getText().concat(suffix);
                node = p.expression();
            } else if (node instanceof GLSLParser.Postfix_expressionContext p && (p.DOT() != null || p.LEFT_BRACKET() != null)) {
                if (includePath) suffix = (p.DOT() == null ? "[]" : "." + p.field_selection().getText()) + suffix;
                node = p.postfix_expression();
            } else if (node.getChildCount() == 1) {
                node = node.getChild(0);
            } else {
                return null;
            }
        }
        return null;
    }
}
