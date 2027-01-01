package com.dhj.actinium.compat.sodium;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.text.TextComponentTranslation;

import java.io.IOException;

/** Performs Config flag actions against the active Minecraft 1.12.2 client. */
public final class ActiniumApplyActionsImpl implements ActiniumApplyActions {
    private final Minecraft client;

    /** Uses the supplied client to keep all side effects at the GUI integration boundary. */
    public ActiniumApplyActionsImpl(Minecraft client) {
        if (client == null) {
            throw new IllegalArgumentException("Minecraft client must not be null");
        }
        this.client = client;
    }

    @Override
    public void reloadRenderer(boolean terrainLayoutChanged) {
        if (Iris.enabled) {
            boolean sorting = ActiniumRuntime.options().performance.translucencyMode.sorts();
            boolean rebuildReplay = terrainLayoutChanged && !RenderSystem.supportsGraphicsStageStorageWrites();
            if (Iris.getCurrentPack().filter(pack -> rebuildReplay
                    || (IrisDebugOptions.defineIsIris() && pack.isTranslucencySorting() != sorting)).isPresent()) {
                try {
                    Iris.reload();
                } catch (IOException | RuntimeException e) {
                    Iris.logger.error("Failed to reload shaders after changing terrain options", e);
                }
            }
        }
        if (this.client.world != null) {
            this.client.renderGlobal.loadRenderers();
        }
    }

    @Override
    public void updateRenderer() {
        if (this.client.world != null) {
            this.client.renderGlobal.setDisplayListEntitiesDirty();
        }
    }

    @Override
    public void reloadAssets() {
        this.client.getTextureMapBlocks().setMipmapLevels(this.client.gameSettings.mipmapLevels);
        // Refreshing the atlas alone leaves the previous mipmap filter active.
        this.client.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        this.client.getTextureMapBlocks().setBlurMipmapDirect(false, this.client.gameSettings.mipmapLevels > 0);
        this.client.refreshResources();
    }

    @Override
    public void showRestartRequired() {
        if (this.client.ingameGUI != null) {
            this.client.ingameGUI.setOverlayMessage(new TextComponentTranslation("sodium.console.game_restart"), false);
        }
    }
}
