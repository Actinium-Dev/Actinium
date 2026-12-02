package com.dhj.actinium.resourcepack.gui;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiScreenWorking;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

/** Selects loading textures from the destination dimension before the client replaces its world. */
public final class ResourcePackLoadingScreens {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/LoadingScreens");
    private static final String PREFIX = "optifine/gui/loading/background";
    private static final ResourceLocation CONFIGURATION = new ResourceLocation("optifine/gui/loading/loading.properties");
    private static ResourcePackReload.Handle<Map<Integer, LoadingBackground>> handle;
    private static int dimension;

    private ResourcePackLoadingScreens() {
    }

    public static void register() {
        handle = ResourcePackReload.register(new Module());
    }

    /** Records the main-thread packet's destination while its previous world may still be active. */
    public static void setDimension(int destination) {
        dimension = destination;
    }

    public static boolean drawForGui(GuiScreen gui) {
        if (!(gui instanceof GuiDownloadTerrain || gui instanceof GuiScreenWorking)) {
            return false;
        }
        LoadingBackground background = selected();
        if (background == null) {
            return false;
        }
        draw(background, gui.width, gui.height, Tessellator.getInstance());
        return true;
    }

    /** Replaces the progress renderer's completed dirt batch before it reaches the GPU. */
    public static boolean drawForProgress(Tessellator tessellator) {
        LoadingBackground background = selected();
        if (background == null) {
            return false;
        }
        var buffer = tessellator.getBuffer();
        buffer.finishDrawing();
        buffer.reset();
        var size = new ScaledResolution(Minecraft.getMinecraft());
        draw(background, size.getScaledWidth(), size.getScaledHeight(), tessellator);
        return true;
    }

    @Nullable
    private static LoadingBackground selected() {
        Map<Integer, LoadingBackground> screens = handle == null ? null : handle.get();
        return screens == null ? null : screens.get(dimension);
    }

    private static void draw(LoadingBackground background, int width, int height, Tessellator tessellator) {
        GLStateManager.pushState(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
        try {
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.enableTexture2D();
            GlStateManager.color(1, 1, 1, 1);
            Minecraft.getMinecraft().getTextureManager().bindTexture(background.texture());
            background.write(tessellator.getBuffer(), width, height);
            tessellator.draw();
        } finally {
            GLStateManager.popState();
        }
    }

    static final class Module implements ResourcePackReload.Module<Map<Integer, LoadingBackground>, Map<Integer, LoadingBackground>> {
        @Override
        public String option() {
            return "extendedTextures";
        }

        @Override
        public Map<Integer, LoadingBackground> prepare(ResourcePackIndex index) {
            Properties properties = new Properties();
            if (index.exists(CONFIGURATION)) {
                try {
                    properties = index.readProperties(CONFIGURATION);
                } catch (IOException | IllegalArgumentException ex) {
                    LOGGER.warn("Invalid loading screen configuration in {}", index.packName(CONFIGURATION), ex);
                }
            }
            Map<Integer, LoadingBackground> screens = new HashMap<>();
            for (ResourceLocation path : index.find(id -> id.getNamespace().equals("minecraft")
                    && id.getPath().startsWith(PREFIX) && id.getPath().endsWith(".png"))) {
                try {
                    String text = path.getPath().substring(PREFIX.length(), path.getPath().length() - 4);
                    int dimension = Integer.parseInt(text);
                    screens.putIfAbsent(dimension, LoadingBackground.parse(path, dimension, properties, LOGGER));
                } catch (IllegalArgumentException ex) {
                    LOGGER.warn("Invalid loading screen texture {} in {}", path, index.packName(path), ex);
                }
            }
            return Map.copyOf(screens);
        }

        @Override
        public Map<Integer, LoadingBackground> finish(Map<Integer, LoadingBackground> prepared, ResourcePackIndex index, TextureMap atlas) {
            return prepared;
        }
    }
}
