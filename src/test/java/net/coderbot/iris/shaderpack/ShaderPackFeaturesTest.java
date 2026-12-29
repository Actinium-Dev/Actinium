package net.coderbot.iris.shaderpack;

import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.SamplerToStorageImageRewriter;
import net.coderbot.iris.shaderpack.materialmap.BlockEntry;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderPackFeaturesTest {
    @TempDir
    Path shaders;

    @BeforeAll
    static void initializeGame() {
        if (Launch.blackboard == null) Launch.blackboard = new HashMap<>();
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @AfterEach
    void clearImageBindings() {
        RwImageStoreExtractor.setActiveCustomImages(Map.of());
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of());
    }

    @Test
    void propertiesSeeCapabilitiesWhileProgramsAndIdMapsSeeUsableOptionalFeatures() throws IOException {
        String condition = """
            #if defined(PACK_ENV) && defined(COLOR_SPACE_SRGB) && defined(IRIS_FEATURE_FADE_VARIABLE) && !defined(IRIS_FEATURE_ENTITY_TRANSLUCENT) && !defined(IRIS_FEATURE_TEXTURE_FILTERING) && !defined(IRIS_FEATURE_CUSTOM_IMAGES)
            """;
        writeBranches(condition);
        var available = Set.of(FeatureFlags.ENTITY_TRANSLUCENT, FeatureFlags.FADE_VARIABLE, FeatureFlags.TEXTURE_FILTERING);
        var pack = load("""
            #if defined(PACK_ENV) && defined(IRIS_FEATURE_ENTITY_TRANSLUCENT) && defined(IRIS_FEATURE_TEXTURE_FILTERING) && !defined(IRIS_FEATURE_CUSTOM_IMAGES)
            iris.features.required=ENTITY_TRANSLUCENT
            iris.features.optional=FADE_VARIABLE CUSTOM_IMAGES
            supportsColorCorrection=true
            #endif
            """, available);
        assertEquals(Set.of(FeatureFlags.ENTITY_TRANSLUCENT, FeatureFlags.FADE_VARIABLE), pack.getActiveFeatures());
        assertBranch(pack, InternalTextureFormat.RGBA16F, "minecraft:stone");

        var disabled = load("supportsColorCorrection=true\n", available);
        assertBranch(disabled, InternalTextureFormat.RGBA8, "minecraft:dirt");
    }

    @Test
    void legacyTessellationSpellingTracksTheOptionalDeclaration() throws IOException {
        writeBranches("#if defined(IRIS_FEATURE_TESSELATION_SHADERS) && defined(IRIS_FEATURE_TESSELLATION_SHADERS)\n");
        String properties = "iris.features.optional=TESSELATION_SHADERS\n";
        assertBranch(load(properties, Set.of(FeatureFlags.TESSELLATION_SHADERS)), InternalTextureFormat.RGBA16F, "minecraft:stone");
        assertBranch(load(properties, Set.of()), InternalTextureFormat.RGBA8, "minecraft:dirt");
    }

    @Test
    void guardedResourcesFollowTheDeviceAtPackLoad() throws IOException {
        String properties = """
            iris.features.optional=SSBO CUSTOM_IMAGES
            #ifdef IRIS_FEATURE_SSBO
            bufferObject.1=64
            #endif
            #ifdef IRIS_FEATURE_CUSTOM_IMAGES
            image.accumulator=history rgba rgba8 unsigned_byte false false 2 2
            #endif
            """;
        var buffers = load(properties, Set.of(FeatureFlags.SSBO));
        assertEquals(Set.of(1), buffers.getBufferObjects().keySet());
        assertTrue(buffers.getCustomImages().isEmpty());
        var images = load(properties, Set.of(FeatureFlags.CUSTOM_IMAGES));
        assertTrue(images.getBufferObjects().isEmpty());
        assertEquals("history", images.getCustomImages().get("accumulator").samplerName());
    }

    @ParameterizedTest
    @CsvSource({
        "SSBO,bufferObject.1=64",
        "CUSTOM_IMAGES,image.accumulator=history rgba rgba8 unsigned_byte false false 2 2"
    })
    void resourcesNeedBothADeclarationAndDeviceSupport(FeatureFlags feature, String directive) throws IOException {
        String optional = "iris.features.optional=" + feature + "\n" + directive;
        String required = "iris.features.required=" + feature + "\n" + directive;
        assertThrows(ShaderCompileException.class, () -> load(directive, Set.of(feature)));
        assertThrows(ShaderCompileException.class, () -> load(optional, Set.of()));
        assertThrows(ShaderCompileException.class, () -> load(required, Set.of()));
        assertTrue(load(required, Set.of(feature)).hasFeature(feature));
    }

    @Test
    void unavailableRequirementsIdentifyTheFileAndUnknownExtensionsKeepTheirNames() throws IOException {
        var failure = assertThrows(ShaderCompileException.class, () -> load("iris.features.required=COMPUTE_SHADERS", Set.of()));
        var diagnostic = ShaderLoadFailure.of("example", failure);
        assertEquals("shaders.properties", diagnostic.file());
        assertEquals(failure.getLog(), diagnostic.reason().getUnformattedText());
        var legacy = load("iris.features.required=Future_Water LEGACY_SKY", Set.of());
        assertEquals(List.of("Future_Water", "LEGACY_SKY"), legacy.getMissingFeatures());
        assertTrue(legacy.getActiveFeatures().isEmpty());
    }

    private ShaderPack load(String properties, Set<FeatureFlags> available) throws IOException {
        Files.writeString(shaders.resolve("shaders.properties"), properties);
        return new ShaderPack(shaders, Map.of(), List.of(new StringPair("PACK_ENV", "1")), available::contains);
    }

    private void writeBranches(String condition) throws IOException {
        Files.writeString(shaders.resolve("composite.vsh"), "#version 150\nvoid main() { gl_Position = vec4(0); }\n");
        Files.writeString(shaders.resolve("composite.fsh"), "#version 150\n" + condition + """
            const int colortex0Format = RGBA16F;
            #else
            const int colortex0Format = RGBA8;
            #endif
            void main() {}
            """);
        Files.writeString(shaders.resolve("block.properties"), condition + """
            block.1=minecraft:stone
            #else
            block.1=minecraft:dirt
            #endif
            """);
    }

    private static void assertBranch(ShaderPack pack, InternalTextureFormat expectedFormat, String block) {
        var directives = pack.getProgramSetForFolder(null).getPackDirectives().getRenderTargetDirectives();
        assertEquals(expectedFormat, directives.getRenderTargetSettings().get(0).getInternalFormat());
        assertEquals(Map.of(1, List.of(BlockEntry.parse(block))), pack.getIdMap().getBlockProperties());
    }
}
