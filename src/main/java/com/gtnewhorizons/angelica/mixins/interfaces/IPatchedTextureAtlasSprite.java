package com.gtnewhorizons.angelica.mixins.interfaces;

import net.coderbot.iris.texture.SpriteAnimationTicker;

/** Tracks which atlas sprites were sampled since the previous animation pass. */
public interface IPatchedTextureAtlasSprite extends SpriteAnimationTicker {
    /** Requests an animation update for a sampled sprite. */
    void angelica$markNeedsAnimationUpdate();

    /** Consumes the visibility mark and propagates it to the sprite's PBR maps. */
    boolean angelica$needsAnimationUpdate();

    /** Clears the mark without notifying PBR maps. */
    void angelica$unmarkNeedsAnimationUpdate();
}
