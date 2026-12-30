package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;

class NativeImageBindingsTest extends MipSamplingFixture {
    @Test
    void aliasedStructureImagesUseTheCurrentFormatOfEachBinding() {
        String aliasShader = """
            #version 460 core
            #extension GL_EXT_shader_image_load_formatted : require
            layout(local_size_x=1) in;
            struct Paint { sampler2D history[2]; image2D dst[2]; };
            uniform Paint paint;
            uniform int selected;
            void main() {
                imageStore(paint.dst[selected], ivec2(0), vec4(4, 5, 6, 7));
                memoryBarrierImage();
                vec4 value = texelFetch(paint.history[selected], ivec2(0), 0);
                imageStore(paint.dst[selected], ivec2(0), vec4(value.r + value.g + 2));
            }
            """;
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, aliasShader);
        use(program);
        int[] formats = {GL30.GL_R32F, GL30.GL_RGBA32F};
        int[] textures = new int[formats.length];
        var pixel = BufferUtils.createByteBuffer(4 * Float.BYTES);
        try {
            for (int i = 0; i < formats.length; i++) {
                backend.activeTexture(GL13.GL_TEXTURE0 + i);
                textures[i] = texture(TARGET);
                backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                backend.texStorage2D(TARGET, 1, formats[i], 1, 1);
                backend.bindImageTexture(i, textures[i], 0, false, 0, GL15.GL_READ_WRITE, formats[i]);
            }
            backend.uniform1i(backend.getUniformLocation(program, "selected"), 0);
            for (int i = 0; i < formats.length; i++) {
                var units = BufferUtils.createIntBuffer(2).put(new int[]{i, 1 - i}).flip();
                backend.uniform1iv(backend.getUniformLocation(program, "paint.history"), units);
                backend.uniform1iv(backend.getUniformLocation(program, "paint.dst"), units);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                backend.getTextureImage(textures[i], 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixel.clear());
                assertEquals(i == 0 ? 6 : 11, pixel.getFloat(0));
            }
        } finally {
            backend.activeTexture(GL13.GL_TEXTURE0);
            for (int i = 0; i < formats.length; i++)
                backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_WRITE, formats[i]);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void integerFetchPreservesIndependentFilteredSamplerBindings(Stage stage) {
        backend.activeTexture(GL13.GL_TEXTURE0);
        if (stage != Stage.COMPUTE) colorTarget();
        int image = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 2, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(8).putFloat(.25f).putFloat(.75f).flip());
        backend.texParameteri(TARGET, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        int clamp = backend.genSamplers();
        try {
            backend.activeTexture(GL13.GL_TEXTURE1);
            backend.bindTexture(TARGET, image);
            backend.samplerParameteri(clamp, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            backend.samplerParameteri(clamp, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.samplerParameteri(clamp, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            backend.bindSampler(1, clamp);
            backend.activeTexture(GL13.GL_TEXTURE2);
            texture(TARGET);
            backend.texImage2D(TARGET, 0, GL30.GL_R16UI, 1, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT,
                BufferUtils.createByteBuffer(2).putShort((short) 17).flip());
            int program = sampledProgram(stage, """
                uniform sampler2D repeated;
                uniform usampler2D ids;
                uniform sampler2D clamped;
                """, """
                vec4(textureLod(repeated, vec2(1.25, .5), 0).r, textureLod(clamped, vec2(1.25, .5), 0).r,
                    texelFetch(ids, ivec2(0), 0).r, 1)
                """);
            backend.uniform1i(backend.getUniformLocation(program, "clamped"), 1);
            backend.uniform1i(backend.getUniformLocation(program, "ids"), 2);
            assertSample(stage, .25f, .75f, 17, 1);
        } finally {
            backend.bindSampler(1, 0);
            backend.deleteSamplers(clamp);
            backend.activeTexture(GL13.GL_TEXTURE0);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void vulkanSamplerPromotionPreservesTheUploadedTexels(Stage stage) {
        assumeTrue(SDLGPUGate.device().isVulkan());
        images(GL30.GL_R32F);
        int id = texture(TARGET);
        var resources = backend.getResourceManager();
        assertNotEquals(0L, resources.createTexture(id, TARGET, GL30.GL_R32F, 2, 1, 1, 1, SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ));
        backend.textureSubImage2D(id, 0, 0, 0, 2, 1, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(8).putFloat(.25f).putFloat(.75f).flip());
        sampledProgram(stage, "uniform sampler2D src;",
            "vec4(texelFetch(src, ivec2(0), 0).r, texelFetch(src, ivec2(1, 0), 0).r, 0, 1)");
        assertSample(stage, .25f, .75f, 0, 1);
        assertNotEquals(0, resources.getTextureMeta(id).usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER);
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void imagesWithoutExplicitBindingsStartOnUnitZero(Stage stage) {
        int id = images(GL30.GL_R32F);
        int other = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
        int program = sampledProgram(stage, "layout(r32f) readonly uniform image2D a; layout(r32f) readonly uniform image2D b;",
            "vec4(imageLoad(a, ivec2(0)).r, imageLoad(b, ivec2(0)).r, imageSize(a).x, imageSize(b).x)");
        backend.bindImageTexture(0, id, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        backend.bindImageTexture(1, other, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        try {
            assertSample(stage, .875f, .875f, 8, 8);
            backend.uniform1i(backend.getUniformLocation(program, "b"), 1);
            assertSample(stage, .875f, .25f, 8, 1);
        } finally {
            for (int unit = 0; unit <= 1; unit++) backend.bindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void storageReadsFollowImageBindingsIndependentlyOfTheSamplerBase(Stage stage) {
        int id = images(GL30.GL_R32F);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        int program = sampledProgram(stage, "uniform sampler2D tex; layout(binding=2, r32f) readonly uniform image2D img;",
            "vec4(texelFetch(tex, ivec2(0), 0).r, imageLoad(img, ivec2(0)).r, textureSize(tex, 0).x, imageSize(img).x)");
        backend.bindImageTexture(2, id, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        try {
            assertSample(stage, .125f, .875f, 4, 8);
            backend.textureSubImage2D(id, 0, 0, 0, 1, 1, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
            assertSample(stage, .125f, .25f, 4, 8);
            int other = texture(TARGET);
            backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(4).putFloat(.75f).flip());
            backend.bindTexture(TARGET, id);
            backend.bindImageTexture(1, other, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
            backend.uniform1i(backend.getUniformLocation(program, "img"), 1);
            assertSample(stage, .125f, .75f, 4, 1);
            backend.bindImageTexture(1, id, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
            assertSample(stage, .125f, .25f, 4, 8);
        } finally {
            for (int unit = 1; unit <= 2; unit++) backend.bindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void unsignedVolumeFetchPreservesBothBytes(Stage stage) {
        images(GL30.GL_R32F);
        texture(GL12.GL_TEXTURE_3D);
        ByteBuffer pixels = BufferUtils.createByteBuffer(8 * Short.BYTES);
        for (int i = 0; i < 8; i++) pixels.putShort((short) (0x40C0 + i));
        backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_R16UI, 2, 2, 2, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, pixels.flip());
        sampledProgram(stage, "uniform usampler3D voxels;", "vec4(texelFetch(voxels, ivec3(1,0,1), 0))");
        assertSample(stage, 0x40C5, 0, 0, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void replaySwitchesBetweenAliasedAndIndependentCaptures(boolean aliasFirst) {
        int image = images(GL30.GL_R32F);
        int other = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
        int replay = backend.createProgram();
        attach(replay, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 64) in;
            uniform sampler2D src;
            layout(binding = 0, r32f) coherent uniform image2D img;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase;
            void main() {
                if (_vg_invocationBase + int(gl_GlobalInvocationID.x) != 0) return;
                imageStore(img, ivec2(0), vec4(0.625));
                memoryBarrierImage();
                imageStore(img, ivec2(1 + _vg_draw.x / 3, 0), texelFetch(src, ivec2(0), 0));
            }
            """);
        use(replay);
        int graphics = sampledProgram(Stage.FRAGMENT, "", "vec4(1.0)");
        int[] sample = {aliasFirst ? image : other};
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(replay, new String[0], new int[0],
            new IntSupplier[]{() -> image}, 1, new String[]{"src"}, new int[]{-1},
            new IntSupplier[]{() -> sample[0]}, new IntSupplier[]{null}, 0, 0, 0));
        try {
            backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 3,-1, -1,3, -1,-1, 3,-1, -1,3}, GL15.GL_STATIC_DRAW);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            sample[0] = aliasFirst ? other : image;
            backend.drawArrays(GL11.GL_TRIANGLES, 3, 3);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);

            ByteBuffer pixels = BufferUtils.createByteBuffer(8 * 8 * Float.BYTES);
            backend.getTextureImage(image, 0, GL11.GL_RED, GL11.GL_FLOAT, pixels);
            assertEquals(aliasFirst ? .625f : .25f, pixels.getFloat(Float.BYTES));
            assertEquals(aliasFirst ? .25f : .625f, pixels.getFloat(2 * Float.BYTES));
        } finally {
            backend.setVertexWriteReplay(graphics, null);
        }
    }
}
