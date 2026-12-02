package com.dhj.actinium.resourcepack.cem;

import kroppeb.stareval.element.ExpressionElement;
import kroppeb.stareval.element.token.IdToken;
import kroppeb.stareval.element.token.NumberToken;
import kroppeb.stareval.element.tree.BinaryExpressionElement;
import kroppeb.stareval.element.tree.FunctionCall;
import kroppeb.stareval.element.tree.UnaryExpressionElement;
import kroppeb.stareval.exception.ParseException;
import kroppeb.stareval.parser.BinaryOp;
import kroppeb.stareval.parser.Parser;
import kroppeb.stareval.parser.ParserOptions;
import kroppeb.stareval.parser.UnaryOp;
import net.minecraft.util.math.MathHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;

import static com.dhj.actinium.resourcepack.cem.CemExpression.Type.BOOL;
import static com.dhj.actinium.resourcepack.cem.CemExpression.Type.FLOAT;

/** Compiles the scalar CEM language with its own operator precedence and short circuit evaluation. */
public final class CemExpressionCompiler {
    private static final ParserOptions OPTIONS = options();
    private static final float[] INVERSE_SINE = inverseSineTable();
    private final Function<String, CemExpression> variables;
    private final DoubleSupplier worldTime;
    private final LongSupplier clock;
    private final Smoothing smoothing;

    public CemExpressionCompiler(Function<String, CemExpression> variables, DoubleSupplier worldTime, LongSupplier clock) {
        this(variables, worldTime, clock, new Smoothing());
    }

    public CemExpressionCompiler(Function<String, CemExpression> variables, DoubleSupplier worldTime, LongSupplier clock,
                                 Smoothing smoothing) {
        this.variables = variables;
        this.worldTime = worldTime;
        this.clock = clock;
        this.smoothing = smoothing;
    }

    public CemExpression compile(String text) {
        try {
            return compile(Parser.parse(text, OPTIONS));
        } catch (ParseException exception) {
            throw new IllegalArgumentException("Invalid CEM expression: " + text, exception);
        }
    }

    public static CemExpression value(CemExpression.Type type, DoubleSupplier supplier) {
        return new Value(type, supplier);
    }

    private CemExpression compile(ExpressionElement element) {
        return switch (element) {
            case NumberToken number -> new Constant(Float.parseFloat(number.getNumber()));
            case IdToken id -> {
                CemExpression variable = variables.apply(id.getId());
                yield variable != null ? variable : function(id.getId(), List.of());
            }
            case FunctionCall call -> function(call.id(), call.args());
            case BinaryExpressionElement binary -> function(binary.op().name(), List.of(binary.left(), binary.right()));
            case UnaryExpressionElement unary -> function(unary.op().name(), List.of(unary.inner()));
            default -> throw new IllegalArgumentException("Unsupported CEM expression: " + element);
        };
    }

    private CemExpression function(String name, List<? extends ExpressionElement> arguments) {
        CemExpression[] args = arguments.stream().map(this::compile).toArray(CemExpression[]::new);
        int count = args.length;
        int minimum = switch (name) {
            case "pi", "random", "time", "true", "false" -> 0;
            case "neg", "pos", "!", "sin", "cos", "asin", "acos", "tan", "atan", "torad", "todeg",
                 "min", "max", "abs", "floor", "ceil", "exp", "frac", "log", "round", "signum", "sqrt", "smooth" -> 1;
            case "+", "-", "*", "/", "%", "atan2", "pow", "fmod", "&&", "||", ">", ">=", "<", "<=", "==", "!=", "in" -> 2;
            case "clamp", "if", "between", "equals" -> 3;
            default -> throw new IllegalArgumentException("Unknown CEM variable or function: " + name);
        };
        int maximum = switch (name) {
            case "min", "max", "in", "if" -> Integer.MAX_VALUE;
            case "smooth" -> 4;
            default -> minimum;
        };
        if (count < minimum || count > maximum || name.equals("if") && count % 2 == 0) {
            throw new IllegalArgumentException("Invalid argument count for " + name + ": " + count);
        }
        for (int i = 0; i < count; i++) {
            boolean condition = name.equals("!") || name.equals("&&") || name.equals("||")
                    || name.equals("if") && i < count - 1 && i % 2 == 0;
            if (args[i].type() != (condition ? BOOL : FLOAT)) {
                throw new IllegalArgumentException("Invalid argument type for " + name + " at " + i);
            }
        }
        CemExpression.Type type = switch (name) {
            case "!", "&&", "||", ">", ">=", "<", "<=", "==", "!=", "between", "equals", "in", "true", "false" -> BOOL;
            default -> FLOAT;
        };
        if (name.equals("smooth")) {
            return smooth(args);
        }
        return value(type, () -> evaluate(name, args));
    }

