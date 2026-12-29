package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL43;
import org.mockito.MockMakers;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static net.coderbot.iris.gl.texture.InternalTextureFormat.RGBA16F;
import static net.coderbot.iris.gl.texture.InternalTextureFormat.RGBA32F;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class SdlComputeImageFormatsTest {
    @Test
    void addsRenderTargetFormatsToRevelationImageDeclarations() {
        String source = """
            #version 430
            layout(local_size_x = 1) in;
            uniform sampler2D colortex0;
            writeonly uniform image2D colorimg0;
            restrict writeonly uniform image2D colorimg3;
            writeonly uniform image2D cloudOriginImg;
            void main() {
                vec4 value = texelFetch(colortex0, ivec2(0), 0);
                imageStore(colorimg0, ivec2(0), value);
                imageStore(colorimg3, ivec2(0), value);
                imageStore(cloudOriginImg, ivec2(0), value);
            }
            """;
        var parsed = ShaderParser.parseShader(source);
        var transformer = new Transformer(parsed.full());
        StorageImageLayouts.addFormats(transformer, Map.of(
            "colorimg0", RGBA16F, "colorimg3", RGBA16F, "cloudOriginImg", RGBA16F));

        var declarations = imageDeclarations(GlslTransformUtils.getFormattedShader(parsed.full(), "#version 430"));
        assertEquals(Map.of(
            "colorimg0", List.of("rgba16f", "writeonly", "uniform"),
            "colorimg3", List.of("rgba16f", "restrict", "writeonly", "uniform"),
            "cloudOriginImg", List.of("rgba16f", "writeonly", "uniform")
        ), declarations);
    }

    @Test
    void appliesFormatsPerDeclaratorAndPreservesExplicitLayoutsAndBindings() {
        String source = """
            #version 430
            layout(local_size_x = 1) in;
            layout(binding = 2) writeonly uniform image2D colorimg0, colorimg1, customImage, colorimg9;
            layout(binding = 3, rgba32f) writeonly uniform image2D colorimg2;
            layout(binding = 4) layout(rgba8) writeonly uniform image2D colorimg4;
            layout(binding = 5) writeonly uniform uimage2D colorimg5;
            writeonly uniform uimage2D colorimg6;
            writeonly uniform uimage2D colorimg7;
            void main() {}
            """;
        String transformed = patchCompute(source, Map.of(
            "colorimg0", RGBA16F, "colorimg1", InternalTextureFormat.R32F, "colorimg2", RGBA16F,
            "colorimg4", RGBA16F, "colorimg5", InternalTextureFormat.R32UI, "colorimg6", RGBA16F,
            "colorimg7", InternalTextureFormat.RGB10_A2UI, "colorimg9", InternalTextureFormat.RGB9_E5
        ));

        assertEquals(Map.of(
            "colorimg0", List.of("rgba16f", "binding=2", "writeonly", "uniform"),
            "colorimg1", List.of("r32f", "binding=2", "writeonly", "uniform"),
            "customImage", List.of("binding=2", "writeonly", "uniform"),
            "colorimg9", List.of("binding=2", "writeonly", "uniform"),
            "colorimg2", List.of("binding=3", "rgba32f", "writeonly", "uniform"),
            "colorimg4", List.of("binding=4", "rgba8", "writeonly", "uniform"),
            "colorimg5", List.of("r32ui", "binding=5", "writeonly", "uniform"),
            "colorimg6", List.of("writeonly", "uniform"),
            "colorimg7", List.of("rgb10_a2ui", "writeonly", "uniform")
        ), imageDeclarations(transformed));
    }

    @Test
    void shadowComputesUseThePackShadowAndVolumeFormatsWithoutMainAttachments() {
        String code = """
            #version 430
            layout(local_size_x = 1) in;
            writeonly uniform image2D colorimg0, shadowcolorimg0, shadowcolorimg1;
            writeonly uniform uimage2D shadowcolorimg7;
            writeonly uniform image3D skyVolume;
            layout(r32f) writeonly uniform image2D shadowcolorimg2;
            void main() {
                imageStore(shadowcolorimg0, ivec2(0), vec4(1));
                imageStore(shadowcolorimg7, ivec2(0), uvec4(3));
                imageStore(skyVolume, ivec3(0), vec4(0.5));
            }
            """;
        String fragment = """
            #version 430
            const int shadowcolor0Format = RGBA16F;
            const int shadowcolor1Format = R16;
            const int shadowcolor2Format = RGBA32F;
            const int shadowcolor7Format = R32UI;
            void main() {}
            """;
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(pack.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR)).thenReturn(true);
        var volume = new ImageInformation("skyVolume", null, TextureType.TEXTURE_3D, PixelFormat.RG,
            InternalTextureFormat.RG16F, PixelType.FLOAT, 8, 8, 8, true, false, 0, 0);
        when(pack.getCustomImages()).thenReturn(Object2ObjectMaps.singleton(volume.name(), volume));
        RenderSystem.initializeGlslCapabilityForTesting(460);
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/shadowcomp.csh" -> code;
            case "/shadow.fsh" -> fragment;
            default -> null;
        }, ShaderProperties.empty(), pack);
        var source = programs.getShadowCompCompute()[0][0];
        try (var capabilities = mockStatic(RenderSystem.class, CALLS_REAL_METHODS)) {
            capabilities.when(RenderSystem::requiresSpirvShaders).thenReturn(true);
            var output = TransformPatcher.patchCompute(source, TextureStage.SHADOWCOMP, null, null);
            SdlShaderTransformsTest.assertCompiles(output, GL43.GL_COMPUTE_SHADER);
            var declarations = imageDeclarations(output);
            assertEquals(List.of("rgba16f", "writeonly", "uniform"), declarations.get("shadowcolorimg0"));
            assertEquals(List.of("r16", "writeonly", "uniform"), declarations.get("shadowcolorimg1"));
            assertEquals(List.of("r32f", "writeonly", "uniform"), declarations.get("shadowcolorimg2"));
            assertEquals(List.of("r32ui", "writeonly", "uniform"), declarations.get("shadowcolorimg7"));
            assertEquals(List.of("rg16f", "writeonly", "uniform"), declarations.get("skyVolume"));
            assertEquals(List.of("writeonly", "uniform"), declarations.get("colorimg0"));
        }
    }

    @Test
    void widensThreeChannelImagesToMatchSdlStorage() {
        String source = """
            #version 430
            layout(local_size_x = 1) in;
            writeonly uniform image2D albedo, hdr;
            void main() {
                imageStore(albedo, ivec2(0), vec4(0.5));
                imageStore(hdr, ivec2(0), vec4(2));
            }
            """;
        var output = patchCompute(source, Map.of("albedo", InternalTextureFormat.RGB16, "hdr", InternalTextureFormat.RGB32F));
        SdlShaderTransformsTest.assertCompiles(output, GL43.GL_COMPUTE_SHADER);
        var declarations = imageDeclarations(output);
        assertEquals(List.of("rgba16", "writeonly", "uniform"), declarations.get("albedo"));
        assertEquals(List.of("rgba32f", "writeonly", "uniform"), declarations.get("hdr"));
    }

    @Test
    void cachesComputeSourcesByRenderTargetFormat() {
        String source = """
            #version 430
            layout(local_size_x = 1) in;
            writeonly uniform image2D colorimg0;
            void main() { imageStore(colorimg0, ivec2(0), vec4(1.0)); }
            """;
        String first = patchCompute(source, Map.of("colorimg0", RGBA16F));
        String second = patchCompute(source, Map.of("colorimg0", RGBA32F));
        String withoutFormats = TransformPatcher.patchCompute("image_formats", source, TextureStage.COMPOSITE_AND_FINAL, null);

        assertEquals(List.of("rgba16f", "writeonly", "uniform"), imageDeclarations(first).get("colorimg0"));
        assertEquals(List.of("rgba32f", "writeonly", "uniform"), imageDeclarations(second).get("colorimg0"));
        assertEquals(List.of("writeonly", "uniform"), imageDeclarations(withoutFormats).get("colorimg0"));
        assertSame(first, patchCompute(source, Map.of("colorimg0", RGBA16F)));
    }

    private static String patchCompute(String source, Map<String, InternalTextureFormat> formats) {
        RenderSystem.initializeGlslCapabilityForTesting(460);
        return TransformPatcher.patchCompute("image_formats", source, TextureStage.COMPOSITE_AND_FINAL, null, formats);
    }

    private static Map<String, List<String>> imageDeclarations(String source) {
        final Map<String, List<String>> result = new LinkedHashMap<>();
        final var root = ShaderParser.parseShader(source).full();
        for (var external : root.external_declaration()) {
            final var declaration = external.declaration();
            if (declaration == null || declaration.init_declarator_list() == null) continue;
            final var list = declaration.init_declarator_list();
            final var single = list.single_declaration();
            final var type = single.fully_specified_type();
            if (!RwImageStoreExtractor.isImageToken(type.type_specifier().getStart().getType())) continue;

            final List<String> qualifiers = new ArrayList<>();
            for (var qualifier : type.type_qualifier().single_type_qualifier()) {
                final var layout = qualifier.layout_qualifier();
                if (layout == null) {
                    qualifiers.add(qualifier.getText());
                } else {
                    for (GLSLParser.Layout_qualifier_idContext id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                        qualifiers.add(id.getText());
                    }
                }
            }
            result.put(single.typeless_declaration().IDENTIFIER().getText(), qualifiers);
            for (var declarator : list.typeless_declaration()) {
                result.put(declarator.IDENTIFIER().getText(), qualifiers);
            }
        }
        return result;
    }
}
