package net.coderbot.iris.shaderpack;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.gl.texture.TextureDefinition;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shaderpack.texture.CustomTextureData;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class ShaderPropertiesTest {
    @TempDir
    Path tempDir;

    @BeforeAll
    static void initializeLaunchEnvironment() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
    }

    @ParameterizedTest
    @CsvSource({"'',false", "skipAllRendering=false,false", "skipAllRendering=0,false",
        "skipAllRendering=true,true", "skipAllRendering=1,true"})
    void skipAllRenderingOnlySuppressesMainViewOpaqueTerrainAndVisibleEntities(String source, boolean skip) throws IOException {
        var targets = PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS;
        var pack = new PackDirectives(targets, parse(source));
        var dimension = new PackDirectives(targets, pack);
        assertEquals(skip, pack.skipAllRendering());
        assertEquals(skip, dimension.skipAllRendering());
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(pipeline.skipAllRendering()).thenReturn(dimension.skipAllRendering());
        for (BlockRenderLayer layer : BlockRenderLayer.values()) {
            var phase = WorldRenderingPhase.forTerrainLayer(layer);
            assertEquals(skip && layer != BlockRenderLayer.TRANSLUCENT, phase.shouldSkip(pipeline, false), layer.name());
            assertFalse(phase.shouldSkip(pipeline, true), layer.name());
            assertFalse(phase.shouldSkip(null, false), layer.name());
        }
        assertEquals(skip, WorldRenderingPhase.ENTITIES.shouldSkip(pipeline, false));
        assertFalse(WorldRenderingPhase.ENTITIES.shouldSkip(pipeline, true));
        for (var phase : List.of(WorldRenderingPhase.BLOCK_ENTITIES, WorldRenderingPhase.HAND_SOLID,
                WorldRenderingPhase.HAND_TRANSLUCENT, WorldRenderingPhase.SKY, WorldRenderingPhase.RAIN_SNOW,
                WorldRenderingPhase.PARTICLES, WorldRenderingPhase.OUTLINE)) {
            assertFalse(phase.shouldSkip(pipeline, false), phase.name());
        }
    }

    @Test
    void keepsEndFlashShadowsWhenRestrictingRenderTargets() throws IOException {
        var targets = PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS;
        assertFalse(new PackDirectives(targets, parse("")).isEndFlashShadows());
        var enabled = new PackDirectives(targets, parse("endFlashShadows=true"));
        assertTrue(new PackDirectives(targets, enabled).isEndFlashShadows());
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
            bufferObject.8=9223372036854775808 data/seed.bin
            bufferObject.9=0 data/disabled.bin
            bufferObject.10=16 true Infinity 1
            bufferObject.11=-1
            """).getBufferObjects();
        assertEquals(Set.of(0, 1, 2), buffers.keySet());
        assertEquals("data/seed.bin", buffers.get(0).initializerPath());
        assertFalse(buffers.get(0).relative());
        assertTrue(buffers.get(1).relative());
        assertEquals(0.25f, buffers.get(1).scaleY());
    }

    @Test
    void preservesWideStorageDeclarationsBeforeTheDeviceLimitIsKnown() throws IOException {
        var buffers = parse("""
            bufferObject.0=2147483648 data/seed.bin
            bufferObject.1=4294967296 true 0.5 0.5
            bufferObject.2=9223372036854775807
            """).getBufferObjects();
        assertEquals(1L << 31, buffers.get(0).size());
        assertEquals("data/seed.bin", buffers.get(0).initializerPath());
        assertEquals(1L << 32, buffers.get(1).size());
        assertTrue(buffers.get(1).relative());
        assertEquals(Long.MAX_VALUE, buffers.get(2).size());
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
    void preservesFeatureNamesThatMatchShaderOptions() throws IOException {
        try (var zip = FileSystems.newFileSystem(tempDir.resolve("pack.zip"), Map.of("create", "true"))) {
            Path shaders = Files.createDirectory(zip.getPath("/shaders"));
            Files.writeString(shaders.resolve("final.fsh"), """
                #version 430 core
                #ifndef SSBO
                #define SSBO
                #endif
                void main() {}
                """);
            Path propertiesFile = shaders.resolve("shaders.properties");
            Files.writeString(propertiesFile, """
                iris.features.required=UNUSED_FEATURE
                #if SSBO
                iris.features.required=CUSTOM_IMAGES \\
                    SSBO COMPUTE_SHADERS
                iris.features.optional: SSBO
                flip.composite.colortex2=SSBO
                #endif
                """);
            IncludeGraph graph = new IncludeGraph(shaders, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/final.fsh")));
            ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
            ShaderProperties properties = new ShaderProperties(Files.readString(propertiesFile), options, List.of(), () -> true);

            assertEquals(List.of("CUSTOM_IMAGES", "SSBO", "COMPUTE_SHADERS"), properties.getRequiredFeatureFlags());
            assertEquals(List.of("SSBO"), properties.getOptionalFeatureFlags());
            assertTrue(properties.getExplicitFlips().get("composite").getBoolean("colortex2"));
        }
    }

    @Test
    void expandsFeatureAliases() throws IOException {
        ShaderProperties properties = parse("""
            #define PACK_STORAGE SSBO
            #define PACK_TESSELLATION TESSELLATION_SHADERS
            iris.features.required=PACK_STORAGE PACK_TESSELLATION
            iris.features.optional=PACK_STORAGE
            """);

        assertEquals(List.of("SSBO", "TESSELLATION_SHADERS"), properties.getRequiredFeatureFlags());
        assertEquals(List.of("SSBO"), properties.getOptionalFeatureFlags());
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

    @ParameterizedTest
    @CsvSource({
        "customTexture.probe, TEXTURE_2D R11F_G11F_B10F 3 2 RGB UNSIGNED_INT_10F_11F_11F_REV, 24",
        "texture.composite.probe, TEXTURE_RECTANGLE RGB9_E5 2 3 RGB UNSIGNED_INT_5_9_9_9_REV, 24",
        "customTexture.probe, TEXTURE_1D RGB16F 3 RGB HALF_FLOAT, 18",
        "customTexture.probe, TEXTURE_3D RGB16F 3 2 2 RGB HALF_FLOAT, 72",
    })
    void loadsRawTexturesAndRejectsTruncatedFiles(String key, String spec, int byteCount) throws IOException {
        var properties = parse(key + "=/probe.dat " + spec);
        String sampler = key.startsWith("customTexture.") ? "probe" : properties.getCustomTexturePatching().values().iterator().next();
        var raw = Assertions.assertInstanceOf(TextureDefinition.RawDefinition.class, properties.getIrisCustomTextures().get(sampler));
        Path file = tempDir.resolve("probe.dat");

        Files.write(file, new byte[byteCount - 1]);
        IOException error = Assertions.assertThrows(IOException.class, () -> ShaderPack.readRawTexture(tempDir, raw));
        assertTrue(error.getMessage().contains("need " + byteCount), error.getMessage());

        for (int length : new int[] {byteCount, byteCount + 1}) {
            byte[] content = new byte[length];
            content[length - 1] = 1;
            Files.write(file, content);
            var data = Assertions.assertInstanceOf(CustomTextureData.RawData.class, ShaderPack.readRawTexture(tempDir, raw));
            assertArrayEquals(content, data.getContent());
        }
    }

    @ParameterizedTest
    @CsvSource({
        "3 2 0 RGB HALF_FLOAT, invalid dimensions",
        "2147483647 2147483647 2147483647 RGB HALF_FLOAT, exceeds the supported byte count",
        "3 2 1 RGBA UNSIGNED_INT_5_9_9_9_REV, requires RGB",
    })
    void rejectsInvalidRawTextureLayoutsBeforeReadingTheFile(String layout, String message) throws IOException {
        var properties = parse("customTexture.probe=probe.dat TEXTURE_3D RGB16F " + layout);
        var raw = Assertions.assertInstanceOf(TextureDefinition.RawDefinition.class, properties.getIrisCustomTextures().get("probe"));
        IOException error = Assertions.assertThrows(IOException.class, () -> ShaderPack.readRawTexture(tempDir, raw));
        assertTrue(error.getMessage().contains(message), error.getMessage());
    }

    private ShaderProperties parse(String source) throws IOException {
        return parse(source, List.of());
    }

    private ShaderProperties parse(String source, Iterable<StringPair> environmentDefines) throws IOException {
        Path entry = tempDir.resolve("entry.glsl");
        Files.writeString(entry, "void main() {}\n");
        IncludeGraph graph = new IncludeGraph(
            tempDir,
            ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/entry.glsl"))
        );
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
        return new ShaderProperties(source, options, environmentDefines, () -> true);
    }
}
