package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.sdl.SDL_GPUDepthStencilTargetInfo;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

/** Reduces depth into real depth attachments. Each layer has an independent source image during the draw. */
public final class DepthMipmapPass {
    private static final long PIPELINE_KEY = 0xD38AC9F478A2ED41L;
    private final ResourceManager resources;
    private final PipelineStore pipelines;
    private final FullscreenPass fullscreen;
    private final FullscreenPass.Fragment depthFragment;
    private final FullscreenPass.Fragment stencilFragment;
    private final DepthStencilReadback readback;
    private long[] scratchLevels = new long[0];
    private long stencilScratch;
    private int scratchFormat, scratchWidth, scratchHeight;

    public DepthMipmapPass(ResourceManager resources, PipelineStore pipelines, FullscreenPass fullscreen, DepthStencilReadback readback) {
        this.resources = resources;
        this.pipelines = pipelines;
        this.fullscreen = fullscreen;
        this.readback = readback;
        depthFragment = fullscreen.fragment("angelica:sdlgpu/mipmap_depth.fsh", -1);
        stencilFragment = fullscreen.fragment("angelica:sdlgpu/mipmap_stencil.fsh", 16);
    }

    /** Isolates the stencil attachment from the other mips when clearing a packed depth/stencil texture. */
    public void clearStencilLevel(long cb, long texture, ResourceManager.TextureMeta meta, int level, boolean clearDepth, float depth, int stencil) {
        int width = PixelOps.mipLevelSize(meta.width(), level);
        int height = TextureTransfers.mipHeight(meta, level);
        long scratch = resources.createScratchTexture(meta.sdlFormat(), width, height, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
        try (var stack = MemoryStack.stackPush()) {
            var mip = SDL_GPUTextureLocation.calloc(stack).texture(texture).mip_level(level);
            var temporary = SDL_GPUTextureLocation.calloc(stack).texture(scratch);
            if (!clearDepth) copy(cb, mip, temporary, width, height);
            var target = SDL_GPUDepthStencilTargetInfo.calloc(stack).texture(scratch)
                .load_op(clearDepth ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD).clear_depth(depth).store_op(SDL_GPU_STOREOP_STORE)
                .stencil_load_op(SDL_GPU_LOADOP_CLEAR).clear_stencil((byte) stencil).stencil_store_op(SDL_GPU_STOREOP_STORE);
            long pass = SDL_BeginGPURenderPass(cb, null, target);
            if (pass == 0) throw new IllegalStateException("Failed to begin mip stencil clear pass: " + SDLError.SDL_GetError());
            SDL_EndGPURenderPass(pass);
            copy(cb, temporary, mip, width, height);
        } finally {
            resources.releaseTextureHandle(scratch);
        }
    }

    public synchronized void generate(ContextState state, long cb, long texture, ResourceManager.TextureMeta meta, int base, int last) {
        int format = meta.sdlFormat();
        int width = PixelOps.mipLevelSize(meta.width(), base);
        int height = TextureTransfers.mipHeight(meta, base);
        int layers = TextureTransfers.mipDepth(meta, base);
        int levels = last - base + 1;
        boolean hasStencil = PixelOps.isDepthStencilFormat(format);
        boolean directStencil = hasStencil && !resources.copiesStencilMipPlane();
        long depthPipeline = pipeline(format, 0);
        long[] stencilPipelines = hasStencil ? new long[Byte.SIZE] : null;
        if (hasStencil) {
            for (int i = 0; i < Byte.SIZE; i++) stencilPipelines[i] = pipeline(format, 1 << i);
        }
        long sampler = fullscreen.getNearestSampler();
        if (sampler == 0) throw new IllegalStateException("Failed to create SDL depth mipmap sampler");
        prepareScratch(format, width, height, levels, hasStencil);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var target = SDL_GPUDepthStencilTargetInfo.calloc(stack).load_op(SDL_GPU_LOADOP_DONT_CARE).store_op(SDL_GPU_STOREOP_STORE)
                .stencil_load_op(hasStencil ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_DONT_CARE)
                .stencil_store_op(hasStencil ? SDL_GPU_STOREOP_STORE : SDL_GPU_STOREOP_DONT_CARE);
            var from = SDL_GPUTextureLocation.calloc(stack);
            var to = SDL_GPUTextureLocation.calloc(stack);
            var binding = SDL_GPUTextureSamplerBinding.calloc(1, stack).sampler(sampler);
            ByteBuffer parameters = stack.calloc(16);
            for (int layer = 0; layer < layers; layer++) {
                from.texture(texture).layer(layer).mip_level(base);
                to.texture(scratchLevels[0]).layer(0).mip_level(0);
                copy(cb, from, to, width, height);
                if (hasStencil) {
                    readback.encodeStencil(cb, directStencil ? texture : scratchLevels[0], format,
                        directStencil ? base : 0, directStencil ? layer : 0, stencilScratch);
                }
                for (int offset = 1; offset < levels; offset++) {
                    target.texture(directStencil ? texture : scratchLevels[offset])
                        .mip_level((byte) (directStencil ? base + offset : 0)).layer((byte) (directStencil ? layer : 0));
                    long pass = SDL_BeginGPURenderPass(cb, null, target);
                    if (pass == 0) throw new IllegalStateException("Failed to begin depth mipmap pass: " + SDLError.SDL_GetError());
                    SDL_BindGPUGraphicsPipeline(pass, depthPipeline);
                    SDL_BindGPUFragmentSamplers(pass, 0, binding.texture(scratchLevels[offset - 1]));
                    SDL_DrawGPUPrimitives(pass, 3, 1, 0, 0);
                    if (hasStencil) {
                        for (int i = 0; i < Byte.SIZE; i++) {
                            int bit = 1 << i;
                            SDL_BindGPUGraphicsPipeline(pass, stencilPipelines[i]);
                            SDL_BindGPUFragmentSamplers(pass, 0, binding.texture(stencilScratch));
                            SDL_SetGPUStencilReference(pass, (byte) bit);
                            SDL_PushGPUFragmentUniformData(cb, 0, parameters.putInt(0, offset).putInt(4, bit));
                            SDL_DrawGPUPrimitives(pass, 3, 1, 0, 0);
                        }
                    }
                    SDL_EndGPURenderPass(pass);
                    from.texture(scratchLevels[offset]).layer(0).mip_level(0);
                    to.texture(texture).layer(layer).mip_level(base + offset);
                    copy(cb, directStencil ? to : from, directStencil ? from : to,
                        PixelOps.mipLevelSize(width, offset), PixelOps.mipLevelSize(height, offset));
                }
            }
        } finally {
            FullscreenPass.markStateClobbered(state);
            state.lastPushedProgramFs = -1;
        }
    }

