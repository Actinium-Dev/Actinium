package com.dhj.actinium.test.font.mixinterface;

import net.minecraft.util.ResourceLocation;

/** Exposes the actual texture binding path to the transformed font regression probe. */
public interface FontTextureBinding {
    /** Binds the command texture through its owning renderer without requiring a GPU submission. */
    int actinium$bindFontTexture(ResourceLocation texture);
}
