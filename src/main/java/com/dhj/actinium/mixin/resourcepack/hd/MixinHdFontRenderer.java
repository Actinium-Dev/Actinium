package com.dhj.actinium.mixin.resourcepack.hd;

import com.dhj.actinium.resourcepack.hd.HdFontDrawing;
import com.dhj.actinium.resourcepack.hd.HdFontLayout;
import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.gtnewhorizons.angelica.client.font.FontProviderUnicode;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Mixin(FontRenderer.class)
abstract class MixinHdFontRenderer {
    @Shadow @Final protected ResourceLocation locationFontTexture;
    @Shadow protected int[] charWidth;
    @Shadow private byte[] glyphWidth;
    @Shadow private boolean unicodeFlag;
    @Shadow private boolean boldStyle;
    @Shadow protected float posX;

    @ModifyArg(method = "readFontTexture", at = @At(value = "INVOKE", remap = false,
        target = "Lnet/minecraft/client/gui/FontRenderer;getResource(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/resources/IResource;"))
    private ResourceLocation actinium$readPackFontDuringReload(ResourceLocation location) {
        return ResourcePackHd.fontTextureDuringReload(location);
    }

    @Inject(method = "readFontTexture", at = @At("RETURN"))
    private void actinium$publishRoundedFontWidths(CallbackInfo ci) {
        ResourcePackHd.fontWidthsDuringReload(locationFontTexture, charWidth);
    }

    @Inject(method = "readGlyphSizes", at = @At("RETURN"))
    private void actinium$reloadUnicodeWidths(CallbackInfo ci) {
        FontProviderUnicode.reload(glyphWidth);
    }

    @WrapOperation(method = "readGlyphSizes", at = @At(value = "INVOKE", target = "Ljava/io/InputStream;read([B)I"))
    private int actinium$readCompleteUnicodeWidths(InputStream input, byte[] widths, Operation<Integer> original) throws IOException {
        return input.readNBytes(widths, 0, widths.length);
    }

    @WrapMethod(method = "bindTexture")
    private void actinium$bindPackFont(ResourceLocation location, Operation<Void> original) {
        original.call(ResourcePackHd.fontTexture(location));
    }

    @WrapMethod(method = "getCharWidth")
    private int actinium$measurePackCharacter(char ch, Operation<Integer> original) {
        return HdFontLayout.charWidth((FontRenderer) (Object) this, locationFontTexture, ch, original.call(ch));
    }

    @WrapMethod(method = "getStringWidth")
    private int actinium$measurePackString(String text, Operation<Integer> original) {
        var layout = HdFontLayout.forRenderer((FontRenderer) (Object) this, locationFontTexture, glyphWidth);
        return layout == null ? original.call(text) : layout.width(text);
    }

    @WrapMethod(method = "trimStringToWidth(Ljava/lang/String;IZ)Ljava/lang/String;")
    private String actinium$trimPackString(String text, int width, boolean reverse, Operation<String> original) {
        var layout = HdFontLayout.forRenderer((FontRenderer) (Object) this, locationFontTexture, glyphWidth);
        return layout == null ? original.call(text, width, reverse) : layout.trim(text, width, reverse);
    }

    @WrapMethod(method = "sizeStringToWidth")
    private int actinium$wrapPackString(String text, int width, Operation<Integer> original) {
        var layout = HdFontLayout.forRenderer((FontRenderer) (Object) this, locationFontTexture, glyphWidth);
        return layout == null ? original.call(text, width) : layout.sizeToWidth(text, width);
    }

    @WrapMethod(method = "listFormattedStringToWidth")
    private List<String> actinium$wrapPackLines(String text, int width, Operation<List<String>> original) {
        var layout = HdFontLayout.forRenderer((FontRenderer) (Object) this, locationFontTexture, glyphWidth);
        return layout == null ? original.call(text, width) : layout.lines(text, width);
    }

    @WrapMethod(method = "renderChar")
    private float actinium$renderPackSpace(char ch, boolean italic, Operation<Float> original) {
        if (!unicodeFlag && (ch == ' ' || ch == 160)) return ResourcePackHd.fontWidth(locationFontTexture, 32, 4);
        return original.call(ch, italic);
    }

    @ModifyVariable(method = "renderDefaultChar", at = @At("STORE"), ordinal = 0)
    private float actinium$packGlyphExtent(float original) {
        return ResourcePackHd.hasFont(locationFontTexture) ? 7.99F : original;
    }

    @ModifyReturnValue(method = "renderDefaultChar", at = @At("RETURN"))
    private float actinium$packGlyphAdvance(float original, int index) {
        return ResourcePackHd.fontWidth(locationFontTexture, index, original);
    }

    @ModifyVariable(method = "renderStringAtPos", at = @At("STORE"), ordinal = 0)
    private float actinium$packBoldOffset(float original) {
        return original == 1 ? ResourcePackHd.fontBoldOffset(locationFontTexture, original) : original;
    }

    @ModifyArg(method = "renderStringAtPos", at = @At(value = "INVOKE", remap = false,
            target = "Lnet/minecraft/client/gui/FontRenderer;doDraw(F)V"))
    private float actinium$packBoldAdvance(float advance, @Local(ordinal = 0) float boldOffset) {
        return ResourcePackHd.hasFont(locationFontTexture) && boldStyle ? advance + boldOffset - 1 : advance;
    }

    @Inject(method = "doDraw", at = @At("RETURN"), remap = false)
    private void actinium$advanceFractionalPosition(float advance, CallbackInfo ci) {
        if (ResourcePackHd.hasFont(locationFontTexture)) posX += advance - (int) advance;
    }

    @WrapMethod(method = {"drawString(Ljava/lang/String;FFIZ)I", "renderString"})
    private int actinium$drawBlendedFont(String text, float x, float y, int color, boolean shadow, Operation<Integer> original) {
        return HdFontDrawing.draw(ResourcePackHd.fontBlend(locationFontTexture), () -> original.call(text, x, y, color, shadow));
    }
}
