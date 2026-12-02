package com.dhj.actinium.mixin.vintage.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackPanorama;
import com.gtnewhorizons.angelica.render.PanoramaRenderer;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(GuiMainMenu.class)
public abstract class MixinGuiMainMenu extends GuiScreen {
    @Shadow
    private float panoramaTimer;

    // Other mods can replace these default title textures.
    @Shadow
    @Final
    private static ResourceLocation[] TITLE_PANORAMA_PATHS;

    @ModifyArgs(method = "drawScreen", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiMainMenu;drawGradientRect(IIIIII)V"))
    private void actinium$firstPanoramaOverlay(Args args) {
        var panorama = ResourcePackPanorama.current();
        if (panorama != null) {
            args.set(4, panorama.overlay1Top());
            args.set(5, panorama.overlay1Bottom());
        }
    }

    @ModifyArgs(method = "drawScreen", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/client/gui/GuiMainMenu;drawGradientRect(IIIIII)V"))
    private void actinium$secondPanoramaOverlay(Args args) {
        var panorama = ResourcePackPanorama.current();
        if (panorama != null) {
            args.set(4, panorama.overlay2Top());
            args.set(5, panorama.overlay2Bottom());
        }
    }

    /**
     * @author Actinium
     * @reason Replace the vanilla panorama path with the GTNH/Angelica implementation.
     */
    @Overwrite
    public void renderSkybox(int mouseX, int mouseY, float partialTicks) {
        PanoramaRenderer.getInstance()
            .renderSkybox(
                (int) this.panoramaTimer,
                partialTicks,
                TITLE_PANORAMA_PATHS,
                this.mc,
                this.width,
                this.height,
                this.zLevel
            );
    }
}
