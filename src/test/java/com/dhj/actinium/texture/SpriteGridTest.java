package com.dhj.actinium.texture;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SpriteGridTest {
    private static final class Sprite extends TextureAtlasSprite {
        private Sprite(String name, int atlasSize, int x, int y, int width, int height) {
            super(name);
            setIconWidth(width);
            setIconHeight(height);
            initSprite(atlasSize, atlasSize, x, y, false);
        }
    }

    @Test
    void findsSpritesAcrossCellsAndLeavesGuttersEmpty() {
        TextureAtlasSprite first = new Sprite("first", 64, 4, 4, 16, 16);
        TextureAtlasSprite second = new Sprite("second", 64, 24, 4, 32, 16);
        TextureAtlasSprite third = new Sprite("third", 64, 4, 28, 16, 32);
        SpriteGrid grid = new SpriteGrid(64, 64, List.of(first, second, third));

        assertSame(first, grid.find(4, 4));
        assertSame(first, grid.find(19, 19));
        assertSame(second, grid.find(24, 4));
        assertSame(second, grid.find(55, 19));
        assertSame(third, grid.find(4, 28));
        assertSame(third, grid.find(19, 59));
        assertNull(grid.find(20, 4));
        assertNull(grid.find(63, 63));
        assertNull(grid.find(-1, 0));
        assertNull(grid.find(64, 0));
    }
}
