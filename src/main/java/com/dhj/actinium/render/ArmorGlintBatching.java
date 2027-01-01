package com.dhj.actinium.render;

import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.rendering.tesr.GlintCapture;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelSkeleton;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.entity.Entity;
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
                                                 boolean skipRenderGlint, float swing, float amount, float age,
                                                 float yaw, float pitch, float scale, Operation<Void> original) {
        ArmorGlintBatching armor = null;
        if (!skipRenderGlint && stack.isItemEnchanted() && isWorldGlintEnabled()
            && BATCHER.isActive() && isVanillaArmorModel(model)) {
            armor = new ArmorGlintBatching(model, entity);
            if (!BATCHER.beginArmorCapture(armor.base)) armor = null;
        }
        drawModel(armor == null ? null : armor.base, model, entity, swing, amount, age, yaw, pitch, scale, original);
        return armor;
    }

    /**
     * Applies pack equipment effects before the standard captured glint path. {@code glintDraw} runs the
     * original {@code renderEnchantedGlint} call so an external mod's redirect on that site still applies;
     * {@code geometryDraw} renders the armor model for the pack glint layers.
     */
    public static void renderGlint(ItemStack stack, ArmorGlintBatching capture, ModelBase model, Entity entity,
                                    ResourceLocation texture, Runnable glintDraw, Runnable geometryDraw) {
        if (ItemPackRendering.overridesEquipmentGlint(stack)
            && ItemPackRendering.drawEquipmentGlint(stack, geometryDraw)) return;
        if (capture == null) {
            glintDraw.run();
            return;
        }
        ArmorGlintBatching previous = queued;
        try {
            if (capture.model == model && capture.entity == entity && GLSMCurrentAttribs.getOverlayA() == 0.0F
                && BATCHER.queueSkippedArmorGlint(capture.base, texture)) {
                queued = capture;
            }
            glintDraw.run();
        } finally {
            queued = previous;
            capture.base.reset();
        }
    }

    public static boolean isQueued(ModelBase model, Entity entity) {
        return queued != null && queued.model == model && queued.entity == entity;
    }

    public static GlintCapture drawGlintLayer(ModelBase model, Entity entity, float swing, float amount, float age,
                                              float yaw, float pitch, float scale, Operation<Void> original,
                                              int layer, GlintCapture firstLayer) {
        if (isQueued(model, entity)) return firstLayer;
        if (layer != 0 && replaySecondLayer(firstLayer)) return firstLayer;
        GlintCapture capture = null;
        if (layer == 0 && isWorldGlintEnabled() && isVanillaArmorModel(model) && BATCHER.canCaptureGlint()) {
            capture = new GlintCapture();
            if (!BATCHER.beginGlintCapture(capture)) capture = null;
        }
        drawModel(capture, model, entity, swing, amount, age, yaw, pitch, scale, original);
        return layer == 0 ? capture : firstLayer;
    }

    public static boolean replaySecondLayer(GlintCapture capture) {
        if (capture == null) return false;
        try {
            return BATCHER.replayGlint(capture);
        } finally {
            capture.reset();
        }
    }

    private static void drawModel(GlintCapture capture, ModelBase model, Entity entity, float swing, float amount,
                                  float age, float yaw, float pitch, float scale, Operation<Void> original) {
        boolean completed = false;
        try {
            original.call(model, entity, swing, amount, age, yaw, pitch, scale);
            completed = true;
        } finally {
            if (capture != null) {
                if (completed) capture.end();
                else capture.reset();
            }
        }
    }
}
