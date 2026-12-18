package com.dhj.actinium.mixin.mod.whimcraft;

import com.dhj.actinium.mixinterface.features.tesr.CustomHeldItemRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Covers third-party implementations of the WhimCraft API without linking it from RenderItem. */
@Pseudo
@Mixin(targets = {
    "com.xinyihl.whimcraft.common.api.IItemDrawable",
    "com.xinyihl.whimcraft.api.IItemDrawable"
}, remap = false)
public interface MixinItemDrawable extends CustomHeldItemRenderer {}
