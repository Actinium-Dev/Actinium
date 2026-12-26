package com.dhj.actinium.compat.lumenized;

import com.dhj.actinium.api.render.terrain.TerrainProjection;
import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.FixedFunctionWorldRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockRenderLayer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Queries the terrain passes that the current world renderer would submit for the bloom layer. */
public final class BloomTerrain {
    private BloomTerrain() {}

    /** Only the dedicated layer from getBloomLayer() can skip drawing. Translucent also runs mod callbacks. */
    public static boolean isEmpty(BlockRenderLayer layer) {
        if (layer == null || layer == BlockRenderLayer.TRANSLUCENT || layer == BlockRenderLayer.SOLID
                || layer == BlockRenderLayer.CUTOUT || layer == BlockRenderLayer.CUTOUT_MIPPED
                || RenderWorldRecursionGuard.outerPassId() == 0 || TerrainProjection.current() != null
                || ReplayCapture.needsImmediateTerrain()) {
            return false;
        }

        var client = Minecraft.getMinecraft();
        if (client == null || client.world == null || client.gameSettings == null || client.gameSettings.anaglyph
                || !(client.renderGlobal instanceof SimpleWorldRenderer.Provider<?> provider)
                || !(provider.celeritas$getWorldRenderer() instanceof ActiniumWorldRenderer renderer)
                || !renderer.isRenderingWorld(client.world) || renderer.getLastViewport() == null
                || renderer.isPortalCamera()) {
            return false;
        }

        var manager = renderer.getRenderSectionManager();
        if (manager == null || manager.isInShadowPass() || manager.needsTerrainPreparation()
                || ShaderProviderHolder.isActive() || RENDER_BACKEND.isSDLGPU()
                || !RENDER_BACKEND.hasContextOnThread() || RenderSystem.isGLES()
                || TranslucencyLayers.INSTANCE.redirectsMainBind()) {
            return false;
        }
        if (Iris.enabled) {
            var pipelines = Iris.getPipelineManagerNullable();
            if (pipelines == null || !(pipelines.getPipelineNullable() instanceof FixedFunctionWorldRenderingPipeline)) {
                return false;
            }
        }
        return passesEmpty(layer, manager.getRenderPassConfiguration(), manager.getRenderLists());
    }

    static boolean passesEmpty(BlockRenderLayer layer, RenderPassConfiguration<?> configuration, SortedRenderLists lists) {
        // The shared sentinel precedes the first visibility result. A published empty view has its own lists.
        if (layer == null || configuration == null || lists == null || lists == SortedRenderLists.empty()) return false;
        var passes = configuration.vanillaRenderStages().get(layer);
        if (passes == null || passes.isEmpty()) return false;
        for (var pass : passes) {
            if (pass == null || lists.hasPass(pass)) return false;
        }
        return true;
    }
}
