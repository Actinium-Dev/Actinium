package com.dhj.actinium.render.iris;

import com.dhj.actinium.render.ArmorGlintBatching;
import com.dhj.actinium.render.GuiGlStateBoundary;
import com.dhj.actinium.render.RenderingState;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import java.util.Map;

/** Attaches glint to a base model only when its active shader reads the inline helpers. */
public final class InlineGlintRendering {
    private InlineGlintRendering() {}

    private static boolean supported() {
        return RenderingState.isRenderingWorld() && !GuiGlStateBoundary.isEntityGuiSurface()
            && Iris.enabled && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline
            && pipeline.usesInlineGlint() && ShaderGlint.canSampleInline();
    }

    private static GlintMode projection(ItemStack stack) {
        if (stack.getItem() == Items.CLOCK || stack.getItem() == Items.COMPASS) {
            return HandRenderer.INSTANCE.isActive() ? GlintMode.HAND_DECAL : GlintMode.DECAL;
        }
        return GlintMode.ITEM;
    }

    /** The instancer has already excluded custom pack effects before accepting a model. */
    public static GlintMode queuedItem(ItemStack stack) {
        return supported() ? projection(stack) : GlintMode.NONE;
    }

    private static boolean itemGlint(ItemStack stack) {
        return DroppedItemInstancer.shouldRenderEffect() && !ItemPackRendering.guiPerspective()
            && supported() && stack.hasEffect() && !ItemPackRendering.overridesItemGlint(stack);
    }

    public static boolean drawItem(ItemStack stack, Runnable draw) {
        return draw(itemGlint(stack) ? projection(stack) : GlintMode.NONE, draw);
    }

    public static void drawShield(ItemStack stack, Runnable draw) {
        draw(itemGlint(stack) ? GlintMode.ENTITY : GlintMode.NONE, draw);
    }

    public static boolean drawElytra(ItemStack stack, Runnable draw) {
        boolean inline = ArmorGlintBatching.isWorldGlintEnabled() && supported()
            && stack.isItemEnchanted() && !ItemPackRendering.overridesEquipmentGlint(stack);
        return draw(inline ? GlintMode.ARMOR : GlintMode.NONE, draw);
    }

    public static boolean drawArmor(ItemStack stack, boolean skipGlint, Runnable draw) {
        if (skipGlint || !ArmorGlintBatching.isWorldGlintEnabled() || !supported() || !stack.hasEffect()) return false;
        return draw(GlintMode.ARMOR, draw);
    }

    static boolean draw(GlintMode mode, Runnable geometry) {
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        GlintMode previous = state.getInlineGlint();
        if (mode == previous) {
            geometry.run();
        } else {
            state.setInlineGlint(mode);
            try {
                geometry.run();
            } finally {
                state.setInlineGlint(previous);
            }
        }
        if (mode == GlintMode.NONE) return false;
        recordDraw(mode, false);
        return true;
    }

    public static void recordDraw(GlintMode mode, boolean queued) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE)) return;
        RenderCaptures.event(CaptureEvidence.STATE, "iris_inline_glint", () -> Map.of(
            "projection", mode.name(), "queuedItem", queued, "shadow", ShadowRenderer.ACTIVE,
            "itemId", CapturedRenderingState.INSTANCE.getCurrentRenderedItem()), CaptureStackSite.DETECTION);
    }
}
