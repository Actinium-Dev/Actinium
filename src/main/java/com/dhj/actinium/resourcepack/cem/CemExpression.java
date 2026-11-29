package com.dhj.actinium.resourcepack.cem;

/** A typed animation expression compiled when a model is loaded. */
public interface CemExpression {
    /** Distinguishes numeric model properties from boolean conditions. */
    enum Type { FLOAT, BOOL }

    /** Returns the expression's type before animation assignments are bound. */
    Type type();

    /** Evaluates a float, or a boolean represented by zero or one. */
    float evaluate();
}
