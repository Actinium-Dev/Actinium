package com.dhj.actinium.resourcepack.cem;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CemExpressionTest {
    private final Map<String, CemExpression> variables = new HashMap<>();
    private final AtomicLong time = new AtomicLong();
    private final CemExpressionCompiler compiler = new CemExpressionCompiler(variables::get, () -> 123.5, time::get);

    @Test
    void precedenceAndPartPathsMatchCemExpressions() {
        variables.put("head:ear.rx", CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> 0.5));
        assertEquals(1, evaluate("if(true || false && false, 1, 2)"));
        assertEquals(7, evaluate("1 + 2 * 3"));
        assertEquals(2, evaluate("8 / 2 / 2"));
        assertEquals(1, evaluate("if(1 + 2 < 4 && 5 >= 3, 1, 0)"));
        assertEquals(0, evaluate("head:ear.rx * 2 - 1"));
        assertEquals(-2, evaluate("-(4 - 2)"));
        assertEquals(3, evaluate("+3"));
    }

    @Test
    void conditionalAndBooleanOperatorsDoNotEvaluateUnusedBranches() {
        AtomicInteger reads = new AtomicInteger();
        variables.put("changed", CemExpressionCompiler.value(CemExpression.Type.BOOL, () -> reads.incrementAndGet()));
        variables.put("sample", CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> reads.incrementAndGet()));
        assertEquals(1, evaluate("true || changed"));
        assertEquals(0, evaluate("false && changed"));
        assertEquals(9, evaluate("if(false, sample, false, sample, 9)"));
        assertEquals(0, reads.get());
        assertEquals(1, evaluate("if(true, sample, 9)"));
        assertEquals(1, reads.get());
    }

    @Test
    void numericFunctionsRetainFloatAndNegativeRemainderSemantics() {
        assertEquals(-1.5F, evaluate("-5.5 % 2"));
        assertEquals(0.5F, evaluate("fmod(-5.5, 2)"));
        assertEquals(0.75F, evaluate("frac(-1.25)"));
        assertEquals(-9, evaluate("min(8, 4, -9, 0)"));
        assertEquals(8, evaluate("max(8, 4, -9, 0)"));
        assertEquals(2, evaluate("clamp(-3, 2, 7)"));
        assertEquals(4, evaluate("sqrt(pow(2, 4))"));
        assertEquals(180, evaluate("todeg(pi)"), 0.0001);
        assertEquals(1, evaluate("sin(torad(90))"), 0.0001);
        assertEquals(1, evaluate("between(2, 2, 3) && equals(1, 1.1, .2) && in(4, 2, 3, 4)"));
        assertEquals(123.5, evaluate("time()"));
    }

    @Test
    void extremaPreserveTwoArgumentNanAndSignedZeroSemantics() {
        assertEquals(3, evaluate("if(min(1,sqrt(-1)) == 1, 2, 3)"));
        assertTrue(Float.isNaN(evaluate("max(1,sqrt(-1))")));
        assertEquals(Float.NEGATIVE_INFINITY, evaluate("1/min(0,-0)"));
        assertEquals(Float.POSITIVE_INFINITY, evaluate("1/max(-0,0)"));
        assertEquals(1, evaluate("min(1,sqrt(-1),2)"));
    }

    @Test
    void expiredSmoothIntervalReturnsTheExactTarget() {
        float[] input = {100_000_000};
        variables.put("input", CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> input[0]));
        var expression = compiler.compile("smooth(42,input,1)");
        assertEquals(input[0], expression.evaluate());
        input[0] = 1;
        time.set(2000);
        assertEquals(1, expression.evaluate());
        input[0] = 2;
        assertEquals(1, expression.evaluate());
    }

    @Test
    void invalidTypesAndArityFailDuringBinding() {
        for (String text : new String[]{"unknown", "1 && true", "if(1, 2, 3)", "if(true, 2)",
                "sin(1, 2)", "true == false", "in(1)", "min()", "smooth(1)", "head.missing", "1 +"}) {
            assertThrows(IllegalArgumentException.class, () -> compiler.compile(text), text);
        }
    }

    @Test
    void explicitSmoothIdsShareStateAcrossModelCompilers() {
        var smoothing = new CemExpressionCompiler.Smoothing();
        float[] input = {0};
        variables.put("input", CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> input[0]));
        var first = new CemExpressionCompiler(variables::get, () -> 0, time::get, smoothing);
        var second = new CemExpressionCompiler(variables::get, () -> 0, time::get, smoothing);
        var left = first.compile("smooth(12, input, 1)");
        var right = second.compile("smooth(12, input, 1)");
        assertEquals(0, left.evaluate());
        input[0] = 10;
        time.set(100);
        float value = left.evaluate();
        assertTrue(value > 0 && value < 10);
        assertEquals(value, right.evaluate());
    }

    @Test
    void smoothKeepsIndependentCallsAndSharesExplicitIds() {
        float[] input = {0};
        variables.put("input", CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> input[0]));
        var automatic = compiler.compile("smooth(input, 1, 2)");
        var explicit = compiler.compile("smooth(42, input, 1, 2)");
        assertEquals(0, automatic.evaluate());
        assertEquals(0, explicit.evaluate());
        input[0] = 10;
        time.set(100);
        float rising = automatic.evaluate();
        assertTrue(rising > 0 && rising < 10);
        assertEquals(rising, explicit.evaluate());
        var second = compiler.compile("smooth(42, input)");
        assertEquals(rising, second.evaluate());
        input[0] = 0;
        time.set(200);
        float falling = automatic.evaluate();
        assertTrue(falling > 0 && falling < rising);
        time.set(3000);
        assertEquals(0, automatic.evaluate());
    }

    private float evaluate(String text) {
        return compiler.compile(text).evaluate();
    }
}
