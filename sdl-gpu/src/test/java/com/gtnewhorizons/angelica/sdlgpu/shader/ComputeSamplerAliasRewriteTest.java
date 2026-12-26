package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComputeSamplerAliasRewriteTest {

    private static final List<ComputeSamplerAliasRewrite.Alias> SRC_ALIASES_DST = List.of(new ComputeSamplerAliasRewrite.Alias("src", "dst", "rgba8"));

    @Test
    void formatQualifiersAreTheSpirvStorageImageFormats() {
        for (int spv = Spv.SpvImageFormatRgba32f; spv <= Spv.SpvImageFormatR8ui; spv++) {
            final int glFormat = SpvImageFormatMap.glInternalFormat(spv);
            final String format = StorageImageReads.formatQualifier(glFormat);
            assertNotNull(format, () -> "Missing image format for GL 0x" + Integer.toHexString(glFormat));
            final String prefix = format.endsWith("ui") ? "u" : format.endsWith("i") ? "i" : "";
            final String source = """
                #version 460 core
                layout(local_size_x = 1) in;
                layout(%s) uniform %simage2D img;
                void main() { imageStore(img, ivec2(1), imageLoad(img, ivec2(0))); }
                """.formatted(format, prefix);
            assertArrayEquals(new int[]{glFormat}, compileBindings(source).rwStorageTextureFormats(), format);
        }
    }

    @Test
    void rewriteClonesSamplerHelpersAndCompilesWithoutTheAliasedSamplers() {
        final String source = """
            #version 430 core
            layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;
            uniform sampler3D floodfill_sampler;
            uniform sampler3D floodfill_sampler_copy;
            uniform int framemod2;
            writeonly uniform image3D floodfill_img;
            writeonly uniform image3D floodfill_img_copy;
            vec4 GetLightSampleAngelicaAlias1(ivec3 pos) { return vec4(pos, 1.0); }
            vec4 GetLightSample(sampler3D lightSampler, ivec3 pos) { return texelFetch(lightSampler, pos, 0); }
            vec4 GetLightCalculated(sampler3D lightSampler, ivec3 pos, ivec3 size) {
                vec4 px = GetLightSample(lightSampler, clamp(pos + ivec3(1, 0, 0), ivec3(0), size - 1));
                vec4 nx = GetLightSample(lightSampler, clamp(pos - ivec3(1, 0, 0), ivec3(0), size - 1));
                return (px + nx) * 0.5;
            }
            void main() {
                ivec3 pos = ivec3(gl_GlobalInvocationID);
                ivec3 size = textureSize(floodfill_sampler, 0);
                if (framemod2 == 0) imageStore(floodfill_img_copy, pos, GetLightCalculated(floodfill_sampler, pos, size));
                else imageStore(floodfill_img, pos, GetLightSample(floodfill_sampler_copy, pos));
            }
            """;
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), List.of(
            new ComputeSamplerAliasRewrite.Alias("floodfill_sampler", "floodfill_img", "rgba16f"),
            new ComputeSamplerAliasRewrite.Alias("floodfill_sampler_copy", "floodfill_img_copy", "rgba16f")));
        assertNull(result.reason(), result.reason());
        final String rewritten = result.source();
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(rewritten), rewritten);
        assertEquals(2, index.callsTo("imageLoad").size(), rewritten);
        assertEquals(1, index.callsTo("imageSize").size(), rewritten);
        final var map = compileBindings(rewritten);
        assertEquals(Set.of(), Set.of(map.samplerNames()));
        assertEquals(Set.of("floodfill_img", "floodfill_img_copy"), Set.of(map.rwStorageTextureNames()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "vec4 fetch(sampler2D src) { return texelFetch(src, ivec2(0), 0); } vec4 fetch(sampler2D src, int k) { return texelFetch(src, ivec2(k), 0); } | fetch(other) + fetch(other, 1) | | 2",
        "vec4 fetch(sampler2D); | fetch(other) | vec4 fetch(sampler2D src) { return texelFetch(src, ivec2(0), 0); } | 1",
    })
    void parameterNamedAfterTheAliasedSamplerKeepsReadingTheParameter(String before, String calls, String after, int parameterFetches) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            uniform sampler2D other;
            writeonly uniform image2D dst;
            %s
            void main() { imageStore(dst, ivec2(0), %s + texelFetch(src, ivec2(0), 0)); }
            %s
            """.formatted(before, calls, after == null ? "" : after);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.reason(), result.reason());
        final String rewritten = result.source();
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(rewritten), rewritten);
        assertEquals(parameterFetches, index.callsTo("texelFetch").size());
        assertEquals(1, index.callsTo("imageLoad").size());
        final var map = compileBindings(rewritten);
        assertEquals(Set.of("other"), Set.of(map.samplerNames()));
        assertEquals(Set.of("dst"), Set.of(map.rwStorageTextureNames()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "texture(src, vec2(0.5))                       | used with texture()",
        "texelFetch(src, ivec2(0), lod)                | lod other than the literal 0",
        "vec2(textureSize(src, 1)), 0.0, 0.0           | lod other than the literal 0",
    })
    void unprovableUsesKeepTheSampler(String expression, String reason) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            uniform sampler2D other;
            uniform int lod;
            writeonly uniform image2D dst;
            vec4 fetch(sampler2D s) { return texelFetch(s, ivec2(0), 0); }
            void main() { imageStore(dst, ivec2(0), vec4(%s) + texelFetch(other, ivec2(0), 0)); }
            """.formatted(expression);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.source(), () -> "rewrote:\n" + result.source());
        assertEquals("src", result.sampler());
        assertNotNull(result.reason());
        assertTrue(result.reason().endsWith(reason), result.reason());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "vec4 shadow(sampler2D s) { vec4 dst = texelFetch(s, ivec2(0), 0); return dst; } | shadow(src)",
        "vec4 shadow(sampler2D s, float dst) { return texelFetch(s, ivec2(0), 0) + dst; } | shadow(src, 1.0)",
    })
    void localNamedAfterTheImageKeepsTheSampler(String function, String call) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            writeonly uniform image2D dst;
            %s
            void main() { imageStore(dst, ivec2(0), %s); }
            """.formatted(function, call);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.source(), () -> "rewrote:\n" + result.source());
        assertEquals("src", result.sampler());
        assertTrue(result.reason().endsWith("named after image 'dst'"), result.reason());
    }

    @Test
    void sharedHelperKeepsNonAliasedCallsOnTheSampler() {
        final String source = preprocess("""
            #version 460 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            uniform sampler2D other;
            writeonly uniform image2D dst;
            vec4 fetch(sampler2D s) { return texelFetch(s, ivec2(0), 0); }
            vec4 forwardFetch(sampler2D s) { return fetch(s); }
            void main() { imageStore(dst, ivec2(0), forwardFetch(src) + forwardFetch(other)); }
            """);
        final var result = ComputeSamplerAliasRewrite.rewrite(source, SRC_ALIASES_DST);
        assertNull(result.reason(), result.reason());
        final var bindings = compileBindings(result.source());
        assertArrayEquals(new String[]{"other"}, bindings.samplerNames());
        assertArrayEquals(new String[]{"dst"}, bindings.rwStorageTextureNames());
    }

    @Test
    void aliasRetainsExplicitUnitsAndTheSurvivingIntegerSampler() {
        final String source = preprocess("""
            #version 460 core
            layout(local_size_x = 1) in;
            layout(binding = 5) uniform sampler2D src;
            layout(binding = 7) uniform isampler2D other;
            layout(binding = 3) writeonly uniform image2D dst;
            void main() {
                vec4 color = texelFetch(src, ivec2(0), 0) + vec4(texelFetch(other, ivec2(0), 0));
                imageStore(dst, ivec2(0), color);
            }
            """);
        final var base = compileBindings(source);
        final var result = ComputeSamplerAliasRewrite.rewrite(source, SRC_ALIASES_DST);
        assertNotNull(result.source(), result::reason);
        final int[] imageBySampler = new int[base.samplerNames().length];
        Arrays.fill(imageBySampler, -1);
        imageBySampler[Arrays.asList(base.samplerNames()).indexOf("src")] = 0;
        final ByteBuffer module = compile(result.source());
        try {
            final var rewritten = ShaderManager.remapSpirvForComputeSDLGPU(module);
            final var map = ShaderManager.aliasBindingMap(base, rewritten, imageBySampler);
            assertNotNull(map);
            assertArrayEquals(new String[]{"other"}, map.samplerNames());
            assertArrayEquals(new int[]{7}, map.samplerGlSlots());
            assertArrayEquals(new int[]{3}, map.rwStorageTextureGlSlots());
            assertEquals(1, IntegerSampledImages.bindings(module));
            assertEquals(1, IntegerSampledImages.signedBindings(module));
            assertNull(ShaderManager.aliasBindingMap(base, base, imageBySampler));
        } finally {
            memFree(module);
        }
    }

    private static ShaderManager.ComputeBindingMap compileBindings(String source) {
        final ByteBuffer spirv = compile(source);
        try {
            return ShaderManager.remapSpirvForComputeSDLGPU(spirv);
        } finally {
            memFree(spirv);
        }
    }

    private static ByteBuffer compile(String source) {
        final var compiled = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "alias.comp",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(compiled.spirv(), compiled::error);
        return compiled.spirv();
    }

    private static String preprocess(String source) {
        final String transformed = ShaderManager.applyPrewarmTransformsFull(source, GL43.GL_COMPUTE_SHADER, null, null).source();
        final String pre = SpirvCompiler.preprocess(transformed, Shaderc.shaderc_compute_shader, "alias.comp", SpirvCompiler.Options.vulkanForced460Core());
        assertNotNull(pre);
        return pre;
    }
}
