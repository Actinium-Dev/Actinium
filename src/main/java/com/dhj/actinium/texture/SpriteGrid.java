package com.dhj.actinium.texture;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Collection;

/**
 * Finds atlas sprites by pixel using fixed-size cells.
 *
 * <p>Atlas gutters make sprite rectangles cross quadtree split lines frequently. A grid keeps each lookup local to
 * the few sprites that overlap the queried 16x16 cell.</p>
 */
public final class SpriteGrid {
    private static final int CELL_SHIFT = 4;
    private static final int CELL_SIZE = 1 << CELL_SHIFT;

    private final int width;
    private final int height;
    private final int stride;
    private final int[] cellStart;
    private final TextureAtlasSprite[] sprites;

    public SpriteGrid(int width, int height, Collection<TextureAtlasSprite> atlas) {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("Atlas dimensions must be non-negative");
        }

        this.width = width;
        this.height = height;
        this.stride = (width + CELL_SIZE - 1) >> CELL_SHIFT;
        final int rows = (height + CELL_SIZE - 1) >> CELL_SHIFT;
        this.cellStart = new int[stride * rows + 1];

        for (TextureAtlasSprite sprite : atlas) {
            visit(sprite, null);
        }

        int total = 0;
        for (int i = 0; i < cellStart.length; i++) {
            total += cellStart[i];
            cellStart[i] = total;
        }

        this.sprites = new TextureAtlasSprite[total];
        for (TextureAtlasSprite sprite : atlas) {
            visit(sprite, this.sprites);
        }
    }

    private void visit(TextureAtlasSprite sprite, TextureAtlasSprite[] output) {
        final int originX = sprite.getOriginX();
        final int originY = sprite.getOriginY();
        final int maxX = Math.min(originX + sprite.getIconWidth(), this.width);
        final int maxY = Math.min(originY + sprite.getIconHeight(), this.height);
        final int minX = Math.max(originX, 0);
        final int minY = Math.max(originY, 0);

        if (minX >= maxX || minY >= maxY) {
            return;
        }

        final int x0 = minX >> CELL_SHIFT;
        final int y0 = minY >> CELL_SHIFT;
        final int x1 = (maxX - 1) >> CELL_SHIFT;
        final int y1 = (maxY - 1) >> CELL_SHIFT;

        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                final int cell = y * this.stride + x;
                if (output == null) {
                    this.cellStart[cell]++;
                } else {
                    output[--this.cellStart[cell]] = sprite;
                }
            }
        }
    }

    public TextureAtlasSprite find(int x, int y) {
        if (x < 0 || y < 0 || x >= this.width || y >= this.height || this.stride == 0) {
            return null;
        }

        final int cell = (y >> CELL_SHIFT) * this.stride + (x >> CELL_SHIFT);
        for (int i = this.cellStart[cell], end = this.cellStart[cell + 1]; i < end; i++) {
            final TextureAtlasSprite sprite = this.sprites[i];
            final int dx = x - sprite.getOriginX();
            final int dy = y - sprite.getOriginY();
            if (dx >= 0 && dy >= 0 && dx < sprite.getIconWidth() && dy < sprite.getIconHeight()) {
                return sprite;
            }
        }
        return null;
    }
}
