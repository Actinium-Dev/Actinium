package com.dhj.actinium.render;

import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.rendering.tesr.GlintCapture;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelSkeleton;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerArmorBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

/** Reuses vanilla armor geometry while leaving the glint block's state changes to Minecraft. */
public final class ArmorGlintBatching {
    private static final ModelPartBatcher BATCHER = ModelPartBatcher.INSTANCE;
    private static ArmorGlintBatching queued;

    private final ModelBase model;
    private final Entity entity;
    private final GlintCapture base = new GlintCapture();

    private ArmorGlintBatching(ModelBase model, Entity entity) {
        this.model = model;
        this.entity = entity;
    }

    public static boolean isWorldArmor() {
        return RenderingState.isRenderingWorld() && !GuiGlStateBoundary.isEntityGuiSurface();
    }

    public static boolean isWorldGlintEnabled() {
        return isWorldArmor() && AngelicaConfig.glintWorld();
    }

    /** Keeps the world setting local to world armor while preserving GUI glint. */
    public static boolean shouldRenderGlint() {
        return !isWorldArmor() || AngelicaConfig.glintWorld();
    }

    private static boolean isVanillaArmorModel(ModelBase model) {
        Class<?> type = model.getClass();
        return type == ModelBiped.class || type == ModelSkeleton.class || type == ModelZombie.class;
    }

    public static ArmorGlintBatching captureBase(ModelBase model, Entity entity, ItemStack stack,
                                                  boolean skipRenderGlint, float swing, float amount,
                                                  float age, float yaw, float pitch, float scale) {
        if (skipRenderGlint || !stack.isItemEnchanted() || !isWorldGlintEnabled()
            || !BATCHER.isActive() || !isVanillaArmorModel(model)) {
            model.render(entity, swing, amount, age, yaw, pitch, scale);
            return null;
        }
        ArmorGlintBatching armor = new ArmorGlintBatching(model, entity);
        if (!BATCHER.beginArmorCapture(armor.base)) {
            model.render(entity, swing, amount, age, yaw, pitch, scale);
            return null;
        }
        drawCaptured(armor.base, model, entity, swing, amount, age, yaw, pitch, scale);
        return armor;
    }

    /** Applies pack equipment effects before the standard captured glint path. */
    public static void renderGlint(ItemStack stack, ArmorGlintBatching capture, RenderLivingBase<?> renderer,
                                    EntityLivingBase entity, ModelBase model, ResourceLocation texture,
                                    float swing, float amount, float partialTicks, float age,
                                    float yaw, float pitch, float scale) {
        if (ItemPackRendering.overridesEquipmentGlint(stack)
            && ItemPackRendering.drawEquipmentGlint(stack, () -> model.render(entity, swing, amount, age, yaw, pitch, scale))) return;
        renderGlint(capture, renderer, entity, model, texture, swing, amount, partialTicks, age, yaw, pitch, scale);
    }

    public static void renderGlint(ArmorGlintBatching capture, RenderLivingBase<?> renderer,
                                    EntityLivingBase entity, ModelBase model, ResourceLocation texture,
                                    float swing, float amount, float partialTicks, float age,
                                    float yaw, float pitch, float scale) {
        if (capture == null) {
            LayerArmorBase.renderEnchantedGlint(renderer, entity, model, swing, amount,
                partialTicks, age, yaw, pitch, scale);
            return;
        }
        ArmorGlintBatching previous = queued;
        try {
            if (capture.model == model && capture.entity == entity && GLSMCurrentAttribs.getOverlayA() == 0.0F
                && BATCHER.queueSkippedArmorGlint(capture.base, texture)) {
                queued = capture;
            }
            LayerArmorBase.renderEnchantedGlint(renderer, entity, model, swing, amount,
                partialTicks, age, yaw, pitch, scale);
        } finally {
            queued = previous;
            capture.base.reset();
        }
    }

    public static boolean isQueued(ModelBase model, Entity entity) {
        return queued != null && queued.model == model && queued.entity == entity;
    }

    public static GlintCapture drawGlintLayer(ModelBase model, Entity entity, float swing, float amount,
                                              float age, float yaw, float pitch, float scale,
                                              int layer, GlintCapture firstLayer) {
        if (isQueued(model, entity)) return firstLayer;
        if (layer != 0) {
            if (!replaySecondLayer(firstLayer)) {
                model.render(entity, swing, amount, age, yaw, pitch, scale);
            }
            return firstLayer;
        }
        if (isWorldGlintEnabled() && isVanillaArmorModel(model) && BATCHER.canCaptureGlint()) {
            GlintCapture capture = new GlintCapture();
            if (BATCHER.beginGlintCapture(capture)) {
                drawCaptured(capture, model, entity, swing, amount, age, yaw, pitch, scale);
                return capture;
            }
        }
        model.render(entity, swing, amount, age, yaw, pitch, scale);
        return null;
    }

    public static boolean replaySecondLayer(GlintCapture capture) {
        if (capture == null) return false;
        try {
            return BATCHER.replayGlint(capture);
        } finally {
            capture.reset();
        }
    }

    private static void drawCaptured(GlintCapture capture, ModelBase model, Entity entity,
                                      float swing, float amount, float age, float yaw, float pitch, float scale) {
        boolean completed = false;
        try {
            model.render(entity, swing, amount, age, yaw, pitch, scale);
            completed = true;
        } finally {
            if (completed) {
                capture.end();
            } else {
                capture.reset();
            }
        }
    }
}
