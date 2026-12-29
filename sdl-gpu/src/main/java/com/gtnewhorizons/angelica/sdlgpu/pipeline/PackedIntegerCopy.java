package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.FboState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager.TextureMeta;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureOps;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.sdl.SDL_GPUColorTargetDescription;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLGPU.*;

/** SDL's floating-point blit cannot convert integer attachments or enforce the logical RGB10_A2UI range. */
public final class PackedIntegerCopy {
    private static final long KEY_SEED = 0x3FC7AA3CC25F184BL;
    private final FrameManager frames;
    private final ResourceManager resources;
    private final FBOClearTracker clears;
    private final PipelineStore pipelines;
    private final FullscreenPass fullscreen;
    private final FullscreenPass.Fragment[] fragments = new FullscreenPass.Fragment[4];

    public PackedIntegerCopy(FrameManager frames, ResourceManager resources, FBOClearTracker clears,
                             PipelineStore pipelines, FullscreenPass fullscreen) {
        this.frames = frames;
        this.resources = resources;
        this.clears = clears;
        this.pipelines = pipelines;
        this.fullscreen = fullscreen;
    }

    public static boolean packed(TextureMeta meta) {
        return meta != null && meta.glFormat() == GL33.GL_RGB10_A2UI;
    }

    public static boolean needsConversion(TextureMeta src, TextureMeta dst) {
        return src != null && dst != null && src.glFormat() != dst.glFormat() && (packed(src) || packed(dst));
    }

    public static boolean validBlit(FboState src, int readBuffer, FboState dst, int filter) {
        boolean packed = src != null && src.colorGlFormats[readBuffer] == GL33.GL_RGB10_A2UI;
        if (dst == null) return !packed;
        if (!packed && !dst.cachedFormatsDirty && dst.rgb10A2uiDrawSlots == 0) return true;
        boolean unsigned = true;
        for (int slot : dst.drawBuffers) {
            if (slot < 0 || slot >= dst.colorTextures.length || dst.colorTextures[slot] == 0) continue;
            packed |= dst.colorGlFormats[slot] == GL33.GL_RGB10_A2UI;
            unsigned &= PixelOps.isSdlFormatUnsignedInteger(dst.colorFormats[slot]);
        }
        return !packed || filter == GL11.GL_NEAREST && unsigned && src != null
            && PixelOps.isSdlFormatUnsignedInteger(src.colorFormats[readBuffer]);
    }

    public void copy(ContextState state, TextureMeta src, long source, int srcLevel, int sx, int sy, int sw, int sh,
                     TextureMeta dst, int dstId, int dstLevel, int dx, int dy, int dw, int dh,
                     boolean flipX, boolean flipY, boolean scissor) {
        int width = TextureOps.levelWidth(dst, dstLevel);
        int height = TextureOps.levelHeight(dst, dstLevel);
        int x = Math.max(dx, 0);
        int y = Math.max(dy, 0);
        int endX = Math.min(dx + dw, width);
        int endY = Math.min(dy + dh, height);
        if (scissor) {
            x = Math.max(x, state.scissorX);
            y = Math.max(y, state.scissorY);
            endX = (int) Math.min(endX, (long) state.scissorX + state.scissorW);
            endY = (int) Math.min(endY, (long) state.scissorY + state.scissorH);
        }
        if (endX <= x || endY <= y) return;
        long pipeline = pipeline(src, dst);
        long target = resources.getTextureHandle(dstId);
        if ((dst.usage() & SDL_GPU_TEXTUREUSAGE_COLOR_TARGET) == 0) {
            long promoted = resources.ensureTextureUsage(dstId, SDL_GPU_TEXTUREUSAGE_COLOR_TARGET);
            if (promoted == 0 || (resources.getTextureMeta(dstId).usage() & SDL_GPU_TEXTUREUSAGE_COLOR_TARGET) == 0) {
                throw new IllegalStateException("Cannot render into integer copy target " + dstId);
            }
            if (source == target) source = promoted;
            target = promoted;
        }
        int srcWidth = TextureOps.levelWidth(src, srcLevel);
        int srcHeight = TextureOps.levelHeight(src, srcLevel);
        clears.materializePendingClearForTexture(state, source);
        // Out-of-bounds fetches discard fragments, even if the viewport covers the destination.
        if (sx < 0 || sy < 0 || sx + sw > srcWidth || sy + sh > srcHeight) {
            clears.materializePendingClearForTexture(state, target);
        }
        clears.resolveDestinationForWrite(state, target, dst, dstLevel, x, y, 0, endX - x, endY - y, true);
        int scratch = 0;
        try (var stack = MemoryStack.stackPush()) {
            if (source == target) {
                // SDL forbids simultaneous attachment and storage reads, including distinct mip levels.
                scratch = resources.genTexture();
                long snapshot = resources.createTexture(scratch, GL11.GL_TEXTURE_2D, src.glFormat(), srcWidth, srcHeight, 1, 1);
                long pass = frames.ensureCopyPass();
                if (snapshot == 0 || pass == 0) throw new IllegalStateException("Cannot snapshot integer blit source");
                resources.flushBatchedUploads(pass);
                TextureOps.copyTexture(resources, pass, source, srcLevel, 0, 0, snapshot, 0, 0, 0, srcWidth, srcHeight);
                source = snapshot;
                srcLevel = 0;
            }
            resources.markTextureUsed(source);
            var parameters = stack.malloc(48);
            parameters.putInt(sx).putInt(sy).putInt(sw).putInt(sh);
            parameters.putInt(dx).putInt(dy).putInt(dw).putInt(dh);
            parameters.putInt(flipX ? 1 : 0).putInt(flipY ? 1 : 0).putInt(srcLevel)
                .putInt(implicitAlpha(src) || implicitAlpha(dst) ? 1 : 0).flip();
            var color = SDL_GPUColorTargetInfo.calloc(1, stack);
            color.texture(target).mip_level(dstLevel).load_op(SDL_GPU_LOADOP_LOAD).store_op(SDL_GPU_STOREOP_STORE);
            long pass = frames.beginRenderPass(color, null);
            try {
                SDL_BindGPUGraphicsPipeline(pass, pipeline);
                FullscreenPass.setViewport(pass, state, width, height, 0f);
                FullscreenPass.setScissor(pass, state, x, y, endX - x, endY - y);
                SDL_BindGPUFragmentStorageTextures(pass, 0, stack.pointers(source));
                SDL_PushGPUFragmentUniformData(frames.getCommandBuffer(), 0, parameters);
                SDL_DrawGPUPrimitives(pass, 3, 1, 0, 0);
                frames.noteBlit();
            } finally {
                frames.endRenderPassIfActive(FrameManager.PASS_END_COPY);
                FullscreenPass.markStateClobbered(state);
                state.lastPushedProgramFs = -1;
            }
        } finally {
            if (scratch != 0) resources.deleteTexture(scratch);
        }
    }

