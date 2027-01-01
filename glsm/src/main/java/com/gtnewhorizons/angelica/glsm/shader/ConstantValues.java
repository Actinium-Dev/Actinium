package com.gtnewhorizons.angelica.glsm.shader;

import org.antlr.v4.runtime.ParserRuleContext;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ConstantValues {

    // Numeric kinds follow GLSL's implicit conversion order.
    enum Kind { BOOL, INT, UINT, FLOAT }

    private static final int UNSIZED = -1;

    /** A constructor keeps the declared type until its addressable uniforms are known. */
    private sealed interface Type permits Numeric, Array, Structure {}

    private record Array(Type element, int length) implements Type {}
    private record Field(String name, Type type) {}
    private record Structure(String name, List<Field> fields) implements Type {}
    private record Numeric(Kind kind, int rows, int columns) implements Type {
        private int components() {
            return rows * columns;
        }
    }

    /** Raw 32-bit components, matrices column by column, unpadded. */
    private record Value(Type type, int[] words) {
        private int emit(String name, Type part, int offset, Map<String, int[]> output, boolean rename) {
            if (part instanceof Structure structure) {
                for (Field field : structure.fields) {
                    offset = emit(name + "." + field.name, field.type, offset, output, rename);
                }
            } else if (part instanceof Array array && !(array.element instanceof Numeric)) {
                for (int i = 0; i < array.length; i++) {
                    offset = emit(name + "[" + i + "]", array.element, offset, output, rename);
                }
            } else {
                // GL exposes the innermost numeric array as a single location range.
                int size = part instanceof Array array ? array.length * ((Numeric) array.element).components()
                    : ((Numeric) part).components();
                output.put(rename ? GlslVulkanPreprocess.targetName(name) : name,
                    size == words.length ? words : Arrays.copyOfRange(words, offset, offset + size));
                offset += size;
            }
            return offset;
        }
    }

    private final ShaderIndex index;
    private final ConstantInts ints;
    private @Nullable Map<String, Structure> structures;

    ConstantValues(ShaderIndex index) {
        this.index = index;
        this.ints = new ConstantInts(index);
    }

    private @Nullable Structure structure(String name) {
        if (structures != null) return structures.get(name);
        structures = new HashMap<>();
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list == null || list.single_declaration() == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (type == null || type.type_specifier() == null || type.type_specifier().type_specifier_nonarray() == null) continue;
            var spec = type.type_specifier().type_specifier_nonarray().struct_specifier();
            if (spec == null || spec.IDENTIFIER() == null) continue;
            var parsed = parseStructure(spec);
            if (parsed != null) structures.put(parsed.name, parsed);
        }
        return structures.get(name);
    }

    private @Nullable Structure parseStructure(GLSLParser.Struct_specifierContext spec) {
        List<Field> fields = new ArrayList<>();
        for (var group : spec.struct_declaration_list().struct_declaration()) {
            for (var field : group.struct_declarator_list().struct_declarator()) {
                Type type = type(group.type_specifier(), field.array_specifier());
                if (type == null || type instanceof Array array && array.length == UNSIZED) return null;
                fields.add(new Field(field.IDENTIFIER().getText(), type));
            }
        }
        return new Structure(spec.IDENTIFIER() == null ? "" : spec.IDENTIFIER().getText(), fields);
    }

    int collect(GLSLParser.Type_specifierContext specifier, GLSLParser.Typeless_declarationContext declarator,
                Map<String, int[]> output, boolean rename) {
        String name = declarator.IDENTIFIER().getText();
        Value value = initialValue(specifier, declarator);
        if (value == null) {
            output.put(rename ? GlslVulkanPreprocess.targetName(name) : name, new int[0]);
            return 0;
        }
        value.emit(name, value.type, 0, output, rename);
        return value.type instanceof Array array ? array.length : 0;
    }

    private @Nullable Value initialValue(GLSLParser.Type_specifierContext specifier, GLSLParser.Typeless_declarationContext declarator) {
        final Type type = type(specifier, declarator.array_specifier());
        return type == null ? null : initialize(type, declarator.initializer());
    }

    private @Nullable Value initialize(Type type, ParserRuleContext expression) {
        if (expression instanceof GLSLParser.InitializerContext initializer) {
            var list = initializer.initializer_list();
            if (list != null) return aggregate(type, list.initializer());
            expression = initializer.assignment_expression();
        }
        return widen(value(expression), type);
    }

    private @Nullable Type type(GLSLParser.Type_specifierContext specifier, GLSLParser.@Nullable Array_specifierContext declarator) {
        var base = specifier.type_specifier_nonarray();
        var spec = base.struct_specifier();
        Type element;
        if (spec == null) element = elementType(base.getText());
        else if (spec.IDENTIFIER() == null) element = parseStructure(spec);
        else element = structure(spec.IDENTIFIER().getText());
        return dimensions(dimensions(element, specifier.array_specifier()), declarator);
    }

    private @Nullable Type dimensions(@Nullable Type type, GLSLParser.@Nullable Array_specifierContext array) {
        if (type == null || array == null) return type;
        var dimensions = array.dimension();
        for (int i = dimensions.size() - 1; i >= 0; i--) {
            type = array(type, dimensions.get(i).constant_expression());
            if (type == null) return null;
        }
        return type;
    }

    private @Nullable Array array(Type element, @Nullable ParserRuleContext size) {
        if (element instanceof Array inner && inner.length == UNSIZED) return null;
        if (size == null) return new Array(element, UNSIZED);
        Integer length = ints.value(size);
        return length == null || length <= 0 ? null : new Array(element, length);
    }

    private @Nullable Type elementType(String name) {
        return switch (name) {
            case "float" -> vector(Kind.FLOAT, 1);
            case "vec2" -> vector(Kind.FLOAT, 2);
            case "vec3" -> vector(Kind.FLOAT, 3);
            case "vec4" -> vector(Kind.FLOAT, 4);
            case "int" -> vector(Kind.INT, 1);
            case "ivec2" -> vector(Kind.INT, 2);
            case "ivec3" -> vector(Kind.INT, 3);
            case "ivec4" -> vector(Kind.INT, 4);
            case "uint" -> vector(Kind.UINT, 1);
            case "uvec2" -> vector(Kind.UINT, 2);
            case "uvec3" -> vector(Kind.UINT, 3);
            case "uvec4" -> vector(Kind.UINT, 4);
            case "bool" -> vector(Kind.BOOL, 1);
            case "bvec2" -> vector(Kind.BOOL, 2);
            case "bvec3" -> vector(Kind.BOOL, 3);
            case "bvec4" -> vector(Kind.BOOL, 4);
            case "mat2", "mat2x2" -> matrix(2, 2);
            case "mat2x3" -> matrix(2, 3);
            case "mat2x4" -> matrix(2, 4);
            case "mat3x2" -> matrix(3, 2);
            case "mat3", "mat3x3" -> matrix(3, 3);
            case "mat3x4" -> matrix(3, 4);
            case "mat4x2" -> matrix(4, 2);
            case "mat4x3" -> matrix(4, 3);
            case "mat4", "mat4x4" -> matrix(4, 4);
            default -> structure(name);
        };
    }

    private static Numeric vector(Kind kind, int rows) {
        return new Numeric(kind, rows, 1);
    }

    private static Numeric matrix(int columns, int rows) {
        return new Numeric(Kind.FLOAT, rows, columns);
    }

    private static @Nullable Value widen(@Nullable Value value, Type type) {
        if (value == null) return null;
        if (value.type.equals(type)) return value;
        if (type instanceof Array array && array.length == UNSIZED && value.type instanceof Array from
            && from.element.equals(array.element)) return value;
        if (!(type instanceof Numeric to) || !(value.type instanceof Numeric from)
            || from.rows != to.rows || from.columns != to.columns) return null;
        return from.kind == Kind.BOOL || from.kind.compareTo(to.kind) > 0 ? null : convert(value, to.kind);
    }

    private static Value convert(Value value, Kind to) {
        final Numeric from = (Numeric) value.type;
        if (from.kind == to) return value;
        final int[] words = new int[value.words.length];
        for (int i = 0; i < words.length; i++) words[i] = convert(value.words[i], from.kind, to);
        return new Value(new Numeric(to, from.rows, from.columns), words);
    }

    private static int convert(int word, Kind from, Kind to) {
        return switch (to) {
            case FLOAT -> Float.floatToRawIntBits(from == Kind.UINT ? (float) (word & 0xFFFFFFFFL) : (float) word);
            case BOOL -> (from == Kind.FLOAT ? Float.intBitsToFloat(word) != 0f : word != 0) ? 1 : 0;
            case INT -> from == Kind.FLOAT ? (int) Float.intBitsToFloat(word) : word;
            case UINT -> from == Kind.FLOAT ? (int) (long) Float.intBitsToFloat(word) : word;
        };
    }

    private @Nullable Value value(@Nullable ParserRuleContext expression) {
        if (expression instanceof GLSLParser.ExpressionContext e) return e.COMMA() == null ? value(e.assignment_expression()) : null;
        if (expression instanceof GLSLParser.Assignment_expressionContext a) return value(a.constant_expression());
        if (expression instanceof GLSLParser.Constant_expressionContext c) return c.QUESTION() == null ? value(c.binary_expression()) : null;
        if (expression instanceof GLSLParser.Binary_expressionContext b) return value(b.unary_expression());
        if (expression instanceof GLSLParser.Unary_expressionContext u) return u.postfix_expression() != null ? postfix(u.postfix_expression()) : negated(u);
        return null;
    }

    private @Nullable Value negated(GLSLParser.Unary_expressionContext u) {
        final Value operand = u.unary_operator() == null || u.unary_operator().DASH() == null ? null : value(u.unary_expression());
        if (operand == null || !(operand.type instanceof Numeric numeric) || numeric.kind == Kind.BOOL) return null;
        final int[] words = new int[operand.words.length];
        for (int i = 0; i < words.length; i++) {
            words[i] = numeric.kind == Kind.FLOAT ? Float.floatToRawIntBits(-Float.intBitsToFloat(operand.words[i])) : -operand.words[i];
        }
        return new Value(operand.type, words);
    }

    private @Nullable Value postfix(GLSLParser.Postfix_expressionContext p) {
        if (p.primary_expression() != null) return primary(p.primary_expression());
        if (p.function_call_parameters() == null) return null;
        final Type type = p.type_specifier() == null ? structureConstructor(p.postfix_expression()) : type(p.type_specifier(), null);
        if (type == null) return null;
        var expressions = p.function_call_parameters().assignment_expression();
        if (!(type instanceof Numeric numeric)) return aggregate(type, expressions);
        final List<Value> arguments = new ArrayList<>();
        for (GLSLParser.Assignment_expressionContext argument : expressions) {
            final Value value = value(argument);
            if (value == null) return null;
            arguments.add(value);
        }
        if (arguments.isEmpty()) return null;
        return construct(numeric, arguments);
    }

    // The grammar parses user-defined constructors as function calls on a possibly indexed name.
    private @Nullable Type structureConstructor(GLSLParser.Postfix_expressionContext callee) {
        if (callee == null || structures == null) return null;
        var base = callee;
        while (base.LEFT_BRACKET() != null) base = base.postfix_expression();
        Type type = structures.get(base.getText());
        if (type == null) return null;
        for (; callee != base; callee = callee.postfix_expression()) {
            type = array(type, callee.integer_expression());
            if (type == null) return null;
        }
        return type;
    }

    private @Nullable Value aggregate(Type type, List<? extends ParserRuleContext> expressions) {
        int length = expressions.size();
        if (length == 0) return null;
        Type element = null;
        if (type instanceof Array array) {
            if (array.length != UNSIZED && array.length != length) return null;
            if (array.length == UNSIZED) type = new Array(array.element, length);
            element = array.element;
        } else if (type instanceof Numeric numeric) {
            // Brace lists initialize vector components or matrix columns with implicit conversions.
            if (length != (numeric.columns == 1 ? numeric.rows : numeric.columns)) return null;
            element = vector(numeric.kind, numeric.columns == 1 ? 1 : numeric.rows);
        } else if (((Structure) type).fields.size() != length) return null;
        int[][] parts = new int[length][];
        int size = 0;
        for (int i = 0; i < length; i++) {
            Type field = element == null ? ((Structure) type).fields.get(i).type : element;
            Value part = initialize(field, expressions.get(i));
            if (part == null) return null;
            parts[i] = part.words;
            size += part.words.length;
        }
        int[] words = new int[size];
        int at = 0;
        for (int[] part : parts) {
            System.arraycopy(part, 0, words, at, part.length);
            at += part.length;
        }
        return new Value(type, words);
    }

    private static @Nullable Value construct(Numeric type, List<Value> arguments) {
        final int[] words = new int[type.components()];
        if (arguments.size() == 1 && arguments.get(0).type instanceof Numeric first && first.components() == 1) {
            final int scalar = convert(arguments.get(0), type.kind).words[0];
            if (type.columns == 1) {
                Arrays.fill(words, scalar);
            } else {
                for (int d = 0; d < Math.min(type.columns, type.rows); d++) words[d * type.rows + d] = scalar;
            }
            return new Value(type, words);
        }
        int at = 0;
        for (Value argument : arguments) {
            if (at == words.length || !(argument.type instanceof Numeric numeric)) return null;
            if (type.columns > 1 && numeric.columns > 1) return null;
            final Value converted = convert(argument, type.kind);
            for (int i = 0; i < converted.words.length && at < words.length; i++) words[at++] = converted.words[i];
        }
        return at == words.length ? new Value(type, words) : null;
    }

    private @Nullable Value primary(GLSLParser.Primary_expressionContext p) {
        if (p.TRUE() != null) return scalar(Kind.BOOL, 1);
        if (p.FALSE() != null) return scalar(Kind.BOOL, 0);
        if (p.INTCONSTANT() != null) return scalar(Kind.INT, ConstantInts.literal(p.INTCONSTANT().getText()));
        if (p.UINTCONSTANT() != null) return scalar(Kind.UINT, ConstantInts.literal(p.UINTCONSTANT().getText()));
        if (p.FLOATCONSTANT() != null) return scalar(Kind.FLOAT, Float.floatToRawIntBits(Float.parseFloat(p.FLOATCONSTANT().getText())));
        if (p.expression() != null) return value(p.expression());
        final ShaderIndex.Constant constant = p.variable_identifier() == null ? null : index.constant(p.variable_identifier().getText(), p);
        return constant == null ? null : initialValue(constant.type(), constant.declarator());
    }

    private static @Nullable Value scalar(Kind kind, @Nullable Integer word) {
        return word == null ? null : new Value(vector(kind, 1), new int[] {word});
    }
}
