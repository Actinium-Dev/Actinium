package com.gtnewhorizons.angelica.rendering;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.joml.Vector4fc;

public final class GlintClock {

    private static final double SPEED0 = 0.001;
    private static final double SPEED1 = 0.001 + 0.003;
    private static final double SIN0 = Math.sin(Math.toRadians(30.0));
    private static final double COS0 = Math.cos(Math.toRadians(30.0));
    private static final double SIN1 = Math.sin(Math.toRadians(-30.0));
    private static final double COS1 = Math.cos(Math.toRadians(-30.0));

    private static long millis;
    private static float armorU0, armorV0, armorU1, armorV1;
    private static final Matrix4f armorFirst = new Matrix4f(), armorSecond = new Matrix4f();
    private static final Vector4f inline = new Vector4f();
    private static final float GLINT_COS = (float) Math.cos(Math.toRadians(10));
    private static final float GLINT_SIN = (float) Math.sin(Math.toRadians(10));

    public static void beginFrame(long nowMillis) {
        millis = nowMillis;
        final double ticks = nowMillis / 50.0;

        final double f0 = ticks * SPEED0 * 20.0;
        final double du0 = frac(-f0 * SIN0 / 3.0);
        final double dv0 = frac(f0 * COS0 / 3.0);
        armorU0 = (float) (3.0 * (COS0 * du0 + SIN0 * dv0));
        armorV0 = (float) (3.0 * (-SIN0 * du0 + COS0 * dv0));

        final double f1 = ticks * SPEED1 * 20.0;
        final double du1 = frac(-f1 * SIN1 / 3.0);
        final double dv1 = frac(f1 * COS1 / 3.0);
        armorU1 = (float) (3.0 * (COS1 * du1 + SIN1 * dv1));
        armorV1 = (float) (3.0 * (-SIN1 * du1 + COS1 * dv1));
        armorFirst.scaling(0.33333334f).rotateZ((float) Math.toRadians(30)).translate(armorU0, armorV0, 0);
        armorSecond.scaling(0.33333334f).rotateZ((float) Math.toRadians(-30)).translate(armorU1, armorV1, 0);
    }

    public static Matrix4f secondArmorMatrix(Matrix4fc first) {
        return armorFirst.equals(first, 0.000001f) ? armorSecond : null;
    }

    public static Matrix4f firstArmorMatrix() {
        return armorFirst;
    }

    public static Matrix4f secondArmorMatrix() {
        return armorSecond;
    }

    public static long millis() {
        return millis;
    }

    public static Vector4fc inlineTransform() {
        return inlineTransform(millis, ActiniumRuntime.options().quality.glintSpeed);
    }

    static Vector4fc inlineTransform(long time, int speed) {
        long scaled = (long) (time * (speed / 100.0) * 8.0);
        return inline.set(-(scaled % 110000L) / 110000.0f, (scaled % 30000L) / 30000.0f, GLINT_COS, GLINT_SIN);
    }

    static boolean secondArmorLayer(Matrix4fc textureMatrix) {
        return textureMatrix.m01() < 0f;
    }

    public static void translateArmorGlint() {
        if (secondArmorLayer(GLSMMatrices.getMatrixStack())) {
            GLSMMatrices.glTranslatef(armorU1, armorV1, 0f);
        } else {
            GLSMMatrices.glTranslatef(armorU0, armorV0, 0f);
        }
    }

    private static double frac(double x) {
        return x - Math.floor(x);
    }

    private GlintClock() {}
}
