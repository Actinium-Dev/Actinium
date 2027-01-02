package net.coderbot.iris.texture;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationMetadataSection;

/** Advances base and PBR animation counters without uploading intermediate frames. */
public final class SpriteAnimationDryRun {
    private SpriteAnimationDryRun() {
    }

    public static void advance(TextureAtlasSprite sprite, long ticks) {
        final AnimationMetadataSection metadata = sprite.animationMetadata;
        if (metadata == null || sprite.framesTextureData == null || ticks == 0) {
            return;
        }

        final boolean implicitFrames = metadata.getFrameCount() == 0;
        final int frameCount = implicitFrames ? sprite.framesTextureData.size() : metadata.getFrameCount();
        if (frameCount == 0) {
            return;
        }

        int frame = sprite.frameCounter;
        long remaining = ticks + sprite.tickCounter;
        long cycle = 0;
        while (true) {
            final int duration = Math.max(1, implicitFrames ? metadata.getFrameTime() : metadata.getFrameTimeSingle(frame));
            if (remaining < duration) {
                break;
            }
            remaining -= duration;
            cycle += duration;
            frame = (frame + 1) % frameCount;
            if (frame == sprite.frameCounter) {
                // Short gaps only visit the crossed frames. Longer gaps skip whole cycles.
                remaining %= cycle;
            }
        }
        sprite.frameCounter = frame;
        sprite.tickCounter = (int) remaining;
    }
}
