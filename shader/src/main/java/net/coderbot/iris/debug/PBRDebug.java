package net.coderbot.iris.debug;

import com.gtnewhorizons.angelica.glsm.debug.PbrDiagnostics;
import java.util.Objects;
import net.coderbot.iris.texture.pbr.PBRAtlasTexture;
import net.coderbot.iris.texture.pbr.PBRType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;

/** Extracts PBR resource facts only when the installed DEBUG receiver accepts them. */
public final class PBRDebug {
    private static volatile PbrDiagnostics diagnostics;

    private PBRDebug() {}

    /** Installs the DEBUG implementation before resource loading begins. */
    public static void install(PbrDiagnostics receiver) { diagnostics = Objects.requireNonNull(receiver); }

    public static void spriteLoaded(PBRType type, ResourceLocation location, TextureAtlasSprite sprite) {
        PbrDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        AnimationMetadataSection metadata = sprite.animationMetadata;
        active.spriteLoaded(type.toString(), location.toString(), sprite.getIconWidth(), sprite.getIconHeight(),
            sprite.getFrameCount(), metadata == null ? -1 : metadata.getFrameCount());
    }

    public static void textureLoaded(PBRType type, ResourceLocation location) {
        PbrDiagnostics active = diagnostics;
        if (active != null && active.isEnabled()) active.textureLoaded(type.toString(), location.toString());
    }

    public static void spriteMissing(PBRType type, ResourceLocation location, Exception exception) {
        PbrDiagnostics active = diagnostics;
        if (active != null && active.isEnabled()) {
            active.spriteMissing(type.toString(), location.toString(), exception.getClass().getSimpleName());
        }
    }

    public static void spriteFailed(PBRType type, ResourceLocation location, Throwable exception) {
        PbrDiagnostics active = diagnostics;
        if (active != null && active.isEnabled()) active.spriteFailed(type.toString(), location.toString(), exception);
    }

    public static void atlasUploaded(PBRAtlasTexture atlas, int atlasWidth, int atlasHeight, int mipLevel,
                                     int spriteCount, int animatedSpriteCount) {
        PbrDiagnostics active = diagnostics;
        if (active != null && active.isEnabled()) {
            active.atlasUploaded(atlas.getType().toString(), atlas.getAtlasId().toString(),
                atlasWidth, atlasHeight, mipLevel, spriteCount, animatedSpriteCount);
        }
    }

    public static void atlasClosed(PBRAtlasTexture atlas) {
        PbrDiagnostics active = diagnostics;
        if (active != null && active.isEnabled()) active.atlasClosed(atlas.getType().toString(), atlas.getAtlasId().toString());
    }
}
