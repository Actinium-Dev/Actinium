package com.dhj.actinium.compat.extrautils2;

import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Extra Utilities 2 needs GLSM's logical state because core profiles omit legacy GL queries.
 */
public final class ExtraUtils2GLStateCompat {
    private ExtraUtils2GLStateCompat() {
    }

    public static int getInteger(int pname) {
        return GLSMQueries.glGetInteger(pname);
    }

    public static void getBoolean(int pname, ByteBuffer params) {
        GLSMQueries.glGetBoolean(pname, params);
    }

    public static float getFloat(int pname) {
        return GLSMQueries.glGetFloat(pname);
    }

    public static void getFloat(int pname, FloatBuffer params) {
        GLSMQueries.glGetFloat(pname, params);
    }

    public static boolean isEnabled(int cap) {
        return GLSMEnable.glIsEnabled(cap);
    }
}
