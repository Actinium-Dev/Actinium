package net.coderbot.iris.shaderpack;

import it.unimi.dsi.fastutil.ints.IntArraySet;
import it.unimi.dsi.fastutil.ints.IntSets;

/**
 * Exposes package-private directive construction to render-target integration tests.
 */
public final class PackDirectivesFixtures {
    private PackDirectivesFixtures() {
    }

    /**
     * Declares colortex0 with its default format and scale.
     */
    public static PackDirectives colortex0() {
        return new PackDirectives(IntSets.singleton(0), ShaderProperties.empty());
    }

    public static PackDirectives colortex0And1() {
        return new PackDirectives(new IntArraySet(new int[]{0, 1}), ShaderProperties.empty());
    }
}
