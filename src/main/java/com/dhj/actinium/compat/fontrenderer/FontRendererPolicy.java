package com.dhj.actinium.compat.fontrenderer;

/**
 * Separates renderer-owned text semantics from the independent batcher startup switch.
 *
 * @param disableBatcher whether the startup switch disables batching
 * @param dragonCoreLoaded whether DragonCore can own renderers in its namespace
 * @param neoFontRenderLoaded whether NeoFontRender owns text semantics globally
 * @param emojicordLoaded whether Emojicord owns text semantics globally
 */
record FontRendererPolicy(boolean disableBatcher, boolean dragonCoreLoaded,
                          boolean neoFontRenderLoaded, boolean emojicordLoaded) {
    /** Identifies mods that replace text parsing on every renderer. */
    boolean hasGlobalNativeTextSemantics() {
        return neoFontRenderLoaded || emojicordLoaded;
    }

    /** Keeps mod-owned parsing and glyph advances together across drawing and layout. */
    boolean hasNativeTextSemantics(String rendererName, boolean extendsFontRenderer) {
        return hasGlobalNativeTextSemantics()
                || dragonCoreLoaded && extendsFontRenderer && rendererName.startsWith("eos.moe.dragoncore.");
    }

    /** Disables batching without assigning native text ownership to the startup switch. */
    boolean isBatcherDisabledFor(boolean nativeTextSemantics) {
        return disableBatcher || nativeTextSemantics;
    }

    /** Allows geometry batching only while global switches permit the original parser to draw. */
    boolean isNativeGeometryBatchingAllowed() {
        return !disableBatcher && !neoFontRenderLoaded && !emojicordLoaded;
    }
}
