package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.mixinterface.features.iris.ModelRenderState;
import com.dhj.actinium.render.world.DynamicMotion;
import com.dhj.actinium.resourcepack.entity.IndependentEmissiveDraw;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.Tessellator;

/** Draws CEM parts with their animations, local textures and per-axis scale. */
public final class CemDraw {
    private CemDraw() {}

    public static boolean render(ModelRenderer model, float scale, boolean rotationOnly) {
        CemPart part = ResourcePackModels.part(model);
        if (part == null) {
            return false;
        }
        render(part, scale, rotationOnly);
        return true;
    }

    static void render(CemPart part, float scale, boolean rotationOnly) {
        ModelRenderer model = part.model;
        if (model.isHidden || !model.showModel) {
            return;
        }
        if (part.texture != null && CemRenderContext.eyes()) {
            return;
        }
        if (part.animation != null) {
            part.animation.run();
        }
        ((ModelRenderState) model).actinium$markRenderedModel();
        GLSMMatrices.glPushMatrix();
        try {
            transform(part, scale, rotationOnly);
            if (part.texture != null && ResourcePackEntities.allowsModelTexture()) {
                ResourcePackEntities.withTexture(part.texture, () -> geometry(model, scale));
            } else {
                geometry(model, scale);
            }
        } finally {
            GLSMMatrices.glPopMatrix();
        }
    }

    private static void transform(CemPart part, float scale, boolean rotationOnly) {
        ModelRenderer model = part.model;
        if (!rotationOnly) {
            GLSMMatrices.glTranslatef(model.offsetX, model.offsetY, model.offsetZ);
        }
        GLSMMatrices.glTranslatef(model.rotationPointX * scale, model.rotationPointY * scale, model.rotationPointZ * scale);
        if (rotationOnly) {
            rotate(model.rotateAngleY, 0, 1, 0);
            rotate(model.rotateAngleX, 1, 0, 0);
            rotate(model.rotateAngleZ, 0, 0, 1);
        } else {
            rotate(model.rotateAngleZ, 0, 0, 1);
            rotate(model.rotateAngleY, 0, 1, 0);
            rotate(model.rotateAngleX, 1, 0, 0);
        }
        GLSMMatrices.glScalef(part.scaleX, part.scaleY, part.scaleZ);
    }

    private static void rotate(float radians, float x, float y, float z) {
        if (radians != 0) {
            GLSMMatrices.glRotatef(radians * 180 / (float) Math.PI, x, y, z);
        }
    }

    private static void geometry(ModelRenderer model, float scale) {
        if (DynamicMotion.tracking()) DynamicMotion.model(model, scale, GLSMMatrices.getModelViewMatrix());
        if (!model.cubeList.isEmpty() && (IndependentEmissiveDraw.active() || !ModelPartBatcher.isBatchingActive()
                || !ModelPartBatcher.partDraw(model, scale, null))) {
            long before = GLSMDraws.drawCalls;
            try {
                for (ModelBox box : model.cubeList) {
                    box.render(Tessellator.getInstance().getBuffer(), scale);
                }
            } finally {
                BatchEligibility.onPartFallback(before, GLSMDraws.drawCalls);
            }
        }
        if (model.childModels != null) {
            for (ModelRenderer child : model.childModels) {
                child.render(scale);
            }
        }
    }
}