    private float evaluate(String name, CemExpression[] args) {
        return switch (name) {
            case "pi" -> (float) Math.PI;
            case "time" -> (float) worldTime.getAsDouble();
            case "random" -> (float) Math.random();
            case "true" -> 1;
            case "false" -> 0;
            case "+" -> args[0].evaluate() + args[1].evaluate();
            case "-" -> args[0].evaluate() - args[1].evaluate();
            case "*" -> args[0].evaluate() * args[1].evaluate();
            case "/" -> args[0].evaluate() / args[1].evaluate();
            case "%" -> remainder(args[0].evaluate(), args[1].evaluate(), false);
            case "fmod" -> remainder(args[0].evaluate(), args[1].evaluate(), true);
            case "neg" -> -args[0].evaluate();
            case "pos" -> args[0].evaluate();
            case "sin" -> MathHelper.sin(args[0].evaluate());
            case "cos" -> MathHelper.cos(args[0].evaluate());
            case "asin" -> inverseSine(args[0].evaluate());
            case "acos" -> (float) (Math.PI / 2) - inverseSine(args[0].evaluate());
            case "tan" -> (float) Math.tan(args[0].evaluate());
            case "atan" -> (float) Math.atan(args[0].evaluate());
            case "atan2" -> (float) MathHelper.atan2(args[0].evaluate(), args[1].evaluate());
            case "torad" -> args[0].evaluate() / 180 * (float) Math.PI;
            case "todeg" -> args[0].evaluate() * 180 / (float) Math.PI;
            case "min" -> extremum(args, true);
            case "max" -> extremum(args, false);
            case "clamp" -> MathHelper.clamp(args[0].evaluate(), args[1].evaluate(), args[2].evaluate());
            case "abs" -> Math.abs(args[0].evaluate());
            case "floor" -> MathHelper.floor(args[0].evaluate());
            case "ceil" -> MathHelper.ceil(args[0].evaluate());
            case "exp" -> (float) Math.exp(args[0].evaluate());
            case "frac" -> (float) MathHelper.frac(args[0].evaluate());
            case "log" -> (float) Math.log(args[0].evaluate());
            case "pow" -> (float) Math.pow(args[0].evaluate(), args[1].evaluate());
            case "round" -> Math.round(args[0].evaluate());
            case "signum" -> Math.signum(args[0].evaluate());
            case "sqrt" -> MathHelper.sqrt(args[0].evaluate());
            case "!" -> bool(args[0].evaluate() == 0);
            case "&&" -> bool(args[0].evaluate() != 0 && args[1].evaluate() != 0);
            case "||" -> bool(args[0].evaluate() != 0 || args[1].evaluate() != 0);
            case ">" -> bool(args[0].evaluate() > args[1].evaluate());
            case ">=" -> bool(args[0].evaluate() >= args[1].evaluate());
            case "<" -> bool(args[0].evaluate() < args[1].evaluate());
            case "<=" -> bool(args[0].evaluate() <= args[1].evaluate());
            case "==" -> bool(args[0].evaluate() == args[1].evaluate());
            case "!=" -> bool(args[0].evaluate() != args[1].evaluate());
            case "equals" -> bool(Math.abs(args[0].evaluate() - args[1].evaluate()) <= args[2].evaluate());
            case "between" -> between(args);
            case "in" -> contains(args);
            case "if" -> conditional(args);
            default -> throw new IllegalArgumentException("Unknown CEM function: " + name);
        };
    }

