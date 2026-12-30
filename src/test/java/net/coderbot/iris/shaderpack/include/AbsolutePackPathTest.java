package net.coderbot.iris.shaderpack.include;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AbsolutePackPathTest {
    @Test
    void resolvesRelativeSegmentsWithoutEscapingThePackRoot() {
        var world = AbsolutePackPath.fromAbsolutePath("/world0/program");
        var target = AbsolutePackPath.fromAbsolutePath("/lib/sky.glsl");
        assertEquals(target, world.resolve("../../../../lib//./sky.glsl"));
        assertEquals(target, world.resolve("/lib/./clouds/../sky.glsl"));
        assertEquals("/", world.resolve("../..//").getPathString());
        assertEquals("/world0/program/.hidden/00..glsl", world.resolve(".hidden/00..glsl").getPathString());
        assertThrows(IllegalArgumentException.class, () -> AbsolutePackPath.fromAbsolutePath("relative.glsl"));
    }
}
