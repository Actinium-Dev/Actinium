package com.dhj.actinium.resourcepack.entity;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

final class IndependentEmissive {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/EntityEmissive");
    private static final ResourceLocation CONFIG = new ResourceLocation("optifine/emissive.properties");

    record Draw(TextureManager manager, int baseId, ResourceLocation glow) {
        int glowId() {
            var texture = manager.getTexture(glow);
            if (texture == null) {
                texture = new SimpleTexture(glow);
                if (!manager.loadTexture(glow, texture)) return 0;
            }
            return texture == TextureUtil.MISSING_TEXTURE ? 0 : texture.getGlTextureId();
        }
    }

    private final ResourcePackIndex index;
    private final String ending;
    private final Map<ResourceLocation, Optional<ResourceLocation>> companions = new ConcurrentHashMap<>();
    private final Function<ResourceLocation, Optional<ResourceLocation>> lookup = this::findCompanion;

    private IndependentEmissive(ResourcePackIndex index, String suffix) {
        this.index = index;
        this.ending = suffix + ".png";
    }

    static IndependentEmissive load(ResourcePackIndex index) {
        if (!index.exists(CONFIG)) return new IndependentEmissive(index, "");
        String suffix;
        try {
            suffix = index.readProperties(CONFIG).getProperty("suffix.emissive", "").trim();
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn("Cannot read {} in {}", CONFIG, index.packName(CONFIG), e);
            return new IndependentEmissive(index, "");
        }
        if (!suffix.matches("[a-z0-9_.-]*")) {
            LOGGER.warn("Invalid suffix.emissive in {}", index.packName(CONFIG));
            return new IndependentEmissive(index, "");
        }
        return new IndependentEmissive(index, suffix);
    }

    ResourceLocation companion(ResourceLocation selected) {
        String path = selected.getPath();
        if (!path.endsWith(".png") || path.endsWith(ending)) return null;
        return companions.computeIfAbsent(selected, lookup).orElse(null);
    }

    private Optional<ResourceLocation> findCompanion(ResourceLocation base) {
        String path = base.getPath();
        var glow = new ResourceLocation(base.getNamespace(), path.substring(0, path.length() - 4) + ending);
        return index.exists(glow) ? Optional.of(glow) : Optional.empty();
    }

    Draw bound(TextureManager manager, ResourceLocation selected) {
        ResourceLocation glow = companion(selected);
        if (glow == null || manager.getTexture(selected) == TextureUtil.MISSING_TEXTURE) return null;
        DeferredTextureBinding.consumeNow();
        return new Draw(manager, GLSMTextures.getBoundTextureForServerState(0), glow);
    }
}
