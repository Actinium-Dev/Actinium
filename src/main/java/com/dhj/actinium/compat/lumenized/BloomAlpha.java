package com.dhj.actinium.compat.lumenized;

import codechicken.lib.render.shader.ShaderObject;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import gregtech.client.shader.Shaders;
import net.minecraft.client.shader.Framebuffer;

/** Replaces the final copy of a zero-bloom combine with its only visible change. */
public final class BloomAlpha {
    private static ShaderObject fragment;
    private static int program;

    private BloomAlpha() {}

    public static Framebuffer write(Framebuffer main) {
        if (main == null || Shaders.IMAGE_F == null || !Shaders.allowedShader()) return main;
        if (fragment == null) {
            fragment = new ShaderObject(ShaderObject.ShaderType.FRAGMENT, BloomAlphaMask.FRAGMENT)
                .addLinkCallback(id -> program = id);
        }
        return BloomAlphaMask.draw(main, target -> Shaders.renderFullImageInFBO(target, fragment, null));
    }

    /** Shaders.initShaders clears its program map without deleting the linked GL objects. */
    public static void release() {
        if (program != 0) {
            GLSMPrograms.glDeleteProgram(program);
            program = 0;
        }
        if (fragment != null) {
            fragment.disposeObject();
            fragment = null;
        }
    }
}
