package dhj.embeddedt.embeddium.impl.render.chunk.sprite;

public enum SpriteTransparencyLevel {
    OPAQUE,
    TRANSPARENT,
    TRANSLUCENT;

    /**
     * {@return whichever level has a higher ordinal, i.e. requires a better render pass}
     */
    public SpriteTransparencyLevel chooseNextLevel(SpriteTransparencyLevel level) {
        return level.ordinal() >= this.ordinal() ? level : this;
    }

    /** Classifies packed colors with alpha in the high byte. */
    public static SpriteTransparencyLevel of(int[] pixels) {
        boolean hasHole = false;
        for (int color : pixels) {
            int alpha = color >>> 24;
            if (alpha == 0) {
                hasHole = true;
            } else if (alpha < 255) {
                return TRANSLUCENT;
            }
        }
        return hasHole ? TRANSPARENT : OPAQUE;
    }

    public interface Holder {
        SpriteTransparencyLevel embeddium$getTransparencyLevel();

        static SpriteTransparencyLevel getTransparencyLevel(Object o) {
            return ((Holder)o).embeddium$getTransparencyLevel();
        }
    }
}
