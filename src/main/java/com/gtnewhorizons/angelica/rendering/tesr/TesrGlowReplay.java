package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

/** Tracks immediate draws during the block-entity layer and replays renderers that contributed glow depth. */
public final class TesrGlowReplay {
    private static final ObjectArrayList<Entry> entries = new ObjectArrayList<>();
    private static boolean collecting;
    private static boolean trackingRenderer;

    private TesrGlowReplay() {}

    public static void renderLayer(Runnable draw) {
        if (!DepthEcho.armed()) {
            draw.run();
            return;
        }
        try {
            collecting = true;
            try {
                draw.run();
            } finally {
                collecting = false;
            }
            if (entries.isEmpty() || !TranslucencyLayers.INSTANCE.beginGlowReplay()) return;
            try {
                final var entriesSize = entries.size();
                final Object[] entriesArray = entries.elements();
                for (int i = 0; i < entriesSize; i++) {
                    final Entry entry = (Entry) entriesArray[i];
                    entry.replay();
                }
            } finally {
                TranslucencyLayers.INSTANCE.endGlowReplay();
            }
        } finally {
            entries.clear();
        }
    }

    static void track(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile, double x, double y, double z,
                      float partialTicks, int destroyStage, float alpha) {
        if (!collecting || !DepthEcho.armed()) {
            TileEntityRenderCalls.renderBatched(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
            return;
        }
        if (GlowReplayExclusions.excludes(tile, renderer)) {
            DepthEcho.beginImmediate();
            try {
                TileEntityRenderCalls.renderBatched(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
            } finally {
                DepthEcho.endImmediate();
            }
            return;
        }
        if (trackingRenderer) {
            TileEntityRenderCalls.renderBatched(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
            return;
        }

        final TesrGlowReplayState state = TesrGlowReplayState.capture();
        trackingRenderer = true;
        DepthEcho.beginTracking();
        boolean hit;
        try {
            TileEntityRenderCalls.renderBatched(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
        } finally {
            hit = DepthEcho.endTracking();
            trackingRenderer = false;
        }
        if (hit) entries.add(new Entry(renderer, tile, x, y, z, partialTicks, destroyStage, alpha, state));
    }

    /** A renderer can invoke another dispatcher during replay. Keep its batching statistics untouched. */
    static boolean renderNested(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                                double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        if (!DepthEcho.replaying()) return false;
        if (!GlowReplayExclusions.excludes(tile, renderer)) {
            TileEntityRenderCalls.renderDirect(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
        }
        return true;
    }

    /** Submits geometry that has already been assembled, without scheduling another renderer invocation. */
    public static void drawImmediate(Runnable draw) {
        if (!DepthEcho.armed()) {
            draw.run();
            return;
        }
        DepthEcho.beginImmediate();
        try {
            draw.run();
        } finally {
            DepthEcho.endImmediate();
        }
    }

    public static void drawFast(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                                double x, double y, double z, float partialTicks, int destroyStage,
                                float alpha, BufferBuilder buffer) {
        drawFast(renderer, tile, x, y, z, partialTicks, destroyStage, alpha, buffer, false);
    }

    static void drawFastWithProvider(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                                     double x, double y, double z, float partialTicks, int destroyStage,
                                     float alpha, BufferBuilder buffer) {
        drawFast(renderer, tile, x, y, z, partialTicks, destroyStage, alpha, buffer, true);
    }

    private static void drawFast(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
                                 double x, double y, double z, float partialTicks, int destroyStage,
                                 float alpha, BufferBuilder buffer, boolean useProvider) {
        final boolean immediate = DepthEcho.armed();
        if (immediate) DepthEcho.beginImmediate();
        try {
            if (!useProvider || !TesrProviderDispatch.tryRender(renderer, tile, x, y, z)) {
                renderer.renderTileEntityFast(tile, x, y, z, partialTicks, destroyStage, alpha, buffer);
            }
        } finally {
            if (immediate) DepthEcho.endImmediate();
        }
    }

    private record Entry(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile, double x, double y, double z,
                         float partialTicks, int destroyStage, float alpha, TesrGlowReplayState state) implements Runnable {
        void replay() {
            if (tile.isInvalid()) return;
            state.run(this);
        }

        @Override
        public void run() {
            TileEntityRenderCalls.renderDirect(renderer, tile, x, y, z, partialTicks, destroyStage, alpha);
            PendingTesrDraws.flush();
        }
    }
}
