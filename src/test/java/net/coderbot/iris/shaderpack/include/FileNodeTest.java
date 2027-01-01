package net.coderbot.iris.shaderpack.include;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileNodeTest {
    @Test
    void resolvesIndentedIncludesAndSkipsCommentedDirectives() {
        FileNode source = new FileNode(AbsolutePackPath.fromAbsolutePath("/world0/composite.fsh"),
            ImmutableList.of("   ", "// #include \"old.glsl\"", "\t #include \"../lib/shared.glsl\"  ",
                "   #include \"local.glsl\""));
        var paths = source.getIncludes();
        assertArrayEquals(new int[]{2, 3}, paths.keySet().toIntArray());
        assertEquals("/lib/shared.glsl", paths.get(2).getPathString());
        assertEquals("/world0/local.glsl", paths.get(3).getPathString());
    }

    @Test
    void includesRetainSourceOrderAndRemainImmutableAcrossLineTransforms() {
        FileNode source = new FileNode(AbsolutePackPath.fromAbsolutePath("/program.fsh"),
            ImmutableList.of("#include \"first.glsl\"", "original", "#include \"second.glsl\""));
        var includes = source.getIncludes();
        assertArrayEquals(new int[]{0, 2}, includes.keySet().toIntArray());
        assertEquals(AbsolutePackPath.fromAbsolutePath("/first.glsl"), includes.get(0));
        assertNull(includes.get(1));
        FileNode transformed = source.map((index, line) -> index == 1 ? "changed" : line);
        assertEquals(includes, transformed.getIncludes());
        assertEquals("changed", transformed.getLines().get(1));
        assertEquals("original", source.getLines().get(1));
        assertThrows(IllegalStateException.class, () -> source.map((index, line) -> "changed"));
        assertThrows(UnsupportedOperationException.class, includes::clear);
        assertThrows(UnsupportedOperationException.class,
            () -> includes.int2ObjectEntrySet().iterator().next().setValue(null));
    }
}
