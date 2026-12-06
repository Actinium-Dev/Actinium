package net.coderbot.iris.debug;

import net.coderbot.iris.texture.pbr.PBRAtlasTexture;
import net.coderbot.iris.texture.pbr.PBRType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Diagnostics for PBR resource loading and atlas lifecycle events.
 * The debug option is read for every event so the video settings screen takes
 * effect without requiring a client restart.
 */
public final class PBRDebug {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumPBR");

    private PBRDebug() {
    }

    public static void spriteLoaded(PBRType type, ResourceLocation location, TextureAtlasSprite sprite) {
        if (!enabled()) {
            return;
        }

        AnimationMetadataSection metadata = sprite.animationMetadata;
        LOGGER.info("pbr-sprite-loaded type={} location={} size={}x{} frames={} metadata={}",
            type, location, sprite.getIconWidth(), sprite.getIconHeight(), sprite.getFrameCount(),
            metadata == null ? "none" : metadata.getFrameCount());
    }

    public static void textureLoaded(PBRType type, ResourceLocation location) {
        if (!enabled()) {
            return;
        }

        LOGGER.info("pbr-texture-loaded type={} location={}", type, location);
    }

    public static void spriteMissing(PBRType type, ResourceLocation location, Exception exception) {
        if (!enabled()) {
            return;
        }

        LOGGER.debug("pbr-sprite-missing type={} location={} reason={}", type, location,
            exception.getClass().getSimpleName());
    }

    public static void spriteFailed(PBRType type, ResourceLocation location, Throwable exception) {
        if (!enabled()) {
            return;
        }

        LOGGER.warn("pbr-sprite-failed type={} location={}", type, location, exception);
    }

    public static void atlasUploaded(PBRAtlasTexture atlas, int atlasWidth, int atlasHeight, int mipLevel,
                                     int spriteCount, int animatedSpriteCount) {
        if (!enabled()) {
            return;
        }

        LOGGER.info("pbr-atlas-uploaded type={} id={} size={}x{} mipLevel={} sprites={} animatedSprites={}",
            atlas.getType(), atlas.getAtlasId(), atlasWidth, atlasHeight, mipLevel, spriteCount, animatedSpriteCount);
    }

    public static void atlasClosed(PBRAtlasTexture atlas) {
        if (!enabled()) {
            return;
        }

        LOGGER.info("pbr-atlas-closed type={} id={}", atlas.getType(), atlas.getAtlasId());
    }

    private static boolean enabled() {
        return IrisDebugOptions.pbrDebugEnabled();
    }

}