    private void prepareScratch(int format, int width, int height, int levels, boolean hasStencil) {
        if (scratchFormat == format && scratchWidth == width && scratchHeight == height && scratchLevels.length >= levels) return;
        shutdown();
        scratchLevels = new long[levels];
        try {
            for (int i = 0; i < levels; i++) {
                scratchLevels[i] = resources.createScratchTexture(format, PixelOps.mipLevelSize(width, i), PixelOps.mipLevelSize(height, i),
                    SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET | SDL_GPU_TEXTUREUSAGE_SAMPLER);
            }
            if (hasStencil) stencilScratch = resources.createScratchTexture(SDL_GPU_TEXTUREFORMAT_R8_UNORM, width, height,
                SDL_GPU_TEXTUREUSAGE_COLOR_TARGET | SDL_GPU_TEXTUREUSAGE_SAMPLER);
            scratchFormat = format;
            scratchWidth = width;
            scratchHeight = height;
        } catch (RuntimeException e) {
            shutdown();
            throw e;
        }
    }

    public synchronized void shutdown() {
        for (long level : scratchLevels) resources.releaseTextureHandle(level);
        resources.releaseTextureHandle(stencilScratch);
        scratchLevels = new long[0];
        stencilScratch = 0;
    }

    public static void copyLevel(long cb, long texture, int level, int layer, long destination, int width, int height) {
        try (var stack = MemoryStack.stackPush()) {
            var from = SDL_GPUTextureLocation.calloc(stack).texture(texture).layer(layer).mip_level(level);
            var to = SDL_GPUTextureLocation.calloc(stack).texture(destination);
            copy(cb, from, to, width, height);
        }
    }

    private static void copy(long cb, SDL_GPUTextureLocation from, SDL_GPUTextureLocation to, int width, int height) {
        long pass = SDL_BeginGPUCopyPass(cb);
        if (pass == 0) throw new IllegalStateException("Failed to begin depth mipmap copy: " + SDLError.SDL_GetError());
        SDL_CopyGPUTextureToTexture(pass, from, to, width, height, 1, false);
        SDL_EndGPUCopyPass(pass);
    }

    private long pipeline(int format, int bit) {
        long key = Hashing.fmix64(Hashing.fmix64(PIPELINE_KEY, format), bit);
        long handle = pipelines.getOrBuild(key, () -> {
            long shader = (bit == 0 ? depthFragment : stencilFragment).shader();
            if (shader == 0) return 0L;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var state = SDL_GPUDepthStencilState.calloc(stack).compare_op(SDL_GPU_COMPAREOP_ALWAYS)
                    .enable_depth_test(bit == 0).enable_depth_write(bit == 0);
                if (bit != 0) {
                    state.enable_stencil_test(true).write_mask((byte) bit);
                    state.front_stencil_state().compare_op(SDL_GPU_COMPAREOP_ALWAYS).fail_op(SDL_GPU_STENCILOP_KEEP)
                        .depth_fail_op(SDL_GPU_STENCILOP_KEEP).pass_op(SDL_GPU_STENCILOP_REPLACE);
                    state.back_stencil_state().set(state.front_stencil_state());
                }
                return fullscreen.createPipeline(pipelines, stack, shader, null, 0, state, format, "depth mipmap");
            }
        });
        if (handle == 0) throw new IllegalStateException("Failed to create depth mipmap pipeline for SDL format " + format);
        return handle;
    }
}
