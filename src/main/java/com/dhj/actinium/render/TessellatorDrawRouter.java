package com.dhj.actinium.render;

import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.render.world.DynamicMotion;
import com.dhj.actinium.resourcepack.entity.IndependentEmissiveDraw;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDrawBoundary;
import com.gtnewhorizons.angelica.rendering.tesr.FlattenedItemLighting;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowTesrDraws;
import net.minecraft.client.renderer.BufferBuilder;

/** A handled draw consumes the open builder and suppresses vanilla's upload. */
public final class TessellatorDrawRouter {

    private TessellatorDrawRouter() {
    }

    /**
     * @param view the same builder as the shared eight-int vertex view the batch reads
     * @return whether the draw was handled here; {@code false} means vanilla's own path has to run
     */
    public static boolean draw(BufferBuilder buffer, ITessellatorData view) {
        ParticleDrawBoundary.beforeDraw(buffer);
        PulsarBatchCompatibility.prepareVertices(buffer);
        if (ShadowTesrDraws.isForgeBatch(buffer) && !DisplayListManager.isRecording()) {
            return upload(buffer);
        }
        DynamicMotion.vertices(buffer, 0);
        if (IndependentEmissiveDraw.drawBuffer(buffer)) return true;
        if (DeferredDrawBatcher.capture(buffer)) {
            return true;
        }
        if (TessellatorManager.shouldInterceptBufferBuilderDraw()) {
            buffer.finishDrawing();
            TessellatorManager.interceptBufferBuilderDraw(buffer);
            return true;
        }
        if (VanillaBufferBuilderRenderer.shouldUseVanillaPositionDraw(buffer)) {
            if (buffer.getVertexCount() > 0) BatchStateGuard.beforeDraw();
            return false;
        }
        if (FlattenedItemLighting.bake(buffer) == FlattenedItemLighting.BakeResult.FIXED_FUNCTION) {
            BatchStateGuard.beforeDraw();
            GLSMLighting.disableLighting();
            try {
                buffer.finishDrawing();
                VanillaBufferBuilderRenderer.drawPrepared(buffer, "Tessellator");
            } finally {
                GLSMLighting.enableLighting();
            }
            return true;
        }
        if (ModelPartBatcher.isBatchingActive()) {
            ModelPartBatcher.drawTessellator(view, buffer.getVertexFormat());
            return true;
        }
        return upload(buffer);
    }

    private static boolean upload(BufferBuilder buffer) {
        if (buffer.getVertexCount() > 0) BatchStateGuard.beforeDraw();
        buffer.finishDrawing();
        VanillaBufferBuilderRenderer.drawPrepared(buffer, "Tessellator");
        return true;
    }
}
