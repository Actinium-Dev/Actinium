package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.rendering.RenderFailures;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.List;

/** Gives each shadow FastTESR its own Forge batch while independent models use the shared tessellator. */
public final class ShadowFastTesr {
    private static final List<Frame> frames = new ArrayList<>();
    private static int dispatchDepth;
    private static int batchDepth;

    private ShadowFastTesr() {}

    /** Limits fast dispatch to ShadowRenderer's tile calls and their nested renderers. */
    public static void dispatch(TileEntityRendererDispatcher dispatcher, TileEntity tile,
                                double x, double y, double z, float partialTicks) {
        beginDispatch();
        try {
            dispatcher.render(tile, x, y, z, partialTicks);
        } finally {
            endDispatch();
        }
    }

    /** Opens the shadow dispatcher scope without allocating a callback. */
    public static void beginDispatch() {
        dispatchDepth++;
    }

    /** Closes the scope opened before the corresponding dispatcher call. */
    public static void endDispatch() {
        dispatchDepth--;
    }

    public static boolean active() {
        return dispatchDepth > 0;
    }

    /** Opens the tile's NBT-aware ID scope and reports whether it belongs to the shadow pass. */
    static boolean beginBlockEntity(TileEntity tile) {
        final CapturedRenderingState ids = CapturedRenderingState.INSTANCE;
        if (!active()) {
            ids.setCurrentBlockEntity(blockEntityId(tile));
            return false;
        }

        ShadowTesrDraws.flushPending();
        PendingTesrDraws.beforeTileEntity(tile);
        ids.pushCurrentBlockEntity();
        try {
            ids.setCurrentBlockEntity(blockEntityId(tile));
        } catch (Throwable t) {
            try {
                ids.popCurrentBlockEntity();
            } catch (Throwable cleanup) {
                RenderFailures.suppress(t, cleanup);
            }
            RenderFailures.rethrow(t);
        }
        return true;
    }

    /** Flushes or discards this tile before restoring its parent ID and propagating failures. */
    static void endBlockEntity(boolean shadow, Throwable failure) {
        final CapturedRenderingState ids = CapturedRenderingState.INSTANCE;
        if (!shadow) {
            try {
                ids.setCurrentBlockEntity(0);
            } catch (Throwable cleanup) {
                failure = RenderFailures.suppress(failure, cleanup);
            }
            RenderFailures.rethrow(failure);
            return;
        }
        if (failure == null) {
            try {
                ShadowTesrDraws.flushPending();
            } catch (Throwable thrown) {
                failure = thrown;
            }
        }
        if (failure != null) {
            try {
                ShadowTesrDraws.discardPending();
            } catch (Throwable cleanup) {
                failure = RenderFailures.suppress(failure, cleanup);
            }
        }
        try {
            ids.popCurrentBlockEntity();
        } catch (Throwable cleanup) {
            failure = RenderFailures.suppress(failure, cleanup);
        }
        RenderFailures.rethrow(failure);
    }

    /** Runs inside Forge's crash-report bracket after it has selected the fast renderer. */
    public static void render(TileEntityRendererDispatcher dispatcher, TileEntitySpecialRenderer<TileEntity> renderer,
                              TileEntity tile, double x, double y, double z, float partialTicks,
                              int destroyStage, float alpha) {
        if (batchDepth == frames.size()) frames.add(new Frame());
        final Frame frame = frames.get(batchDepth++);
        final Tessellator parentBuffer = dispatcher.batchBuffer;
        final boolean parentDrawing = dispatcher.drawingBatch;
        final BufferBuilder buffer = frame.tessellator.getBuffer();
        final int blockEntityId = CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity();
        final Class<?> parentRenderable = TesrAttribution.currentRenderable;
        Throwable failure = null;
        boolean captured = false;
        boolean scoped = false;
        try {
            frame.state.capture();
            captured = true;
            dispatcher.batchBuffer = frame.tessellator;
            dispatcher.drawingBatch = false;
            buffer.setTranslation(0, 0, 0);
            dispatcher.preDrawBatch();
            TesrBatchRenderer.INSTANCE.beginScope();
            scoped = true;
            TesrAttribution.currentRenderable = tile.getClass();
            TesrGlowReplay.drawFastWithProvider(renderer, tile, x, y, z, partialTicks, destroyStage, alpha, buffer);
            ShadowTesrDraws.flushPending();
            if (buffer.getVertexCount() > 0) {
                frame.state.restoreForAtlas();
                CapturedRenderingState.INSTANCE.setCurrentBlockEntity(blockEntityId);
                buffer.setTranslation(0, 0, 0);
                ShadowTesrDraws.drawForgeBatch(buffer, dispatcher);
            }
        } catch (Throwable t) {
            failure = t;
            try {
                ShadowTesrDraws.discardPending();
            } catch (Throwable cleanup) {
                failure = RenderFailures.suppress(failure, cleanup);
            }
        } finally {
            try {
                ((BufferBuilderExtension) buffer).actinium$discard();
                buffer.setTranslation(0, 0, 0);
            } catch (Throwable cleanup) {
                failure = RenderFailures.suppress(failure, cleanup);
            }
            dispatcher.batchBuffer = parentBuffer;
            dispatcher.drawingBatch = parentDrawing;
            TesrAttribution.currentRenderable = parentRenderable;
            if (scoped) TesrBatchRenderer.INSTANCE.endScope();
            try {
                if (captured) frame.state.restore();
            } catch (Throwable cleanup) {
                failure = RenderFailures.suppress(failure, cleanup);
            } finally {
                batchDepth--;
            }
        }
        RenderFailures.rethrow(failure);
    }

    /** Releases the buffers retained for the previous world's maximum nesting depth. */
    public static void clear() {
        frames.clear();
    }

    private static int blockEntityId(TileEntity tile) {
        if (tile == null) return 0;
        final Block block = tile.getBlockType();
        if (block == null) return 0;
        final int metadata = tile.getBlockMetadata();
        final BlockRenderingSettings settings = BlockRenderingSettings.INSTANCE;
        final int nbtId = settings.resolveBlockNbtId(block, metadata, tile);
        if (nbtId != -1) return Math.max(0, nbtId);
        final Reference2ObjectMap<Block, Int2IntMap> matches = settings.getBlockMetaMatches();
        final Int2IntMap ids = matches == null ? null : matches.get(block);
        return ids == null ? 0 : Math.max(0, ids.get(metadata));
    }

    private static final class Frame {
        private final Tessellator tessellator = new Tessellator(8192);
        private final ShadowFastTesrState state = new ShadowFastTesrState();
    }
}
