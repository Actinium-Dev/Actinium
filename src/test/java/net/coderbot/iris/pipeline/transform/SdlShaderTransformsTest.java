package net.coderbot.iris.pipeline.transform;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.shaderpack.ShaderPackWorkarounds;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.IncludeProcessor;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class SdlShaderTransformsTest {
    @AfterEach
    void clearImageCandidates() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of());
    }

    @Test
    void onlyUnsampleableIntegerImagesRequireStorageReads() {
        var voxel = new ImageInformation("voxelImage", "voxelSampler", TextureType.TEXTURE_3D,
            PixelFormat.RED_INTEGER, InternalTextureFormat.R32UI, PixelType.UNSIGNED_INT, 8, 8, 8, true, false, 0, 0);
        var color = new ImageInformation("colorImage", "colorSampler", TextureType.TEXTURE_2D,
            PixelFormat.RGBA, InternalTextureFormat.RGBA8, PixelType.UNSIGNED_BYTE, 8, 8, 1, true, false, 0, 0);
        var images = List.of(voxel, color);
        String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform usampler3D voxelSampler;
            layout(rgba32f) uniform image2D resultImage;
            void main() { imageStore(resultImage, ivec2(0), vec4(texelFetch(voxelSampler, ivec3(0), 0))); }
            """;
        try (var capabilities = mockStatic(RenderSystem.class, CALLS_REAL_METHODS)) {
            capabilities.when(RenderSystem::getMaxShaderSourceVersion).thenReturn(460);
            capabilities.when(RenderSystem::supportsImageLoadStore).thenReturn(true);
            SamplerToStorageImageRewriter.setActiveCandidates(SamplerToStorageImageRewriter.buildCandidates(images));
            var sampled = TransformPatcher.patchCompute("voxel", source, TextureStage.SETUP, null);
            assertEquals(GLSLLexer.USAMPLER3D, parse(sampled).findType("voxelSampler"));

            capabilities.when(RenderSystem::supportsIntegerTextureSampling).thenReturn(false);
            SamplerToStorageImageRewriter.setActiveCandidates(SamplerToStorageImageRewriter.buildCandidates(images));
            assertEquals(Set.of(new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", 3, false)),
                SamplerToStorageImageRewriter.activeCandidates());
            var storage = TransformPatcher.patchCompute("voxel", source, TextureStage.SETUP, null);
            assertEquals(GLSLLexer.UIMAGE3D, parse(storage).findType("voxelImage"));
            capabilities.when(RenderSystem::supportsImageLoadStore).thenReturn(false);
            var noImages = TransformPatcher.patchCompute("voxel", source, TextureStage.SETUP, null);
            assertEquals(GLSLLexer.USAMPLER3D, parse(noImages).findType("voxelSampler"));
        } finally {
            TransformPatcher.clearCache();
        }
    }

    @Test
    void cachedGraphicsTransformsFollowIndependentBackendRequirements() {
        String vertex = "#version 460 core\nvoid main() { gl_Position = vec4(0.0); }";
        String fragment = """
            #version 460 core
            uniform sampler2D depthtex0;
            uniform sampler2D gdepthtex;
            layout(rgba32f) uniform image2D marks;
            out vec4 color;
            void main() {
                vec4 sum;
                sum += texture(depthtex0, vec2(0.0)) + texture(gdepthtex, vec2(1.0));
                color = sum;
                imageStore(marks, ivec2(gl_FragCoord.xy), vec4(1.0));
            }
            """;
        try (var capabilities = mockStatic(RenderSystem.class, CALLS_REAL_METHODS)) {
            capabilities.when(RenderSystem::getMaxShaderSourceVersion).thenReturn(460);
            capabilities.when(RenderSystem::supportsImageLoadStore).thenReturn(true);
            for (int flags = 0; flags < 8; flags++) {
                boolean deduplicate = (flags & 1) != 0;
                boolean initialize = (flags & 2) != 0;
                boolean graphicsWrites = (flags & 4) != 0;
                capabilities.when(RenderSystem::requiresSamplerAliasDedup).thenReturn(deduplicate);
                capabilities.when(RenderSystem::requiresLocalZeroInit).thenReturn(initialize);
                capabilities.when(RenderSystem::supportsGraphicsStageStorageWrites).thenReturn(graphicsWrites);

                var stages = TransformPatcher.patchComposite(vertex, null, fragment);
                assertSame(stages, TransformPatcher.patchComposite(vertex, null, fragment));
                var tree = ShaderParser.parseShader(stages.get(PatchShaderType.FRAGMENT)).full();
                assertEquals(!deduplicate, new Transformer(tree).hasVariable("gdepthtex"));
                assertEquals(initialize, declarator(tree, "sum").initializer() != null);
                assertEquals(graphicsWrites, calls(stages.get(PatchShaderType.FRAGMENT)).stream().anyMatch("imageStore"::equals));
                assertEquals(graphicsWrites ? null : RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH,
                    RwImageStoreExtractor.parseSentinel(stages.get(PatchShaderType.COMPUTE)));
            }
        } finally {
            TransformPatcher.clearCache();
        }
    }

    @Test
    void computeLocalsFollowTheBackendAcrossCacheHits() {
        String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(rgba32f) uniform image2D target;
            void main() { vec4 sum; imageStore(target, ivec2(0), sum); }
            """;
        try (var capabilities = mockStatic(RenderSystem.class, CALLS_REAL_METHODS)) {
            capabilities.when(RenderSystem::getMaxShaderSourceVersion).thenReturn(460);
            capabilities.when(RenderSystem::requiresLocalZeroInit).thenReturn(false);
            var plain = TransformPatcher.patchCompute("sum", source, TextureStage.SETUP, null);
            assertNull(declarator(ShaderParser.parseShader(plain).full(), "sum").initializer());
            capabilities.when(RenderSystem::requiresLocalZeroInit).thenReturn(true);
            var initialized = TransformPatcher.patchCompute("sum", source, TextureStage.SETUP, null);
            assertEquals("vec4(0)", declarator(ShaderParser.parseShader(initialized).full(), "sum").initializer().getText());
            capabilities.when(RenderSystem::requiresLocalZeroInit).thenReturn(false);
            assertSame(plain, TransformPatcher.patchCompute("sum", source, TextureStage.SETUP, null));
        } finally {
            TransformPatcher.clearCache();
        }
    }

    @ParameterizedTest
    @EnumSource(value = PatchShaderType.class, names = {"FRAGMENT", "COMPUTE"})
    void integerFetchUsesAStorageImageInGraphicsAndCompute(PatchShaderType stage) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", 3, false)));
        Transformer transformer = parse("""
            #version 460 core
            uniform usampler3D voxelSampler;
            layout(rgba32f) uniform image2D resultImage;
            void main() {
                uvec4 value = texelFetch(voxelSampler, ivec3(0), 0);
                imageStore(resultImage, ivec2(0), vec4(value));
            }
            """);
        SamplerToStorageImageRewriter.transformGrouped(Map.of(stage, transformer), null);

        assertEquals(0, transformer.findType("voxelSampler"));
        assertEquals(GLSLLexer.UIMAGE3D, transformer.findType("voxelImage"));
        String source = format(transformer);
        assertEquals(List.of("imageLoad"), calls(source).stream().filter(name -> name.equals("imageLoad") || name.equals("texelFetch")).toList());
        if (stage == PatchShaderType.COMPUTE) {
            assertCompiles(source.replace("#version 460 core", "#version 460 core\nlayout(local_size_x = 1) in;"), GL43.GL_COMPUTE_SHADER);
        }
    }

    @Test
    void filteredIntegerSamplingIsRejectedBeforeMutatingTheProgram() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", 3, false)));
        Transformer vertex = parse("uniform usampler3D voxelSampler; void main() { gl_Position = vec4(texture(voxelSampler, vec3(0.0))); }");
        Transformer fragment = parse("uniform usampler3D voxelSampler; out vec4 color; void main() { color = vec4(texelFetch(voxelSampler, ivec3(0), 0)); }");

        assertThrows(IllegalArgumentException.class, () -> SamplerToStorageImageRewriter.transformGrouped(
            Map.of(PatchShaderType.VERTEX, vertex, PatchShaderType.FRAGMENT, fragment), null));

        assertEquals(GLSLLexer.USAMPLER3D, vertex.findType("voxelSampler"));
        assertEquals(GLSLLexer.USAMPLER3D, fragment.findType("voxelSampler"));
        assertEquals(0, fragment.findType("voxelImage"));
    }

    @ParameterizedTest
    @CsvSource({"1,int,0", "2,ivec2,ivec2(0)", "3,ivec3,ivec3(0)"})
    void integerTextureSizeUsesTheMatchingImageDimension(int dimension, String sizeType, String coordinates) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", dimension, false)));
        String sizeValue = dimension == 1 ? "size" : "size.x";
        Transformer transformer = parse("#version 460 core\nlayout(local_size_x = 1) in;\n"
            + "uniform usampler" + dimension + "D voxelSampler;\n"
            + "layout(rgba32f) uniform image2D resultImage;\n"
            + "void main() { " + sizeType + " size = textureSize(voxelSampler, 0); "
            + "uvec4 value = texelFetch(voxelSampler, " + coordinates + ", 0) + uvec4(uint(" + sizeValue + ")); "
            + "imageStore(resultImage, ivec2(0), vec4(value)); }");

        SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.COMPUTE, transformer), null);

        String source = format(transformer);
        assertEquals(List.of("imageSize"), calls(source).stream().filter(name -> name.equals("imageSize") || name.equals("textureSize")).toList());
        assertEquals(0, transformer.findType("voxelSampler"));
        assertCompiles(source, GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "lod"})
    void nonzeroOrDynamicLodIsRejectedBeforeStorageImageConversion(String lod) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", 3, false)));
        for (String call : List.of("textureSize(voxelSampler, " + lod + ")", "texelFetch(voxelSampler, ivec3(0), " + lod + ")")) {
            Transformer transformer = parse("uniform usampler3D voxelSampler; uniform int lod; void main() { " + call + "; }");

            assertThrows(IllegalArgumentException.class, () -> SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.COMPUTE, transformer), null));

            assertEquals(GLSLLexer.USAMPLER3D, transformer.findType("voxelSampler"));
            assertEquals(0, transformer.findType("voxelImage"));
        }
    }

    @Test
    void existingWritableImageIsReusedForIntegerSamplerReads() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r32ui", 3, false)));
        Transformer transformer = parse("""
            #version 460 core
            layout(local_size_x = 1) in;
            uniform usampler3D voxelSampler;
            layout(r32ui) writeonly uniform uimage3D voxelImage;
            void main() {
                ivec3 size = textureSize(voxelSampler, 0);
                uvec4 value = texelFetch(voxelSampler, ivec3(0), 0);
                imageStore(voxelImage, size - 1, value);
            }
            """);

        SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.COMPUTE, transformer), null);

        assertEquals(0, transformer.findType("voxelSampler"));
        assertEquals(GLSLLexer.UIMAGE3D, transformer.findType("voxelImage"));
        assertCompiles(format(transformer), GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"texelFetchOffset(voxelSampler, ivec3(0), 0, ivec3(1))", "textureQueryLevels(voxelSampler)"})
    void unsupportedIntegerReadsAreRejectedBeforeRewriting(String read) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r16ui", 3, false)));
        Transformer stage = parse("uniform usampler3D voxelSampler; void main() { " + read + "; }");
        assertThrows(IllegalArgumentException.class, () -> SamplerToStorageImageRewriter.transformGrouped(
            Map.of(PatchShaderType.FRAGMENT, stage), null));
        assertEquals(GLSLLexer.USAMPLER3D, stage.findType("voxelSampler"));
    }

    @Test
    void sizeOnlyReadKeepsTheExplicitImageBinding() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r16ui", 3, false)));
        Transformer fragment = parse("""
            #version 460 core
            uniform usampler3D voxelSampler;
            layout(binding = 3) writeonly uniform uimage3D voxelImage;
            layout(location = 0) out vec4 color;
            void main() { color = vec4(vec3(textureSize(voxelSampler, (0))), 1.0); }
            """);
        SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.FRAGMENT, fragment), null);
        String raster = format(fragment);
        assertReadonlyVolume(raster);
        assertTrue(calls(raster).stream().anyMatch("imageSize"::equals));
        assertCompiles(raster, GL20.GL_FRAGMENT_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"voxelImage, outputImage", "outputImage, voxelImage"})
    void onlyTheSampledImageInAGroupedDeclarationBecomesReadable(String images) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r16ui", 3, false)));
        Transformer compute = parse("""
            #version 460 core
            layout(local_size_x = 1) in;
            uniform usampler3D voxelSampler;
            writeonly uniform uimage3D %s;
            void main() { imageStore(outputImage, ivec3(0), texelFetch(voxelSampler, ivec3(0), 0)); }
            """.formatted(images));
        SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.COMPUTE, compute), null);
        String source = format(compute);
        var tree = ShaderParser.parseShader(source).full();
        var input = GlslAstHelpers.enclosingOfType(declarator(tree, "voxelImage"), GLSLParser.Single_declarationContext.class);
        var output = GlslAstHelpers.enclosingOfType(declarator(tree, "outputImage"), GLSLParser.Single_declarationContext.class);
        assertEquals("r16ui", RwImageStoreExtractor.extractLayoutFormat(input.fully_specified_type()));
        assertNull(RwImageStoreExtractor.extractLayoutFormat(output.fully_specified_type()));
        assertCompiles(source, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void vertexExecutionSharesReadsAndWritesOfTheSameVolume() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxelSampler", "voxelImage", "r16ui", 3, false)));
        Transformer vertex = parse("""
            #version 460 core
            layout(location = 1) in vec3 position;
            uniform usampler3D voxelSampler;
            layout(binding = 3) writeonly uniform uimage3D voxelImage;
            void main() {
                uint sampleValue = texelFetch(voxelSampler, textureSize(voxelSampler, 0) - 1, 0).x;
                imageStore(voxelImage, ivec3(position), uvec4(sampleValue + 1u));
                gl_Position = vec4(position, float(sampleValue));
            }
            """);
        SamplerToStorageImageRewriter.transformGrouped(Map.of(PatchShaderType.VERTEX, vertex), null);
        EnumMap<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, format(vertex));
        ShaderTransformer.extractRwImageStores(stages, Patch.ATTRIBUTES, image -> true);

        String raster = stages.get(PatchShaderType.VERTEX);
        assertNull(stages.get(PatchShaderType.COMPUTE));
        assertEquals(List.of("imageLoad", "imageSize", "imageStore"), calls(raster).stream().filter(name -> name.startsWith("image")).toList());
        assertCompiles(raster, GL20.GL_VERTEX_SHADER);
    }

    private static void assertReadonlyVolume(String source) {
        Transformer stage = parse(source);
        assertEquals(0, stage.findType("voxelSampler"));
        assertEquals(GLSLLexer.UIMAGE3D, stage.findType("voxelImage"));
        stage.mutateTree(tree -> {
            final var declaration = GlslAstHelpers.enclosingOfType(declarator(tree, "voxelImage"), GLSLParser.Single_declarationContext.class);
            final var type = declaration.fully_specified_type();
            assertEquals("r16ui", RwImageStoreExtractor.extractLayoutFormat(type));
            final var qualifiers = type.type_qualifier().single_type_qualifier();
            assertTrue(qualifiers.stream().anyMatch(q -> q.storage_qualifier() != null && q.storage_qualifier().READONLY() != null));
            assertEquals(List.of("3"), GlslAstHelpers.collectAll(type, GLSLParser.Layout_qualifier_idContext.class).stream()
                .filter(id -> id.IDENTIFIER().getText().equals("binding")).map(id -> id.constant_expression().getText()).toList());
        });
    }

    @Test
    void localAccumulatorIsInitializedAndExplicitInitializersAndArraysArePreserved() {
        Transformer transformer = parse("""
            #version 460 core
            layout(local_size_x = 1) in;
            layout(rgba32f) uniform image2D target;
            void main() {
                vec4 sum, bias = vec4(2.0);
                float weights[2];
                weights[0] = 0.25;
                weights[1] = 0.75;
                for (int i = 0; i < 2; i++) sum += bias * weights[i];
                imageStore(target, ivec2(0), sum);
            }
            """);
        LocalZeroInitTransformer.transform(transformer);
        String source = format(transformer);
        GLSLParser.Translation_unitContext tree = ShaderParser.parseShader(source).full();

        assertEquals("vec4(0)", declarator(tree, "sum").initializer().getText());
        assertEquals("vec4(2.0)", declarator(tree, "bias").initializer().getText());
        assertNull(declarator(tree, "weights").initializer());
        assertNotNull(declarator(tree, "weights").array_specifier());
        assertCompiles(source, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void vertexReplayPreservesAtomicWritesAndCollectsDrawInputs() {
        String source = """
            #version 460 core
            layout(location = 3) in vec3 position;
            layout(r32ui) uniform uimage2D marks;
            void main() {
                imageAtomicAdd(marks, ivec2(position.xy), 1u);
                gl_Position = vec4(position, 1.0);
            }
            """;
        EnumMap<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, source);
        ShaderTransformer.extractRwImageStores(stages, Patch.ATTRIBUTES, image -> true);

        String replay = stages.get(PatchShaderType.COMPUTE);
        assertEquals(RwImageStoreExtractor.RwExtractMode.VERTEX_REPLAY, RwImageStoreExtractor.parseSentinel(replay));
        assertEquals(List.of("marks"), RwImageStoreExtractor.parseVertexReplayImages(replay));
        assertEquals(List.of(new RwImageStoreExtractor.VertexInput("position", "vec3", 3)), RwImageStoreExtractor.parseVertexReplayInputs(replay));
        assertFalse(calls(stages.get(PatchShaderType.VERTEX)).stream().anyMatch(name -> name.startsWith("imageAtomic")));
        assertTrue(calls(replay).stream().anyMatch(name -> name.equals("imageAtomicAdd")));
        assertCompiles(stages.get(PatchShaderType.VERTEX), GL20.GL_VERTEX_SHADER);
        assertCompiles(replay, GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @EnumSource(value = Patch.class, names = {"ATTRIBUTES", "CELERITAS_TERRAIN", "COMPOSITE", "DH_TERRAIN", "DH_GENERIC"})
    void tessellatedVertexStoresRunWithTheOriginalPatchInputs(Patch patch) {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, """
            #version 460 core
            layout(location = 0) in vec3 position;
            layout(r32i) uniform writeonly iimage2D marks;
            void main() {
                imageStore(marks, ivec2(gl_VertexID, 0), ivec4(int(position.x)));
                gl_Position = vec4(position, 1.0);
            }
            """);
        stages.put(PatchShaderType.TESS_EVAL, """
            #version 460 core
            layout(triangles) in;
            void main() { gl_Position = gl_in[0].gl_Position; }
            """);
        ShaderTransformer.extractRwImageStores(stages, patch, image -> true);
        assertTrue(calls(stages.get(PatchShaderType.VERTEX)).contains("imageStore"));
        assertNull(stages.get(PatchShaderType.COMPUTE));
    }

    @ParameterizedTest
    @EnumSource(value = PatchShaderType.class, names = {"VERTEX", "FRAGMENT"})
    void compositeImageWritesGetAnExecutableComputePrepass(PatchShaderType stage) {
        String input = stage == PatchShaderType.VERTEX ? "gl_VertexID" : "int(gl_FragCoord.x)";
        String output = stage == PatchShaderType.VERTEX ? "gl_Position = vec4(0.0);" : "";
        String source = "#version 460 core\nlayout(rgba32f) uniform image2D marks;\nvoid main() { imageStore(marks, ivec2(" + input + ", 0), vec4(1.0)); " + output + " }";
        EnumMap<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(stage, source);

        ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> true);

        String compute = stages.get(PatchShaderType.COMPUTE);
        assertNotNull(compute);
        assertEquals(stage == PatchShaderType.VERTEX ? RwImageStoreExtractor.RwExtractMode.COMPOSITE_VSH : RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH,
            RwImageStoreExtractor.parseSentinel(compute));
        assertTrue(calls(compute).stream().anyMatch(name -> name.equals("imageStore")));
        assertFalse(calls(stages.get(stage)).stream().anyMatch(name -> name.equals("imageStore")));
        assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void unformattedImageSizeRemainsAvailableDuringRasterization() {
        var replay = RwImageStoreExtractor.tryExtractVertexReplay("""
            #version 460 core
            writeonly uniform image2D result[1];
            void main() {
                ivec2 size = imageSize((result)[0]);
                imageStore(result[0], size - 1, vec4(1));
                gl_Position = vec4(size, 0, 1);
            }
            """);
        assertNotNull(replay);
        assertEquals(List.of("imageSize"), calls(replay.strippedSource()).stream().filter(name -> name.startsWith("image")).toList());
        assertCompiles(replay.strippedSource(), GL20.GL_VERTEX_SHADER);
        assertCompiles(replay.computeSource(), GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void compositeKeepsImageSubscriptsAndTheAtomicOperation() {
        String source = """
            #version 460 core
            layout(r32ui) uniform uimage2D history[1];
            layout(location = 0) out vec4 color;
            void main() {
                ivec2 pixel = imageSize((history)[0]) - 1;
                imageAtomicAdd((history[0]), ivec2(pixel.x++, 0), 1u << 1u);
                color = vec4(imageLoad((history[0]), pixel - ivec2(1, 0)));
            }
            """;
        var result = RwImageStoreExtractor.tryExtract(source, PatchShaderType.FRAGMENT, "composite");
        assertNotNull(result);
        assertEquals(Set.of("history"), result.writtenImages());
        assertEquals(Set.of("history"), result.atomicImages());
        assertEquals(List.of("imageSize", "imageLoad"), calls(result.strippedSource()).stream().filter(name -> name.startsWith("image")).toList());
        assertEquals(List.of("imageSize", "imageAtomicAdd", "imageLoad"), calls(result.computeSource()).stream()
            .filter(name -> name.startsWith("image")).toList());
        assertCompiles(result.strippedSource(), GL20.GL_FRAGMENT_SHADER);
        assertCompiles(result.computeSource(), GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void compositeReadsTheSignedImageUpdatedByItsComputePass() {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.FRAGMENT, """
            #version 460 core
            layout(r32i) uniform iimage2D history;
            layout(location = 0) out vec4 color;
            void main() {
                ivec2 pixel = ivec2(gl_FragCoord.xy);
                ivec4 previous = imageLoad(history, pixel);
                imageStore(history, pixel, previous + ivec4(1));
                color = vec4(previous);
            }
            """);
        ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> true);
        String raster = stages.get(PatchShaderType.FRAGMENT);
        String compute = stages.get(PatchShaderType.COMPUTE);
        assertEquals(List.of("imageLoad"), calls(raster).stream().filter(name -> name.startsWith("image")).toList());
        assertEquals(List.of("imageLoad", "imageStore"), calls(compute).stream().filter(name -> name.startsWith("image")).toList());
        assertCompiles(raster, GL20.GL_FRAGMENT_SHADER);
        assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void fragmentDiscardSkipsTheComputeImageWrite() {
        String fragment = """
            #version 460 core
            layout(rgba16f) writeonly uniform image2D marks;
            void main() {
                if (gl_FragCoord.x < 2.0) discard;
                imageStore(marks, ivec2(gl_FragCoord.xy), vec4(1.0));
            }
            """;
        var result = RwImageStoreExtractor.tryExtract(fragment, PatchShaderType.FRAGMENT, "composite");
        var raster = ShaderParser.parseShader(result.strippedSource()).full();
        var compute = ShaderParser.parseShader(result.computeSource()).full();
        var body = GlslAstHelpers.collectAll(compute, GLSLParser.Function_definitionContext.class).stream()
            .filter(function -> function.function_prototype().IDENTIFIER().getText().equals("_vg_body"))
            .findFirst().orElseThrow();
        var branch = GlslAstHelpers.collectAll(body, GLSLParser.Selection_statementContext.class).getFirst();
        assertNotNull(GlslAstHelpers.collectAll(branch, GLSLParser.Jump_statementContext.class).getFirst().RETURN());
        assertNotNull(GlslAstHelpers.collectAll(raster, GLSLParser.Jump_statementContext.class).getFirst().DISCARD());
        assertCompiles(result.computeSource(), GL43.GL_COMPUTE_SHADER);
        assertCompiles(result.strippedSource(), GL20.GL_FRAGMENT_SHADER);
    }

    @Test
    void namedFragmentOutputFeedsImageStoreInTheComputePrepass() {
        String fragment = """
            #version 460 core
            layout(location = 0) invariant out vec4 framebuffer1;
            layout(rgba16f) writeonly uniform image2D colorimg4;
            void shade(out vec4 color, float value) { color = vec4(value); }
            void main() {
                ivec2 pixel = ivec2(gl_FragCoord.xy);
                if (pixel.x > 0) shade(framebuffer1, 1.0);
                else framebuffer1 = vec4(0.0);
                imageStore(colorimg4, pixel, framebuffer1);
            }
            """;
        EnumMap<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(PatchShaderType.FRAGMENT, fragment);

        ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> true);

        String raster = stages.get(PatchShaderType.FRAGMENT);
        String compute = stages.get(PatchShaderType.COMPUTE);
        assertEquals(RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH, RwImageStoreExtractor.parseSentinel(compute));
        var computeTree = ShaderParser.parseShader(compute).full();
        var output = GlslAstHelpers.enclosingOfType(declarator(computeTree, "framebuffer1"), GLSLParser.Single_declarationContext.class);
        assertEquals("vec4", output.fully_specified_type().getText());
        assertTrue(GlslAstHelpers.collectAll(computeTree, GLSLParser.Parameter_declarationContext.class).stream()
            .anyMatch(parameter -> parameter.getText().equals("outvec4color")));
        var rasterOutput = GlslAstHelpers.enclosingOfType(declarator(ShaderParser.parseShader(raster).full(), "framebuffer1"), GLSLParser.Single_declarationContext.class);
        assertEquals("layout(location=0)invariantoutvec4", rasterOutput.fully_specified_type().getText());
        assertFalse(calls(raster).contains("imageStore"));
        assertTrue(calls(compute).contains("imageStore"));
        assertCompiles(raster, GL20.GL_FRAGMENT_SHADER);
        assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ITERATION_RP_087_ZIP", matches = ".+")
    void iterationRpDeferred15GeneratesACompilableComputePrepass() throws IOException {
        RenderSystem.initializeGlslCapabilityForTesting(460);
        try (var pack = FileSystems.newFileSystem(Path.of(System.getenv("ITERATION_RP_087_ZIP")))) {
            var vertex = AbsolutePackPath.fromAbsolutePath("/deferred15.vsh");
            var fragment = AbsolutePackPath.fromAbsolutePath("/deferred15.fsh");
            var graph = new IncludeGraph(pack.getPath("/shaders"), ImmutableList.of(vertex, fragment));
            assertTrue(graph.getFailures().isEmpty(), () -> graph.getFailures().toString());
            var includes = new IncludeProcessor(graph);
            var stages = new EnumMap<>(TransformPatcher.patchComposite(
                preprocessPackShader(includes, vertex), null, preprocessPackShader(includes, fragment)));

            ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, RwImageStoreExtractor::supportsAtomics);

            String compute = stages.get(PatchShaderType.COMPUTE);
            assertEquals(RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH, RwImageStoreExtractor.parseSentinel(compute));
            var expressions = GlslAstHelpers.collectAll(ShaderParser.parseShader(compute).full(), GLSLParser.Postfix_expressionContext.class);
            assertTrue(expressions.stream().anyMatch(expression -> "imageStore".equals(GlslAstHelpers.extractCallName(expression))
                && "colorimg4".equals(GlslAstHelpers.firstArgIdentifier(expression))));
            assertFalse(calls(stages.get(PatchShaderType.FRAGMENT)).contains("imageStore"));
            assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
            assertCompiles(stages.get(PatchShaderType.FRAGMENT), GL20.GL_FRAGMENT_SHADER);
        }
    }

    private static String preprocessPackShader(IncludeProcessor includes, AbsolutePackPath path) {
        String source = String.join("\n", includes.getIncludedFile(path)) + "\n";
        return JcppProcessor.glslPreprocessSource(ShaderPackWorkarounds.apply(source), List.of(
            new StringPair("MC_VERSION", StandardMacros.getMcVersion()), new StringPair("MC_HAND_DEPTH", Float.toString(HandRenderer.DEPTH))));
    }

    @Test
    void chunkImageWritesKeepTheVertexInputTypesAndSlots() {
        String source = """
            #version 460 core
            in vec3 a_PosId;
            in uint mc_Entity;
            layout(location = 5) in vec3 at_midBlock;
            layout(r32ui) uniform uimage2D marks;
            vec3 _vert_position;
            void main() {
                imageStore(marks, ivec2((a_PosId + at_midBlock / 64).xy), uvec4(mc_Entity));
                gl_Position = vec4(a_PosId, 1.0);
            }
            """;
        EnumMap<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, source);

        ShaderTransformer.extractRwImageStores(stages, Patch.CELERITAS_TERRAIN, image -> true);

        String compute = stages.get(PatchShaderType.COMPUTE);
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, RwImageStoreExtractor.parseSentinel(compute));
        assertEquals(List.of(new RwImageStoreExtractor.VertexInput("a_PosId", "vec3", -1),
            new RwImageStoreExtractor.VertexInput("mc_Entity", "uint", -1),
            new RwImageStoreExtractor.VertexInput("at_midBlock", "vec3", 5)),
            RwImageStoreExtractor.parseVertexReplayInputs(compute));
        assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @EnumSource(VertexFetchMode.class)
    void transformedTerrainHeaderAndEntityEncodingCompileInTheVoxelizationProgram(VertexFetchMode mode) {
        RenderSystem.initializeGlslCapabilityForTesting(460);
        String vertex = """
            #version 430 core
            layout(r32ui) uniform uimage3D voxels;
            in vec4 mc_Entity;
            void main() {
                imageStore(voxels, ivec3(gl_Vertex.xyz), uvec4(uint(mc_Entity.x)));
                gl_Position = ftransform();
            }
            """;
        String fragment = """
            #version 430 core
            void main() { gl_FragData[0] = vec4(1.0); }
            """;
        var transformed = TransformPatcher.patchCeleritasTerrain(vertex, null, fragment);
        var requirements = TerrainVertexFormatRequirements.analyze(List.of(transformed.get(PatchShaderType.VERTEX)));
        assertTrue(requirements.requires(TerrainVertexFormatRequirements.Attribute.MC_ENTITY));
        var layout = mock(TerrainRenderPass.class);
        when(layout.vertexFetchMode()).thenReturn(mode);
        when(layout.vertexType()).thenReturn(mode.isPulled() ? new QuadRelativeIrisVertexType(requirements)
            : new ExtendedChunkVertexType(requirements));
        when(layout.primitiveType()).thenReturn(QuadPrimitiveType.TRIANGULATED);
        var stages = TransformPatcher.prepareTerrainReplay(transformed, layout);

        String compute = stages.get(PatchShaderType.COMPUTE);
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, RwImageStoreExtractor.parseSentinel(compute));
        assertEquals(mode.isPulled(), RwImageStoreExtractor.parseVertexReplayInputs(compute).isEmpty());
        String raster = stages.get(PatchShaderType.VERTEX);
        assertFalse(calls(raster).contains("imageStore"));
        assertTrue(calls(transformed.get(PatchShaderType.VERTEX)).contains("imageStore"));
        assertCompiles(raster, GL20.GL_VERTEX_SHADER);
        assertTrue(calls(compute).stream().anyMatch(name -> name.equals("imageStore")));
        assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"if (iris_Vertex.y > 0.0) return;", "while (iris_Vertex.y > 0.0) return;"})
    void nativeClipDistancesApplyEachEnabledPlaneAfterPackWritesOnBothExitPaths(String earlyExit) {
        Transformer vertex = parse("""
            #version 460 core
            uniform mat4 iris_ModelViewMatrix;
            layout(location = 0) in vec4 iris_Vertex;
            void main() {
                gl_Position = iris_Vertex;
                gl_ClipDistance[2] = iris_Vertex.x;
                %s
            }
            """.formatted(earlyExit));
        CommonTransformer.injectNativeClipPlanes(vertex, true);

        vertex.mutateTree(tree -> {
            List<GLSLParser.Assignment_expressionContext> writes = GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class)
                .stream().filter(expression -> expression.getText().startsWith("gl_ClipDistance[2]=")).toList();
            assertEquals(List.of("gl_ClipDistance[2]=0.0", "gl_ClipDistance[2]=iris_Vertex.x",
                    "gl_ClipDistance[2]=dot(actinium_ClipPlane[2],_cp_ep)", "gl_ClipDistance[2]=dot(actinium_ClipPlane[2],_cp_ep)"),
                writes.stream().map(expression -> expression.getText()).toList());
            assertNull(GlslAstHelpers.enclosingOfType(writes.getFirst(), GLSLParser.Selection_statementContext.class));
            for (var write : writes.subList(2, 4)) {
                assertEquals("(actinium_ClipPlaneMask&4)!=0",
                    GlslAstHelpers.enclosingOfType(write, GLSLParser.Selection_statementContext.class).getChild(2).getText());
            }
            var earlyReturn = GlslAstHelpers.collectAll(tree, GLSLParser.Jump_statementContext.class).stream()
                .filter(jump -> jump.RETURN() != null).findFirst().orElseThrow();
            var earlyExitBlock = earlyReturn.getParent().getParent().getParent().getParent();
            assertTrue(GlslAstHelpers.collectAll(earlyExitBlock, GLSLParser.Assignment_expressionContext.class).contains(writes.get(2)));
        });
        assertCompiles(format(vertex), GL20.GL_VERTEX_SHADER);
    }

    private static GLSLParser.Typeless_declarationContext declarator(GLSLParser.Translation_unitContext tree, String name) {
        return GlslAstHelpers.collectAll(tree, GLSLParser.Typeless_declarationContext.class).stream()
            .filter(declaration -> declaration.IDENTIFIER() != null && declaration.IDENTIFIER().getText().equals(name))
            .findFirst().orElseThrow();
    }

    private static List<String> calls(String source) {
        return GlslAstHelpers.collectAll(ShaderParser.parseShader(source).full(), GLSLParser.Postfix_expressionContext.class).stream()
            .map(GlslAstHelpers::extractCallName).filter(name -> name != null).toList();
    }

    private static Transformer parse(String source) {
        return new Transformer(ShaderParser.parseShader(source).full());
    }

    private static String format(Transformer transformer) {
        StringBuilder out = new StringBuilder();
        transformer.mutateTree(tree -> out.append(GlslTransformUtils.getFormattedShader(tree, "#version 460 core\n")));
        return out.toString();
    }

    static void assertCompiles(String source, int stage) {
        String transformed = ShaderManager.applyPrewarmTransformsFull(source, stage, null, null).source();
        int kind = stage == GL43.GL_COMPUTE_SHADER ? Shaderc.shaderc_compute_shader
            : stage == GL20.GL_VERTEX_SHADER ? Shaderc.shaderc_vertex_shader : Shaderc.shaderc_fragment_shader;
        SpirvCompiler.Result result = SpirvCompiler.compile(transformed, kind, "sdl-iris-transform", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> result.error() + "\n" + transformed);
        memFree(result.spirv());
    }
}
