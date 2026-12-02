package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.compat.gibbed.ActiniumModelRenderer;
import com.dhj.actinium.mixinterface.features.iris.ModelPartAccess;
import com.dhj.actinium.mixinterface.features.iris.ModelRenderState;
import com.dhj.actinium.render.model.ModelPartRenderer;
import com.gtnewhorizons.angelica.mixins.interfaces.IModelRenderer;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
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

    /**
     * @author Actinium contributors
     * @reason Submit hierarchical poses without updating the fixed-function matrix stack per part.
     */
    @Overwrite
    public void render(float scale) {
        actinium$renderer.render(scale);
    }

    /**
     * @author Actinium contributors
     * @reason Preserve the single-part transform while using the explicit-pose submission path.
     */
    @Overwrite
    public void renderWithRotation(float scale) {
        actinium$renderer.renderWithRotation(scale);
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
