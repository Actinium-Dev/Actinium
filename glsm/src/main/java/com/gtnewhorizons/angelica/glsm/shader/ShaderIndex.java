package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShaderIndex {

    public record Directives(Set<String> identifiers, Set<String> definedMacros, boolean hasConditionalOrMacro, int versionEnd) {
        private static final Directives NONE = new Directives(Set.of(), Set.of(), false, -1);
    }

    record Constant(GLSLParser.Type_specifierContext type, GLSLParser.Typeless_declarationContext declarator) {}

    private final GLSLParser.Translation_unitContext root;
    private final String source;
    private @Nullable Map<String, GLSLParser.Struct_specifierContext> structs;
    private final Map<String, ObjectArrayList<Token>> identifiers = new Object2ObjectOpenHashMap<>();
    private final Map<String, ObjectArrayList<GLSLParser.Postfix_expressionContext>> calls = new Object2ObjectOpenHashMap<>();
    private final ObjectArrayList<GLSLParser.DeclarationContext> globalDeclarations = new ObjectArrayList<>();
    private @Nullable Directives directives;
    private @Nullable Map<String, Constant> constants;

    public ShaderIndex(GLSLParser.Translation_unitContext root, String source) {
        this.root = root;
        this.source = source;
        collect(root);
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            if (external.declaration() != null) globalDeclarations.add(external.declaration());
        }
    }

    private static Directives scanDirectives(String source) {
        if (source.indexOf('#') < 0) return Directives.NONE;
        final GLSLLexer lexer = GlslTransformUtils.quietLexer(source);
        final Set<String> names = new ObjectOpenHashSet<>();
        final Set<String> macros = new ObjectOpenHashSet<>();
        boolean conditionalOrMacro = false;
        int versionEnd = -1;
        boolean inVersion = false;
        for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
            final int type = token.getType();
            if (type == GLSLLexer.VERSION_DIRECTIVE && versionEnd < 0) {
                inVersion = true;
                versionEnd = token.getStopIndex() + 1;
                continue;
            }
            if (inVersion && (type == GLSLLexer.NUMBER || type == GLSLLexer.PROFILE)) {
                versionEnd = token.getStopIndex() + 1;
                continue;
            }
            inVersion = false;
            switch (type) {
                case GLSLLexer.PROGRAM_TEXT, GLSLLexer.MACRO_TEXT, GLSLLexer.CONSTANT_EXPRESSION -> collectIdentifiers(token.getText(), names);
                case GLSLLexer.MACRO_NAME -> macros.add(leadingIdentifier(token.getText()));
                case GLSLLexer.IF_DIRECTIVE, GLSLLexer.IFDEF_DIRECTIVE, GLSLLexer.IFNDEF_DIRECTIVE, GLSLLexer.DEFINE_DIRECTIVE -> conditionalOrMacro = true;
                default -> { }
            }
        }
        return new Directives(names, macros, conditionalOrMacro, versionEnd);
    }

    public static List<GLSLParser.Typeless_declarationContext> declarators(GLSLParser.Init_declarator_listContext list) {
        final GLSLParser.Single_declarationContext single = list.single_declaration();
        final List<GLSLParser.Typeless_declarationContext> rest = list.typeless_declaration();
        if (single == null || single.typeless_declaration() == null) return rest;
        final List<GLSLParser.Typeless_declarationContext> all = new ObjectArrayList<>(rest.size() + 1);
        all.add(single.typeless_declaration());
        all.addAll(rest);
        return all;
    }

    /** A visible variable's type, including array suffixes on the type or the declarator. */
    public record Variable(GLSLParser.Type_specifierContext type, GLSLParser.@Nullable Array_specifierContext declaratorArray, boolean global) {
        public boolean array() {
            return declaratorArray != null || type.array_specifier() != null;
        }

        /** GLSL indexes the declarator dimensions before those on the type. Null denotes an unresolved size. */
        public @Nullable List<Integer> dimensions(ConstantInts constants) {
            if (!array()) return List.of();
            final List<Integer> dimensions = new ObjectArrayList<>();
            for (var suffix : new GLSLParser.Array_specifierContext[]{declaratorArray, type.array_specifier()}) {
                if (suffix == null) continue;
                for (var dimension : suffix.dimension()) {
                    final Integer size = constants.value(dimension.constant_expression());
                    if (size == null) return null;
                    dimensions.add(size);
                }
            }
            return dimensions;
        }

        int rank() {
            final var typeArray = type.array_specifier();
            return (typeArray == null ? 0 : typeArray.dimension().size()) + (declaratorArray == null ? 0 : declaratorArray.dimension().size());
        }
    }

    /** Resolves an identifier at its use site. A declarator becomes visible after its initializer. */
    public static @Nullable Variable variableAt(ParserRuleContext use, String name) {
        final int position = use.getStart().getStartIndex();
        ParseTree child = use;
        for (ParserRuleContext scope = use.getParent(); scope != null; child = scope, scope = scope.getParent()) {
            if (scope instanceof GLSLParser.Init_declarator_listContext list) {
                final boolean global = list.getParent().getParent() instanceof GLSLParser.External_declarationContext;
                final Variable variable = declaredBefore(list, name, position, global);
                if (variable != null) return variable;
            } else if (scope instanceof GLSLParser.Statement_listContext list) {
                for (int i = list.children.indexOf(child) - 1; i >= 0; i--) {
                    final Variable variable = declaredBefore(list.getChild(i), name, position, false);
                    if (variable != null) return variable;
                }
            } else if (scope instanceof GLSLParser.Iteration_statementContext loop) {
                final var condition = loop.for_rest_statement() == null ? loop.condition() : loop.for_rest_statement().condition();
                if (condition != null && condition.IDENTIFIER() != null && name.equals(condition.IDENTIFIER().getText())
                    && condition.getStop().getStopIndex() < position) {
                    return new Variable(condition.fully_specified_type().type_specifier(), null, false);
                }
                if (loop.for_init_statement() != null && child != loop.for_init_statement()) {
                    final Variable variable = declaredBefore(loop.for_init_statement(), name, position, false);
                    if (variable != null) return variable;
                }
            } else if (scope instanceof GLSLParser.Function_definitionContext function) {
                final var parameters = function.function_prototype().function_parameters();
                if (parameters == null) continue;
                for (var parameter : parameters.parameter_declaration()) {
                    final var d = parameter.parameter_declarator();
                    if (d != null && d.IDENTIFIER() != null && name.equals(d.IDENTIFIER().getText())) {
                        return new Variable(d.type_specifier(), d.array_specifier(), false);
                    }
                }
            } else if (scope instanceof GLSLParser.Translation_unitContext root) {
                for (var external : root.external_declaration()) {
                    if (external.getStart().getStartIndex() >= position) break;
                    final Variable variable = declaredBefore(external.declaration(), name, position, true);
                    if (variable != null) return variable;
                }
            }
        }
        return null;
    }

    private static @Nullable Variable declaredBefore(ParseTree node, String name, int position, boolean global) {
        // Inspect only the statement itself. Declarations in a completed inner block are out of scope.
        if (node instanceof GLSLParser.StatementContext statement) node = statement.simple_statement();
        if (node instanceof GLSLParser.Simple_statementContext simple) node = simple.declaration_statement();
        if (node instanceof GLSLParser.For_init_statementContext init) node = init.declaration_statement();
        if (node instanceof GLSLParser.Declaration_statementContext statement) node = statement.declaration();
        if (node instanceof GLSLParser.DeclarationContext declaration) node = declaration.init_declarator_list();
        if (!(node instanceof GLSLParser.Init_declarator_listContext list)) return null;
        for (var d : declarators(list)) {
            if (d.getStop().getStopIndex() >= position) break;
            if (d.IDENTIFIER() == null || !name.equals(d.IDENTIFIER().getText())) continue;
            final var type = list.single_declaration().fully_specified_type().type_specifier();
            return new Variable(type, d.array_specifier(), global);
        }
        return null;
    }

    public GLSLParser.Translation_unitContext root() {
        return root;
    }

    public String source() {
        return source;
    }

    public String text(ParserRuleContext context) {
        return source.substring(GlslVulkanPreprocess.startIdx(context), GlslVulkanPreprocess.stopIdx(context) + 1);
    }

    public List<Token> occurrences(String name) {
        return identifiers.containsKey(name) ? identifiers.get(name) : List.of();
    }

    Iterable<String> identifierNames() {
        return identifiers.keySet();
    }

    public List<GLSLParser.Postfix_expressionContext> callsTo(String name) {
        return calls.containsKey(name) ? calls.get(name) : List.of();
    }

    public List<GLSLParser.DeclarationContext> globalDeclarations() {
        return globalDeclarations;
    }

    @Nullable Constant constant(String name, ParserRuleContext use) {
        if (constants == null) {
            constants = new Object2ObjectOpenHashMap<>();
            for (var declaration : globalDeclarations) {
                var list = declaration.init_declarator_list();
                if (list == null || list.single_declaration() == null) continue;
                var type = list.single_declaration().fully_specified_type();
                if (type == null || !hasStorageQualifier(type.type_qualifier(), "const")) continue;
                for (var declarator : declarators(list)) {
                    if (declarator.IDENTIFIER() == null || declarator.initializer() == null) continue;
                    constants.putIfAbsent(declarator.IDENTIFIER().getText(), new Constant(type.type_specifier(), declarator));
                }
            }
        }
        final Constant constant = constants.get(name);
        // Requiring a complete earlier declaration also rules out recursive initializers.
        return constant != null && constant.declarator.getStop().getStopIndex() < use.getStart().getStartIndex() ? constant : null;
    }

    public Directives directives() {
        if (directives == null) directives = scanDirectives(source);
        return directives;
    }

    private static String leadingIdentifier(String text) {
        final int args = text.indexOf('(');
        return args < 0 ? text : text.substring(0, args);
    }

    private static void collectIdentifiers(String text, Set<String> out) {
        if (text == null) return;
        final int len = text.length();
        int i = 0;
        while (i < len) {
            final char c = text.charAt(i);
            if (c != '_' && !Character.isLetter(c)) {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < len) {
                final char n = text.charAt(end);
                if (n != '_' && !Character.isLetterOrDigit(n)) break;
                end++;
            }
            out.add(text.substring(i, end));
            i = end;
        }
    }

    public static String calleeName(GLSLParser.Postfix_expressionContext call) {
        final ParseTree callee = call.getChild(0);
        return callee instanceof ParserRuleContext ? callee.getText() : "";
    }

    private void collect(ParseTree node) {
        if (node instanceof TerminalNode terminal) {
            final Token token = terminal.getSymbol();
            if (token.getType() == GLSLLexer.IDENTIFIER)
                identifiers.computeIfAbsent(token.getText(), k -> new ObjectArrayList<>(2)).add(token);
            return;
        }
        if (node instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_PAREN() != null) {
            calls.computeIfAbsent(calleeName(p), k -> new ObjectArrayList<>(2)).add(p);
        }
        for (int i = 0, n = node.getChildCount(); i < n; i++) collect(node.getChild(i));
    }

    public Map<String, GLSLParser.Struct_specifierContext> structs() {
        if (structs == null) {
            structs = new Object2ObjectOpenHashMap<>();
            for (GLSLParser.DeclarationContext declaration : globalDeclarations) {
                final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
                final GLSLParser.Single_declarationContext single = list == null ? null : list.single_declaration();
                final GLSLParser.Fully_specified_typeContext type = single == null ? null : single.fully_specified_type();
                if (type == null || type.type_specifier() == null || type.type_specifier().type_specifier_nonarray() == null) continue;
                final GLSLParser.Struct_specifierContext struct = type.type_specifier().type_specifier_nonarray().struct_specifier();
                if (struct != null && struct.IDENTIFIER() != null) structs.putIfAbsent(struct.IDENTIFIER().getText(), struct);
            }
        }
        return structs;
    }

    public static GLSLParser.@Nullable Layout_qualifier_idContext layoutQualifier(@Nullable GLSLParser.Type_qualifierContext qualifier, String name) {
        if (qualifier == null) return null;
        for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
            if (q.layout_qualifier() == null) continue;
            for (GLSLParser.Layout_qualifier_idContext id : q.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() != null && name.equals(id.IDENTIFIER().getText())) return id;
            }
        }
        return null;
    }

    static GLSLParser.@Nullable Function_prototypeContext prototype(GLSLParser.External_declarationContext external) {
        return external.function_definition() != null ? external.function_definition().function_prototype()
            : external.declaration() != null ? external.declaration().function_prototype() : null;
    }

    public static GLSLParser.@Nullable Function_prototypeContext mainPrototype(GLSLParser.External_declarationContext external) {
        final GLSLParser.Function_prototypeContext prototype = prototype(external);
        return prototype != null && prototype.IDENTIFIER() != null && "main".equals(prototype.IDENTIFIER().getText()) ? prototype : null;
    }

    public static boolean hasStorageQualifier(@Nullable GLSLParser.Type_qualifierContext qualifier, String keyword) {
        if (qualifier == null) return false;
        for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
            if (q.storage_qualifier() != null && keyword.equals(q.storage_qualifier().getText())) return true;
        }
        return false;
    }
}
