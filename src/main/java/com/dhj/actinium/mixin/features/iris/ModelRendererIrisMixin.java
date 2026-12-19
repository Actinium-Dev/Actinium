package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.compat.gibbed.ActiniumModelRenderer;
import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.mixinterface.features.iris.ModelPartAccess;
import com.dhj.actinium.mixinterface.features.iris.ModelRenderState;
import com.dhj.actinium.render.model.ModelPartRenderer;
import com.gtnewhorizons.angelica.mixins.interfaces.IModelRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ModelRenderer.class)
public abstract class ModelRendererIrisMixin implements IModelRenderer, ActiniumModelRenderer, ModelRenderState, ModelPartAccess {
    @Unique
    private final ModelPartRenderer actinium$renderer = ModelPartRenderer.create((ModelRenderer) (Object) this);

    @Override
    public ModelPartRenderer actinium$modelPartRenderer() {
        return actinium$renderer;
    }

    // ReplayMod's Blender exporter pairs HEAD/RETURN and samples the pose at each vanilla callList.
    @WrapMethod(method = "render(F)V")
    private void actinium$render(float scale, Operation<Void> original) {
        if (ReplayCapture.exportingBlend()) original.call(scale);
        else actinium$renderer.render(scale);
    }

    @WrapMethod(method = "renderWithRotation(F)V")
    private void actinium$renderWithRotation(float scale, Operation<Void> original) {
        if (ReplayCapture.exportingBlend()) original.call(scale);
        else actinium$renderer.renderWithRotation(scale);
    }

    @Override
    public boolean actinium$hasRenderedModel() {
        return actinium$renderer.hasRenderedModel();
    }

    @Override
    public void actinium$markRenderedModel() {
        actinium$renderer.markRenderedModel();
    }

    @Override
    public void angelica$resetDisplayList() {
        actinium$renderer.resetDisplayList();
    }

    @Override
    public void actinium$renderGibbedSingleModelPart(float scale) {
        actinium$renderer.renderGibbed(scale, true);
    }

    @Override
    public void actinium$renderGibbedModel(float scale) {
        actinium$renderer.renderGibbed(scale, false);
    }

    @Override
    @Accessor("compiled")
    public abstract boolean actinium$isVanillaCompiled();

    @Override
    @Accessor("displayList")
    public abstract int actinium$getVanillaDisplayList();

    @Override
    @Invoker("compileDisplayList")
    public abstract void actinium$compileVanillaDisplayList(float scale);
}
