package net.coderbot.iris.texture;

/** Lets the main and PBR atlases apply the same visibility rule to animated sprites. */
public interface SpriteAnimationTicker {
    /**
     * Runs the sprite's animation update or defers a hidden tick when onlyVisible is enabled.
     *
     * @return true if the normal update ran, false if the sprite was hidden
     */
    boolean angelica$tickAnimation(boolean onlyVisible);

    /** Applies pending ticks without uploading pixels before another atlas reads the frame counters. */
    default void angelica$flushDryRunTicks() {
        // Tickers that advance their counters immediately have no pending work.
    }
}
