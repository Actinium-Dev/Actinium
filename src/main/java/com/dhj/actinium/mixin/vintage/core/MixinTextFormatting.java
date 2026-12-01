package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.util.text.FormattingCodes;
import net.minecraft.util.text.TextFormatting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import javax.annotation.Nullable;

@Mixin(TextFormatting.class)
public abstract class MixinTextFormatting {
    /**
     * @author Actinium contributors
     * @reason Avoid regex matchers when rendering unformatted entity names.
     */
    @Nullable
    @Overwrite
    public static String getTextWithoutFormattingCodes(@Nullable String text) {
        return FormattingCodes.strip(text);
    }
}