    private CemExpression smooth(CemExpression[] args) {
        boolean explicitId = args[0] instanceof Constant;
        if (explicitId && args.length < 2) {
            throw new IllegalArgumentException("smooth with a constant ID requires a value");
        }
        int[] automaticId = {-1};
        return value(FLOAT, () -> {
            if (!explicitId && automaticId[0] < 0) {
                automaticId[0] = smoothing.nextId++;
            }
            int id = explicitId ? (int) args[0].evaluate() : automaticId[0];
            int offset = explicitId ? 1 : 0;
            float target = args[offset].evaluate();
            float up = args.length > offset + 1 ? args[offset + 1].evaluate() : 1;
            float down = args.length > offset + 2 ? args[offset + 2].evaluate() : up;
            long now = clock.getAsLong();
            return smoothing.values.computeIfAbsent(id, key -> new Smooth(target, now)).update(target, up, down, now);
        });
    }

    private static float bool(boolean value) {
        return value ? 1 : 0;
    }

    private static float inverseSine(float value) {
        return INVERSE_SINE[(int) ((value + 1F) * 32767.5) & 65535];
    }

    private static float[] inverseSineTable() {
        float[] values = new float[65536];
        for (int i = 0; i < values.length; i++) {
            values[i] = (float) Math.asin(i / 32767.5 - 1);
        }
        values[32767] = 0;
        return values;
    }

    private static float remainder(float x, float y, boolean floor) {
        return x - y * (floor ? MathHelper.floor(x / y) : (int) (x / y));
    }

    private static float extremum(CemExpression[] args, boolean minimum) {
        float value = args[0].evaluate();
        if (args.length == 2) {
            float other = args[1].evaluate();
            return minimum ? Math.min(value, other) : Math.max(value, other);
        }
        for (int i = 1; i < args.length; i++) {
            float next = args[i].evaluate();
            if (minimum ? next < value : next > value) {
                value = next;
            }
        }
        return value;
    }

    private static float between(CemExpression[] args) {
        float value = args[0].evaluate();
        return bool(value >= args[1].evaluate() && value <= args[2].evaluate());
    }

    private static float contains(CemExpression[] args) {
        float value = args[0].evaluate();
        for (int i = 1; i < args.length; i++) {
            if (value == args[i].evaluate()) {
                return 1;
            }
        }
        return 0;
    }

    private static float conditional(CemExpression[] args) {
        for (int i = 0; i < args.length - 1; i += 2) {
            if (args[i].evaluate() != 0) {
                return args[i + 1].evaluate();
            }
        }
        return args[args.length - 1].evaluate();
    }

    private static ParserOptions options() {
        var builder = new ParserOptions.Builder();
        String[][] levels = {{"*", "/", "%"}, {"+", "-"}, {">", ">=", "<", "<="}, {"==", "!="}, {"&&"}, {"||"}};
        for (int i = 0; i < levels.length; i++) {
            for (String operator : levels[i]) {
                builder.addBinaryOp(operator, new BinaryOp(operator, i));
            }
        }
        builder.addUnaryOp("-", new UnaryOp("neg"));
        builder.addUnaryOp("+", new UnaryOp("pos"));
        builder.addUnaryOp("!", new UnaryOp("!"));
        builder.setTokenRules(new ParserOptions.TokenRules() {
            @Override
            public boolean isIdPart(char c) {
                return ParserOptions.TokenRules.super.isIdPart(c) || c == '.' || c == ':';
            }
        });
        return builder.build();
    }

    private record Value(Type type, DoubleSupplier supplier) implements CemExpression {
        @Override public float evaluate() { return (float) supplier.getAsDouble(); }
    }

    private record Constant(float evaluate) implements CemExpression {
        @Override public Type type() { return FLOAT; }
    }

    /** Shares explicit smooth IDs across every model in the active pack snapshot. */
    public static final class Smoothing {
        private final Map<Integer, Smooth> values = new HashMap<>();
        private int nextId = 1;
    }

    private static final class Smooth {
        private float value;
        private long time;

        private Smooth(float value, long time) {
            this.value = value;
            this.time = time;
        }

        private float update(float target, float up, float down, long now) {
            float elapsed = (now - time) / 1000F;
            float fade = target >= value ? up : down;
            if (elapsed > 0) {
                if (fade > elapsed && Math.abs(target - value) > 1.0E-6F) {
                    float weight = MathHelper.clamp(elapsed / fade * (4.61F - 1 / (0.13F + fade / elapsed / 10)), 0, 1);
                    value += (target - value) * weight;
                } else {
                    value = target;
                }
            }
            time = now;
            return value;
        }
    }
}
