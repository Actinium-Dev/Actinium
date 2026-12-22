package net.coderbot.iris.shaderpack;

import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderPropertiesTest {
    @TempDir
    Path tempDir;

    @BeforeAll
    static void initializeLaunchEnvironment() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
    }

    @Test
    void acceptsSparseStorageBindingsInTheShaderPackRange() throws IOException {
        var properties = parse("""
            bufferObject.-1=32
            bufferObject.0=32
            bufferObject.7=32
            bufferObject.8=32
            bufferObject.9=32
            bufferObject.12=32
            bufferObject.13=32
            """);
        assertEquals(Set.of(0, 7, 8, 9, 12), properties.getBufferObjects().keySet());
    }

    @Test
    void parsesOnlyCompleteStorageDeclarations() throws IOException {
        var buffers = parse("""
            bufferObject.0=20 data/seed.bin
            bufferObject.1=4 true 0.5 0.25
            bufferObject.2=16
            bufferObject.3=16 true
            bufferObject.4=16 true 1 1 extra
            bufferObject.5=16 true NaN 1
            bufferObject.6=16 true 1 0
            bufferObject.7=16 data/seed.bin extra
            bufferObject.8=2147483648 data/seed.bin
            bufferObject.9=0 data/disabled.bin
            bufferObject.10=16 true Infinity 1
            """).getBufferObjects();
        assertEquals(Set.of(0, 1, 2), buffers.keySet());
        assertEquals("data/seed.bin", buffers.get(0).initializerPath());
        assertFalse(buffers.get(0).relative());
        assertTrue(buffers.get(1).relative());
        assertEquals(0.25f, buffers.get(1).scaleY());
    }

    @Test
    void acceptsLegacyFalseDeclarationsAsFilelessFixedBuffers() throws IOException {
        var buffers = parse("""
            bufferObject.0=24 false
            bufferObject.1=48 false 0.5 0.25
            """).getBufferObjects();
        assertEquals(Set.of(0, 1), buffers.keySet());
        assertFalse(buffers.get(0).relative());
        assertFalse(buffers.get(1).relative());
        assertNull(buffers.get(0).initializerPath());
        assertNull(buffers.get(1).initializerPath());
        assertEquals(24, buffers.get(0).size());
        assertEquals(48, buffers.get(1).size());
    }

    @Test
    void parsesExplicitBufferFlipsAndProfiles() throws IOException {
        ShaderProperties properties = parse("""
            flip.composite.colortex1=false
            flip.composite.colortex8=true
            profile.low=SHADOWS_OFF !BLOOM
            profile2.compat=LEGACY_LIGHTING
            """);

        assertFalse(properties.getExplicitFlips().get("composite").getBoolean("colortex1"));
        assertTrue(properties.getExplicitFlips().get("composite").getBoolean("colortex8"));
        assertEquals(List.of("SHADOWS_OFF", "!BLOOM"), properties.getProfiles().get("low"));
        assertEquals(List.of("LEGACY_LIGHTING"), properties.getProfiles2().get("compat"));
    }

    @Test
    void subScreenColumnCountsDistinguishZeroFromMissing() throws IOException {
        ShaderProperties properties = parse("screen.inventory.columns=0\n");
        var counts = properties.getSubScreenColumnCount();

        assertTrue(counts.containsKey("inventory"));
        assertEquals(0, counts.getInt("inventory"));
        assertFalse(counts.containsKey("missing"));
    }

    @Test
    void preprocessorSelectsTheActivePropertyBranch() throws IOException {
        ShaderProperties properties = parse("""
            #ifdef ACTINIUM_TEST
            flip.composite.colortex2=true
            #else
            flip.composite.colortex2=false
            #endif
            """, List.of(new StringPair("ACTINIUM_TEST", "1")));

        assertTrue(properties.getExplicitFlips().get("composite").getBoolean("colortex2"));
    }

    @Test
    void parsesNumericBooleans() throws IOException {
        ShaderProperties properties = parse("""
            oldLighting=1
            sky=0
            flip.composite.colortex1=1
            flip.composite.colortex2=0
            """);

        assertTrue(properties.getOldLighting().orElse(false));
        assertFalse(properties.getSky().orElse(true));
        assertTrue(properties.getExplicitFlips().get("composite").getBoolean("colortex1"));
        assertFalse(properties.getExplicitFlips().get("composite").getBoolean("colortex2"));
    }

    private ShaderProperties parse(String source) throws IOException {
        return parse(source, List.of());
    }

    private ShaderProperties parse(String source, Iterable<StringPair> environmentDefines) throws IOException {
        Path entry = tempDir.resolve("entry.glsl");
        Files.writeString(entry, "void main() {}\n");
        IncludeGraph graph = new IncludeGraph(
            tempDir,
            com.google.common.collect.ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/entry.glsl"))
        );
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
        return new ShaderProperties(source, options, environmentDefines, () -> true);
    }
}
