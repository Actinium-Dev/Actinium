package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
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

    @Test
    void clearUnsignedVolumeRestoresProgramAndImageBinding() {
        final int previousImage = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_R32F, 2, 1);
        final int volume = texture(GL12.GL_TEXTURE_3D);
        final ByteBuffer pixels = BufferUtils.createByteBuffer(8 * Integer.BYTES);
        for (int i = 0; i < 8; i++) pixels.putInt(i + 1);
        backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_R32UI, 2, 2, 2, 0,
            GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels.flip());
        final int program = sampledProgram(Stage.FRAGMENT, "", "vec4(1)");
        GLSMPrograms.glUseProgram(program);
        GLSMTextures.glBindImageTexture(0, previousImage, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        try {
            backend.clearTexImage(volume, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
            assertEquals(program, backend.getInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(previousImage, backend.getIntegerIndexed(GL42.GL_IMAGE_BINDING_NAME, 0));
            assertEquals(GL30.GL_R32F, backend.getIntegerIndexed(GL42.GL_IMAGE_BINDING_FORMAT, 0));
            backend.getTextureImage(volume, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels.clear());
            for (int offset = 0; offset < pixels.capacity(); offset += Integer.BYTES) {
                assertEquals(0, pixels.getInt(offset), "texel at byte " + offset);
            }
        } finally {
            GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
            GLSMPrograms.glUseProgram(0);
        }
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
