package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;

import java.util.function.UnaryOperator;

/** Keeps the original image quad's depth and scissor coverage without sampling the draw target. */
final class BloomAlphaMask {
    static final String FRAGMENT = """
        #version 120
        void main() {
            gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
        }
        """;

    private BloomAlphaMask() {}

    static <T> T draw(T target, UnaryOperator<T> render) {
        // The empty pass has already excluded deferred color overrides. Copy the live stack before mutating it.
        final ColorMask mask = GLSMBlend.getColorMask();
        final boolean red = mask.red, green = mask.green, blue = mask.blue, alpha = mask.alpha;
        try {
            GLSMBlend.glColorMask(false, false, false, alpha);
            return render.apply(target);
        } finally {
            GLSMBlend.glColorMask(red, green, blue, alpha);
        }
    }
}
