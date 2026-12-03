package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.entity.EntityNames;
import com.dhj.actinium.render.model.PreparedModelAnimation;
import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import com.dhj.actinium.mixinterface.features.iris.EntityTextureBinder;
import com.gtnewhorizons.angelica.rendering.tesr.ModelTextureBindings;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBrackets;
import com.dhj.actinium.mixinterface.features.iris.LivingEntityColorAccess;
import com.dhj.actinium.mixinterface.features.iris.LivingEntityLayerAccess;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.ItemIdManager;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseIrisMixin<T extends EntityLivingBase>
    implements LivingEntityColorAccess, LivingEntityLayerAccess {
    @Invoker("getColorMultiplier")
    public abstract int actinium$getColorMultiplier(EntityLivingBase entity, float brightness, float partialTicks);

    @Invoker("getMainModel")
    public abstract ModelBase actinium$getMainModel();

    @Override
    public boolean actinium$isRenderOutline() {
        return ((RenderLivingBase<?>) (Object) this).renderOutlines;
    }

    @Invoker("setBrightness")
    public abstract boolean actinium$setBrightness(EntityLivingBase entity, float partialTicks, boolean combineTextures);

    @Invoker("unsetBrightness")
    public abstract void actinium$unsetBrightness();

    @Redirect(method = "applyRotations(Lnet/minecraft/entity/EntityLivingBase;FFF)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/text/TextFormatting;getTextWithoutFormattingCodes(Ljava/lang/String;)Ljava/lang/String;"))
    private String actinium$compareRotationName(String name) {
        return EntityNames.rotationName(name);
    }

    @Redirect(method = "renderModel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/RenderLivingBase;bindEntityTexture(Lnet/minecraft/entity/Entity;)Z"))
    private boolean actinium$collectBaseTexture(RenderLivingBase<?> renderer, Entity entity) {
        return ModelTextureBindings.bindEntity((EntityTextureBinder) renderer, entity);
    }

    @Redirect(method = "renderModel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private void actinium$accountMainModel(ModelBase model, Entity entityIn, float limbSwing, float limbSwingAmount, float ageInTicks,
                                           float netHeadYaw, float headPitch, float scale) {
        TesrBrackets.renderModel(model, entityIn, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scale);
    }

    @Redirect(method = "doRender(Lnet/minecraft/entity/EntityLivingBase;DDDFF)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/ModelBase;setRotationAngles(FFFFFFLnet/minecraft/entity/Entity;)V"))
    private void actinium$prepareModelAnimation(ModelBase model, float limbSwing, float limbSwingAmount,
                                                float ageInTicks, float netHeadYaw, float headPitch,
                                                float scale, Entity entity) {
        CemRenderContext.animation(limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scale);
        PreparedModelAnimation.prepare(model, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scale, entity);
    }

    @Redirect(
        method = "setBrightness(Lnet/minecraft/entity/EntityLivingBase;FZ)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderLivingBase;getColorMultiplier(Lnet/minecraft/entity/EntityLivingBase;FF)I"
        ),
        require = 0
    )
    private int actinium$captureEntityColor(
        RenderLivingBase<T> instance,
        T entitylivingbaseIn,
        float lightBrightness,
        float partialTickTime
    ) {
        int color = ((LivingEntityColorAccess) instance).actinium$getColorMultiplier(entitylivingbaseIn, lightBrightness, partialTickTime);
        float a = (color >> 24 & 255) / 255.0F;
        float r = (color >> 16 & 255) / 255.0F;
        float g = (color >> 8 & 255) / 255.0F;
        float b = (color & 255) / 255.0F;
        CapturedRenderingState.INSTANCE.setCurrentEntityColor(r, g, b, a);
        ShaderRegressionDebug.logEntityColor("setBrightness-color-multiplier", entitylivingbaseIn, r, g, b, a);
        return color;
    }

    @Inject(
        method = "doRender(Lnet/minecraft/entity/EntityLivingBase;DDDFF)V",
        at = @At("RETURN"),
        require = 0
    )
    private void actinium$resetEntityColorAtRenderEnd(
        T entity,
        double x,
        double y,
        double z,
        float entityYaw,
        float partialTicks,
        CallbackInfo ci
    ) {
        PreparedModelAnimation.clearPrepared();
        CapturedRenderingState.INSTANCE.setCurrentEntityColor(0.0F, 0.0F, 0.0F, 0.0F);
        ShaderRegressionDebug.logEntityColor("render-end-reset", entity, 0.0F, 0.0F, 0.0F, 0.0F);
    }

    @Inject(
        method = "renderLayers(Lnet/minecraft/entity/EntityLivingBase;FFFFFFF)V",
        at = @At("RETURN"),
        require = 0
    )
    private void actinium$resetItemIdAfterLayers(
        T entitylivingbaseIn,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        float scaleIn,
        CallbackInfo ci
    ) {
        ItemIdManager.resetItemId();
    }
}
