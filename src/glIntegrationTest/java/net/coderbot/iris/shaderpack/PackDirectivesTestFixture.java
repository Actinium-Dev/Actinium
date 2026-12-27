package net.coderbot.iris.shaderpack;

import it.unimi.dsi.fastutil.ints.IntSets;

public final class PackDirectivesTestFixture {
    private PackDirectivesTestFixture() {}

    public static PackDirectives createDefault() {
        return new PackDirectives(IntSets.EMPTY_SET, ShaderProperties.empty());
    }
}