    private static boolean implicitAlpha(TextureMeta meta) {
        return switch (meta.glFormat()) {
            case GL30.GL_RGB8I, GL30.GL_RGB16I, GL30.GL_RGB32I,
                 GL30.GL_RGB8UI, GL30.GL_RGB16UI, GL30.GL_RGB32UI -> true;
            default -> false;
        };
    }

    private long pipeline(TextureMeta src, TextureMeta dst) {
        boolean signedSrc = !PixelOps.isSdlFormatUnsignedInteger(src.sdlFormat());
        boolean signedDst = !PixelOps.isSdlFormatUnsignedInteger(dst.sdlFormat());
        boolean packedDst = packed(dst);
        int variant = signedSrc ? 1 : signedDst ? 2 : packedDst ? 3 : 0;
        if (fragments[variant] == null) {
            fragments[variant] = fullscreen.fragment("integer-copy-" + variant, 48,
                () -> source(signedSrc, signedDst, packedDst));
        }
        long shader = fragments[variant].shader();
        if (shader == 0) throw new IllegalStateException("Cannot compile integer copy shader");
        long key = Hashing.fmix64(KEY_SEED, Hashing.packHiLo(variant, dst.sdlFormat()));
        long pipeline = pipelines.getOrBuild(key, () -> {
            try (var stack = MemoryStack.stackPush()) {
                var color = SDL_GPUColorTargetDescription.calloc(1, stack);
                color.format(dst.sdlFormat()).blend_state().enable_blend(false);
                return fullscreen.createPipeline(pipelines, stack, shader, color, 1,
                    SDL_GPUDepthStencilState.calloc(stack), 0, "integer-copy");
            }
        });
        if (pipeline == 0) throw new IllegalStateException("Cannot create integer copy pipeline");
        return pipeline;
    }

    private static String source(boolean signedSrc, boolean signedDst, boolean packedDst) {
        return """
            #version 460 core
            #extension GL_EXT_samplerless_texture_functions : require
            uniform %stexture2D inputTex;
            uniform ivec4 params[3];
            layout(location=0) out %svec4 color;
            void main() {
                ivec4 src = params[0], dst = params[1], options = params[2];
                ivec2 pixel = ivec2(gl_FragCoord.xy) - dst.xy;
                pixel = mix(pixel, dst.zw - 1 - pixel, greaterThan(options.xy, ivec2(0)));
                ivec2 pos = src.xy + (2 * pixel + 1) * src.zw / (2 * dst.zw);
                if (any(lessThan(pos, ivec2(0))) || any(greaterThanEqual(pos, textureSize(inputTex, options.z)))) discard;
                uvec4 value = %s;
                if (options.w != 0) value.a = 1u;
                color = %s;
            }
            """.formatted(signedSrc ? "i" : "u", signedDst ? "i" : "u",
            signedSrc ? "uvec4(max(texelFetch(inputTex, pos, options.z), ivec4(0)))" : "texelFetch(inputTex, pos, options.z)",
            packedDst ? "min(value, uvec4(1023u, 1023u, 1023u, 3u))" : signedDst ? "ivec4(value)" : "value");
    }
}
