package com.dhj.actinium.texture;

import net.coderbot.iris.texture.SpriteAnimationDryRun;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpriteAnimationDryRunTest {
    @ParameterizedTest(name = "frame times {0}")
    @ValueSource(strings = { "1", "3", "2 5 1", "0 4", "7 0 0 2", "-1 2 -1" })
    void resumesAtTheSamePositionAsVanilla(String times) {
        List<AnimationFrame> frames = new ArrayList<>();
        for (String time : times.split(" ")) {
            frames.add(new AnimationFrame(frames.size(), Integer.parseInt(time)));
        }
        for (int start = 0; start < 12; start++) {
            Sprite expected = new Sprite(frames, start);
            for (int ticks = 0; ticks < 30; ticks++) {
                Sprite hidden = new Sprite(frames, start);
                SpriteAnimationDryRun.advance(hidden, ticks);

                String position = ticks + " ticks after " + start;
                assertEquals(expected.frameCounter, hidden.frameCounter, position);
                assertEquals(expected.tickCounter, hidden.tickCounter, position);
                expected.updateAnimation();
            }
        }
    }

    @Test
    void skipsCyclesLongerThanAnInteger() {
        Sprite sprite = new Sprite(List.of(
            new AnimationFrame(0, Integer.MAX_VALUE), new AnimationFrame(1, Integer.MAX_VALUE)), 3);

        SpriteAnimationDryRun.advance(sprite, 5L * Integer.MAX_VALUE);

        assertEquals(1, sprite.frameCounter);
        assertEquals(3, sprite.tickCounter);
    }

    @Test
    void usesDefaultTimingForImplicitImageOrder() {
        Sprite sprite = new Sprite(List.of(), 0);
        sprite.framesTextureData.add(new int[0][]);
        sprite.framesTextureData.add(new int[0][]);

        SpriteAnimationDryRun.advance(sprite, 13);

        assertEquals(1, sprite.frameCounter);
        assertEquals(1, sprite.tickCounter);
    }

    @Test
    void ignoresSpritesWithoutAnimationMetadata() {
        Sprite sprite = new Sprite(List.of(), 0);
        sprite.animationMetadata = null;

        SpriteAnimationDryRun.advance(sprite, 9);

        assertEquals(0, sprite.frameCounter);
        assertEquals(0, sprite.tickCounter);
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(List<AnimationFrame> frames, int ticks) {
            super("minecraft:stone");
            animationMetadata = new AnimationMetadataSection(frames, 16, 16, 4, false);
            // Empty pixel data lets vanilla advance the counters without a GL context.
            for (int i = 0; i < ticks; i++) {
                updateAnimation();
            }
        }
    }
}
