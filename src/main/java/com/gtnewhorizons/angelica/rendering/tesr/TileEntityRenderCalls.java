package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.debug.MinecraftRenderCaptures;
import com.dhj.actinium.render.world.DynamicMotion;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.dhj.actinium.mixinterface.features.iris.BeaconRendererAccess;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.mixins.interfaces.IBatchEligibility;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;

import java.util.List;

/** Calls tile renderers with primitive arguments inside their ID, batching and glow scopes. */
public final class TileEntityRenderCalls {
    private TileEntityRenderCalls() {}

    /** Keeps the beacon condition scoped to its actual beam draw. */
    public static void renderBeacon(BeaconRendererAccess renderer, double x, double y, double z, double partialTicks,
                                    double textureScale, List<TileEntityBeacon.BeamSegment> segments, double worldTime) {
        GbufferPrograms.setupSpecialRenderCondition(SpecialCondition.BEACON_BEAM);
        try {
            renderer.actinium$renderBeacon(x, y, z, partialTicks, textureScale, segments, worldTime);
        } finally {
            GbufferPrograms.teardownSpecialRenderCondition();
        }
    }

    /** Associates queued geometry and failures with the tile that submitted them. */
    public static void render(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                              double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        final boolean shadow = ShadowFastTesr.beginBlockEntity(tile);
        int motion = DynamicMotion.beginObject(tile);
        Throwable failure = null;
        try (CaptureScope ignored = MinecraftRenderCaptures.blockEntity(tile, renderer, "block_entity")) {
            TesrBrackets.renderTileEntity(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
        } catch (Throwable thrown) {
            failure = thrown;
        } finally {
            try {
                ShadowFastTesr.endBlockEntity(shadow, failure);
            } finally {
                DynamicMotion.endObject(motion);
                ModelPartBatcher.INSTANCE.invalidateModelSubmission();
            }
        }
    }

    /** Preserves the caller's fast buffer unless the shadow pass owns an independent batch. */
    public static void renderFast(TileEntityRendererDispatcher dispatcher, TileEntitySpecialRenderer<TileEntity> renderer,
                                  TileEntity tile, double x, double y, double z, float partialTicks,
                                  int destroyStage, float alpha, BufferBuilder buffer) {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        final boolean shadow = ShadowFastTesr.beginBlockEntity(tile);
        int motion = DynamicMotion.beginObject(tile);
        Throwable failure = null;
        try (CaptureScope ignored = MinecraftRenderCaptures.blockEntity(tile, renderer, "block_entity_fast")) {
            if (shadow) {
                ShadowFastTesr.render(dispatcher, renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
            } else {
                int first = motion == 0 ? 0 : buffer.getVertexCount();
                TesrGlowReplay.drawFast(renderer, tile, x, y, z, partialTicks, destroyStage, alpha, buffer);
                if (motion != 0) DynamicMotion.vertices(buffer, first);
            }
        } catch (Throwable thrown) {
            failure = thrown;
        } finally {
            try {
                ShadowFastTesr.endBlockEntity(shadow, failure);
            } finally {
                DynamicMotion.endObject(motion);
                ModelPartBatcher.INSTANCE.invalidateModelSubmission();
            }
        }
    }

    static void renderBatched(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                              double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        if (TesrProviderDispatch.tryRender(renderer, tile, x, y, z)) return;
        if (!AngelicaConfig.enableEntityBatching()) {
            renderer.render(tile, x, y, z, partialTicks, destroyStage, alpha);
            return;
        }

        final IBatchEligibility holder = (IBatchEligibility) renderer;
        final byte state = holder.angelica$batchState();
        BatchEligibility.begin(state, GLSMDraws.drawCalls);
        try {
            renderer.render(tile, x, y, z, partialTicks, destroyStage, alpha);
        } finally {
            final byte next = BatchEligibility.end(state, GLSMDraws.drawCalls);
            if (next != state) {
                holder.angelica$setBatchState(next);
                BatchEligibility.onStateChange(renderer, next);
            }
        }
    }

    static void renderDirect(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                             double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        TesrBatchRenderer.INSTANCE.beginScope();
        try (CaptureScope ignored = MinecraftRenderCaptures.blockEntity(tile, renderer, "block_entity_replay")) {
            if (!TesrProviderDispatch.tryRender(renderer, tile, x, y, z)) {
                renderer.render(tile, x, y, z, partialTicks, destroyStage, alpha);
            }
        } finally {
            TesrBatchRenderer.INSTANCE.endScope();
        }
    }
}
