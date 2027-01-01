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
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelElytra;
import net.minecraft.client.model.ModelShield;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.entity.Entity;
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

    public static boolean drawItem(RenderItem renderer, IBakedModel model, ItemStack stack, Operation<Void> original) {
        return draw(itemGlint(stack) ? projection(stack) : GlintMode.NONE, original, renderer, model, stack);
    }

    public static void drawShield(ItemStack stack, ModelShield shield, Operation<Void> original) {
        draw(itemGlint(stack) ? GlintMode.ENTITY : GlintMode.NONE, original, shield);
    }

    /** FFD draws its own glint pass, so neither pass should inherit an outer projection. */
    public static void drawShieldWithOwnGlint(ModelShield shield, ItemStack stack, Operation<Void> original) {
        draw(GlintMode.NONE, original, shield, stack);
    }

    public static boolean drawElytra(ItemStack stack, ModelElytra model, Entity entity, float swing, float amount,
                                      float age, float yaw, float pitch, float scale, Operation<Void> original) {
        boolean inline = ArmorGlintBatching.isWorldGlintEnabled() && supported()
            && stack.isItemEnchanted() && !ItemPackRendering.overridesEquipmentGlint(stack);
        return draw(inline ? GlintMode.ARMOR : GlintMode.NONE, original, model, entity, swing, amount, age, yaw, pitch, scale);
    }

    public static boolean drawArmor(ItemStack stack, boolean skipGlint, ModelBase model, Entity entity, float swing,
                                    float amount, float age, float yaw, float pitch, float scale, Operation<Void> original) {
        if (skipGlint || !ArmorGlintBatching.isWorldGlintEnabled() || !supported() || !stack.hasEffect()) return false;
        return draw(GlintMode.ARMOR, original, model, entity, swing, amount, age, yaw, pitch, scale);
    }

    /** Keep the composed operation intact, including redirects from other model renderers. */
    static boolean draw(GlintMode mode, Operation<Void> original, Object... arguments) {
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        GlintMode previous = state.getInlineGlint();
        if (mode == previous) {
            original.call(arguments);
        } else {
            state.setInlineGlint(mode);
            try {
                original.call(arguments);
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
