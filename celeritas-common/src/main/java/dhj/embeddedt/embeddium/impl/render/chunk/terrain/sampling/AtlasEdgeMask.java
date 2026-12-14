package dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling;

import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Stores which sides of mip-aligned atlas cells border another sprite. */
public final class AtlasEdgeMask extends GlObject {
    public static final int BORDER_LEFT = 1;
    public static final int BORDER_RIGHT = 2;
    public static final int BORDER_TOP = 4;
    public static final int BORDER_BOTTOM = 8;
    public static final int FALLBACK = 16;

    private static final int NO_OWNER = -1;

    private final int atlasWidth;
    private final int atlasHeight;
    private final int mipLevels;
    private final int cellsX;
    private final int cellsY;
    private byte[] pendingData;

    private AtlasEdgeMask(int atlasWidth, int atlasHeight, int mipLevels, int cellsX, int cellsY, byte[] data) {
        this.atlasWidth = atlasWidth;
        this.atlasHeight = atlasHeight;
        this.mipLevels = mipLevels;
        this.cellsX = cellsX;
        this.cellsY = cellsY;
        this.pendingData = data;
        this.setHandle(GLStateManager.glGenTextures());
    }

    /** @param spriteRects x, y, width and height for each sprite, in atlas texels */
    public static @Nullable AtlasEdgeMask create(int atlasWidth, int atlasHeight, int mipLevels, int[] spriteRects) {
        if (mipLevels < 0 || atlasWidth <= 0 || atlasHeight <= 0) {
            return null;
        }

        int shift = cellShift(mipLevels);
        int cellMask = (1 << shift) - 1;
        int cellsX = (atlasWidth + cellMask) >> shift;
        int cellsY = (atlasHeight + cellMask) >> shift;
        return new AtlasEdgeMask(atlasWidth, atlasHeight, mipLevels, cellsX, cellsY,
                computeCellFlags(cellsX, cellsY, shift, spriteRects));
    }

    private static int cellShift(int mipLevels) {
        // Without mipmaps, use 4x4 cells to avoid a mask as large as the atlas.
        return mipLevels == 0 ? 2 : mipLevels;
    }

    static byte[] computeCellFlags(int cellsX, int cellsY, int mipLevels, int[] spriteRects) {
        int cellMask = (1 << mipLevels) - 1;
        int[] owners = new int[cellsX * cellsY];
        boolean[] fallback = new boolean[cellsX * cellsY];
        Arrays.fill(owners, NO_OWNER);

        for (int sprite = 0; sprite < spriteRects.length / 4; sprite++) {
            int x = spriteRects[sprite * 4];
            int y = spriteRects[sprite * 4 + 1];
            int width = spriteRects[sprite * 4 + 2];
            int height = spriteRects[sprite * 4 + 3];
            if (width <= 0 || height <= 0) {
                continue;
            }

            boolean aligned = (x & cellMask) == 0 && (y & cellMask) == 0;
            boolean partialX = ((x + width) & cellMask) != 0;
            boolean partialY = ((y + height) & cellMask) != 0;
            int cx0 = Math.max(0, x >> mipLevels);
            int cy0 = Math.max(0, y >> mipLevels);
            int cx1 = Math.min(cellsX, (x + width + cellMask) >> mipLevels);
            int cy1 = Math.min(cellsY, (y + height + cellMask) >> mipLevels);

            for (int cy = cy0; cy < cy1; cy++) {
                for (int cx = cx0; cx < cx1; cx++) {
                    int cell = cy * cellsX + cx;
                    if (owners[cell] == NO_OWNER) {
                        owners[cell] = sprite;
                    } else {
                        fallback[cell] = true;
                    }
                    if (!aligned || (partialX && cx == cx1 - 1) || (partialY && cy == cy1 - 1)) {
                        fallback[cell] = true;
                    }
                }
            }
        }

        byte[] data = new byte[cellsX * cellsY];
        for (int cy = 0; cy < cellsY; cy++) {
            for (int cx = 0; cx < cellsX; cx++) {
                int cell = cy * cellsX + cx;
                if (owners[cell] == NO_OWNER || fallback[cell]) {
                    data[cell] = FALLBACK;
                    continue;
                }

                int flags = 0;
                if (!continuesSprite(owners, fallback, cellsX, cellsY, cell, cx - 1, cy)) {
                    flags |= BORDER_LEFT;
                }
                if (!continuesSprite(owners, fallback, cellsX, cellsY, cell, cx + 1, cy)) {
                    flags |= BORDER_RIGHT;
                }
                if (!continuesSprite(owners, fallback, cellsX, cellsY, cell, cx, cy - 1)) {
                    flags |= BORDER_TOP;
                }
                if (!continuesSprite(owners, fallback, cellsX, cellsY, cell, cx, cy + 1)) {
                    flags |= BORDER_BOTTOM;
                }
                data[cell] = (byte) flags;
            }
        }
        return data;
    }

    private static boolean continuesSprite(int[] owners, boolean[] fallback, int cellsX, int cellsY,
                                           int cell, int nx, int ny) {
        if (nx < 0 || ny < 0 || nx >= cellsX || ny >= cellsY) {
            return false;
        }
        int neighbor = ny * cellsX + nx;
        return owners[neighbor] == owners[cell] && !fallback[neighbor];
    }

    /** Uploads the mask once while this texture is bound on the active unit. */
    public void upload() {
        byte[] data = this.pendingData;
        if (data == null) {
            return;
        }

        NativeBuffer buffer = new NativeBuffer(data.length);
        try {
            ByteBuffer pixels = buffer.getDirectBuffer();
            pixels.put(data);
            pixels.position(0);

            PixelStoreState previous = GLStateManager.getPixelUnpackState();
            PixelStoreState upload = new PixelStoreState(1, 0, 0, 0, previous.imageHeight(), previous.skipImages(),
                    previous.swapBytes(), previous.lsbFirst());
            GLStateManager.forcePixelUnpackState(upload);
            try {
                GLStateManager.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GLStateManager.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GLStateManager.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
                GLStateManager.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8UI, this.cellsX, this.cellsY, 0,
                        GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels);
            } finally {
                GLStateManager.restorePixelUnpackState(upload);
            }
            this.pendingData = null;
        } finally {
            buffer.free();
        }
    }

    public int atlasWidth() {
        return this.atlasWidth;
    }

    public int atlasHeight() {
        return this.atlasHeight;
    }

    public int mipLevels() {
        return this.mipLevels;
    }

    public int cellSize() {
        return 1 << cellShift(this.mipLevels);
    }

    public int cellsX() {
        return this.cellsX;
    }

    public int cellsY() {
        return this.cellsY;
    }

    @Override
    protected void destroyInternal() {
        GLStateManager.glDeleteTextures(this.handle());
    }
}
