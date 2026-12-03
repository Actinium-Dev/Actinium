package com.dhj.actinium.mixin.mod.avaritia;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Provides the linked program whose uniforms Avaritia populated for this draw. */
@Pseudo
@Mixin(targets = "morph.avaritia.client.render.shader.ShaderHelper", remap = false)
public interface AccessorShaderHelper {
    @Accessor("cosmicShader")
    static int actinium$getCosmicShader() {
        throw new AssertionError();
    }
}
