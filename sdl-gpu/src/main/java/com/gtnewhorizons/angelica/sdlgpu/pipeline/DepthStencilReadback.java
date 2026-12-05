package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.util.MemoryAccess;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUColorTargetDescription;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.sdl.SDL_GPUDepthStencilTargetInfo;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.LongSupplier;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryStack.stackPush;

public final class DepthStencilReadback {

    private static final String DEPTH_FRAGMENT_SOURCE = "angelica:sdlgpu/readback_depth.fsh";
    private static final String STENCIL_FRAGMENT_SOURCE = "angelica:sdlgpu/readback_stencil.fsh";
    private static final long KEY_SEED = 0x3C6EF372A54FF53AL;
    private static final int STENCIL_BITS = 8;
    private static final int DEPTH_TARGET_FORMAT = SDL_GPU_TEXTUREFORMAT_R32_FLOAT;
    private static final int STENCIL_TARGET_FORMAT = SDL_GPU_TEXTUREFORMAT_R8_UNORM;

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final PipelineStore pipelineStore;
    private final FBOClearTracker fboClearTracker;
    private final FullscreenPass fullscreen;

    private final FullscreenPass.Fragment depthFragment;
    private final FullscreenPass.Fragment stencilFragment;
    private final FullscreenPass.Fragment stencilIntegerFragment;

    private long depthPipeline;
    private final long[] stencilPipelines = new long[STENCIL_BITS];
    private int stencilPipelinesFormat;

    private final Builder builder = new Builder();
    private int buildBit;
    private int buildDepthFormat;

    public DepthStencilReadback(FrameManager frameManager, ResourceManager resourceManager, PipelineStore pipelineStore, FullscreenPass fullscreen, FBOClearTracker fboClearTracker) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.pipelineStore = pipelineStore;
        this.fboClearTracker = fboClearTracker;
        this.fullscreen = fullscreen;
        depthFragment = fullscreen.fragment(DEPTH_FRAGMENT_SOURCE, 16);
        stencilFragment = fullscreen.fragment(STENCIL_FRAGMENT_SOURCE, 16);
        stencilIntegerFragment = fullscreen.fragment("angelica:sdlgpu/stencil_uint.fsh", -1);
    }

    private final class Builder implements LongSupplier {
        @Override public long getAsLong() { return buildBit < 0 ? createDepthPipeline() : createStencilPipeline(buildBit, buildDepthFormat); }
    }

    public long renderDepth(ContextState st, long depthTexture, int level, int width, int height) {
        final FrameState f = frameManager.frame();
        if (!canRender(f, depthTexture, width, height)) return 0L;
        if (depthTexture == resourceManager.getSwapchainDepthStencil() && !resourceManager.isSwapchainDepthStencilSampleable()) return 0L;
        final long pipeline = getDepthPipeline();
        final long sampler = fullscreen.getNearestSampler();
        if (pipeline == 0L || sampler == 0L) return 0L;
        applyPendingClears(st, f, depthTexture);
        final long scratch = ensureDepthScratch(st, width, height);

        frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_READBACK);
        try (MemoryStack stack = stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer color = colorTarget(stack, scratch, SDL_GPU_LOADOP_DONT_CARE);
            final long rp = frameManager.beginRenderPass(color, null);
            SDL_BindGPUGraphicsPipeline(rp, pipeline);
            FullscreenPass.setViewport(rp, st, width, height, 0f);
            FullscreenPass.setScissor(rp, st, 0, 0, width, height);
            final SDL_GPUTextureSamplerBinding.Buffer binding = SDL_GPUTextureSamplerBinding.calloc(1, stack);
            binding.get(0).texture(depthTexture).sampler(sampler);
            SDL_BindGPUFragmentSamplers(rp, 0, binding);
            SDL_PushGPUFragmentUniformData(f.commandBuffer, 0, stack.calloc(16).putInt(0, level));
            SDL_DrawGPUPrimitives(rp, 3, 1, 0, 0);
            frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_READBACK);
        }
        FullscreenPass.markStateClobbered(st);
        st.lastPushedProgramFs = -1;
        return scratch;
    }

    public long renderStencil(ContextState st, long depthStencilTexture, int depthSdlFormat, int level, int width, int height) {
        final FrameState f = frameManager.frame();
        if (!canRender(f, depthStencilTexture, width, height)) return 0L;
        applyPendingClears(st, f, depthStencilTexture);
        final long scratch = ensureStencilScratch(st, width, height);

        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_READBACK);
        if (level == 0 || !resourceManager.copiesStencilMipPlane()) {
            encodeStencil(f.commandBuffer, depthStencilTexture, depthSdlFormat, level, 0, scratch);
        } else {
            long source = resourceManager.createScratchTexture(depthSdlFormat, width, height, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
            try {
                DepthMipmapPass.copyLevel(f.commandBuffer, depthStencilTexture, level, 0, source, width, height);
                encodeStencil(f.commandBuffer, source, depthSdlFormat, 0, 0, scratch);
            } finally {
                resourceManager.releaseTextureHandle(source);
            }
        }
        FullscreenPass.markStateClobbered(st);
        st.lastPushedProgramFs = -1;
        return scratch;
    }

    synchronized void encodeStencil(long cb, long depthStencilTexture, int format, int level, int layer, long scratch) {
        if (!ensureStencilPipelines(format)) throw new IllegalStateException("Failed to create SDL stencil extraction pipelines");
        try (MemoryStack stack = stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer color = colorTarget(stack, scratch, SDL_GPU_LOADOP_CLEAR);
            final SDL_GPUDepthStencilTargetInfo ds = SDL_GPUDepthStencilTargetInfo.calloc(stack);
            final long dsAddr = ds.address();
            MemoryAccess.putAddress(dsAddr + SDL_GPUDepthStencilTargetInfo.TEXTURE, depthStencilTexture);
            ds.mip_level((byte) level).layer((byte) layer);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.LOAD_OP, SDL_GPU_LOADOP_LOAD);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_LOAD_OP, SDL_GPU_LOADOP_LOAD);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_STORE_OP, SDL_GPU_STOREOP_STORE);

            final long rp = SDL_BeginGPURenderPass(cb, color, ds);
            if (rp == 0) throw new IllegalStateException("Failed to begin SDL stencil extraction pass");
            final ByteBuffer bitValue = stack.calloc(16);
            for (int b = 0; b < STENCIL_BITS; b++) {
                SDL_BindGPUGraphicsPipeline(rp, stencilPipelines[b]);
                SDL_SetGPUStencilReference(rp, (byte) (1 << b));
                bitValue.putFloat(0, (1 << b) / 255.0f);
                SDL_PushGPUFragmentUniformData(cb, 0, bitValue);
                SDL_DrawGPUPrimitives(rp, 3, 1, 0, 0);
            }
            SDL_EndGPURenderPass(rp);
        }
    }

    public void sampleStencilLevel(ContextState st, long source, ResourceManager.TextureMeta meta, int level, int layer,
                                   long target, int targetLevel, int width, int height) {
        final long cb = frameManager.getCommandBuffer();
        final long encoded = ensureStencilScratch(st, width, height);
        if (resourceManager.copiesStencilMipPlane() && (level != 0 || layer != 0)) {
            long isolated = resourceManager.createScratchTexture(meta.sdlFormat(), width, height, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
            try {
                DepthMipmapPass.copyLevel(cb, source, level, layer, isolated, width, height);
                encodeStencil(cb, isolated, meta.sdlFormat(), 0, 0, encoded);
            } finally {
                resourceManager.releaseTextureHandle(isolated);
            }
        } else {
            encodeStencil(cb, source, meta.sdlFormat(), level, layer, encoded);
        }
        final long pipeline = pipelineStore.getOrBuild(Hashing.fmix64(KEY_SEED, -2), () -> {
            try (MemoryStack stack = stackPush()) {
                var colors = SDL_GPUColorTargetDescription.calloc(1, stack).format(SDL_GPU_TEXTUREFORMAT_R8_UINT);
                return fullscreen.createPipeline(pipelineStore, stack, stencilIntegerFragment.shader(), colors, 1,
                    SDL_GPUDepthStencilState.calloc(stack).compare_op(SDL_GPU_COMPAREOP_ALWAYS), 0, "stencil sampling");
            }
        });
        if (pipeline == 0) throw new IllegalStateException("Failed to create SDL integer stencil sampling pipeline");
        try (MemoryStack stack = stackPush()) {
            var color = colorTarget(stack, target, SDL_GPU_LOADOP_DONT_CARE).mip_level(targetLevel).layer_or_depth_plane(layer);
            long pass = SDL_BeginGPURenderPass(cb, color, null);
            if (pass == 0) throw new IllegalStateException("Failed to begin SDL integer stencil conversion");
            SDL_BindGPUGraphicsPipeline(pass, pipeline);
            var binding = SDL_GPUTextureSamplerBinding.calloc(1, stack).texture(encoded).sampler(fullscreen.getNearestSampler());
            SDL_BindGPUFragmentSamplers(pass, 0, binding);
            SDL_DrawGPUPrimitives(pass, 3, 1, 0, 0);
            SDL_EndGPURenderPass(pass);
        }
    }

    private static boolean canRender(FrameState f, long texture, int width, int height) {
        return f.frameActive && f.commandBuffer != 0L && texture != 0L && width > 0 && height > 0;
    }

    private void applyPendingClears(ContextState st, FrameState f, long texture) {
        fboClearTracker.materializePendingClearForRead(st, f, texture);
    }

    private static SDL_GPUColorTargetInfo.Buffer colorTarget(MemoryStack stack, long texture, int loadOp) {
        final SDL_GPUColorTargetInfo.Buffer color = SDL_GPUColorTargetInfo.calloc(1, stack);
        final long addr = color.get(0).address();
        MemoryAccess.putAddress(addr + SDL_GPUColorTargetInfo.TEXTURE, texture);
        MemoryAccess.putInt(addr + SDL_GPUColorTargetInfo.LOAD_OP, loadOp);
        MemoryAccess.putInt(addr + SDL_GPUColorTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);
        final long ccAddr = addr + SDL_GPUColorTargetInfo.CLEAR_COLOR;
        MemoryAccess.putFloat(ccAddr + SDL_FColor.R, 0f);
        MemoryAccess.putFloat(ccAddr + SDL_FColor.G, 0f);
        MemoryAccess.putFloat(ccAddr + SDL_FColor.B, 0f);
        MemoryAccess.putFloat(ccAddr + SDL_FColor.A, 0f);
        return color;
    }

    private long ensureDepthScratch(ContextState st, int width, int height) {
        if (st.readbackDepthScratch == 0L || st.readbackDepthScratchWidth != width || st.readbackDepthScratchHeight != height) {
            if (st.readbackDepthScratch != 0L) resourceManager.releaseTextureDeferred(st.readbackDepthScratch);
            st.readbackDepthScratch = resourceManager.createScratchTexture(DEPTH_TARGET_FORMAT, width, height, SDL_GPU_TEXTUREUSAGE_COLOR_TARGET);
            st.readbackDepthScratchWidth = width;
            st.readbackDepthScratchHeight = height;
        }
        return st.readbackDepthScratch;
    }

    private long ensureStencilScratch(ContextState st, int width, int height) {
        if (st.readbackStencilScratch == 0L || st.readbackStencilScratchWidth != width || st.readbackStencilScratchHeight != height) {
            if (st.readbackStencilScratch != 0L) resourceManager.releaseTextureDeferred(st.readbackStencilScratch);
            st.readbackStencilScratch = resourceManager.createScratchTexture(STENCIL_TARGET_FORMAT, width, height, SDL_GPU_TEXTUREUSAGE_COLOR_TARGET | SDL_GPU_TEXTUREUSAGE_SAMPLER);
            st.readbackStencilScratchWidth = width;
            st.readbackStencilScratchHeight = height;
        }
        return st.readbackStencilScratch;
    }

    private long getDepthPipeline() {
        if (depthPipeline != 0L) return depthPipeline;
        if (depthFragment.shader() == 0L) return 0L;
        buildBit = -1;
        buildDepthFormat = 0;
        depthPipeline = pipelineStore.getOrBuild(Hashing.fmix64(KEY_SEED, -1), builder);
        return depthPipeline;
    }

    private boolean ensureStencilPipelines(int depthFormat) {
        if (depthFormat == 0) return false;
        if (stencilPipelinesFormat == depthFormat) return true;
        if (stencilFragment.shader() == 0L) return false;
        buildDepthFormat = depthFormat;
        final long formatKey = Hashing.fmix64(KEY_SEED, depthFormat);
        for (int b = 0; b < STENCIL_BITS; b++) {
            buildBit = b;
            final long pipeline = pipelineStore.getOrBuild(Hashing.fmix64(formatKey, b), builder);
            if (pipeline == 0L) {
                stencilPipelinesFormat = 0;
                return false;
            }
            stencilPipelines[b] = pipeline;
        }
        stencilPipelinesFormat = depthFormat;
        return true;
    }

    private long createDepthPipeline() {
        try (MemoryStack stack = stackPush()) {
            final SDL_GPUColorTargetDescription.Buffer colorDesc = SDL_GPUColorTargetDescription.calloc(1, stack);
            colorDesc.get(0).format(DEPTH_TARGET_FORMAT).blend_state().enable_blend(false);
            final SDL_GPUDepthStencilState depthStencil = SDL_GPUDepthStencilState.calloc(stack)
                .compare_op(SDL_GPU_COMPAREOP_ALWAYS);
            return fullscreen.createPipeline(pipelineStore, stack, depthFragment.shader(), colorDesc, 1, depthStencil, 0, "DepthStencilReadback depth");
        }
    }

    private long createStencilPipeline(int bit, int depthFormat) {
        try (MemoryStack stack = stackPush()) {
            final SDL_GPUColorTargetDescription.Buffer colorDesc = SDL_GPUColorTargetDescription.calloc(1, stack);
            colorDesc.get(0).format(STENCIL_TARGET_FORMAT).blend_state()
                .enable_blend(true)
                .src_color_blendfactor(SDL_GPU_BLENDFACTOR_ONE)
                .dst_color_blendfactor(SDL_GPU_BLENDFACTOR_ONE)
                .color_blend_op(SDL_GPU_BLENDOP_ADD)
                .src_alpha_blendfactor(SDL_GPU_BLENDFACTOR_ONE)
                .dst_alpha_blendfactor(SDL_GPU_BLENDFACTOR_ONE)
                .alpha_blend_op(SDL_GPU_BLENDOP_ADD);
            final SDL_GPUDepthStencilState depthStencil = SDL_GPUDepthStencilState.calloc(stack)
                .enable_depth_test(false)
                .enable_depth_write(false)
                .compare_op(SDL_GPU_COMPAREOP_ALWAYS)
                .enable_stencil_test(true)
                .compare_mask((byte) (1 << bit))
                .write_mask((byte) 0);
            depthStencil.front_stencil_state()
                .fail_op(SDL_GPU_STENCILOP_KEEP)
                .pass_op(SDL_GPU_STENCILOP_KEEP)
                .depth_fail_op(SDL_GPU_STENCILOP_KEEP)
                .compare_op(SDL_GPU_COMPAREOP_EQUAL);
            depthStencil.back_stencil_state()
                .fail_op(SDL_GPU_STENCILOP_KEEP)
                .pass_op(SDL_GPU_STENCILOP_KEEP)
                .depth_fail_op(SDL_GPU_STENCILOP_KEEP)
                .compare_op(SDL_GPU_COMPAREOP_EQUAL);
            return fullscreen.createPipeline(pipelineStore, stack, stencilFragment.shader(), colorDesc, 1, depthStencil, depthFormat, "DepthStencilReadback stencil");
        }
    }

    public void release(ContextState st) {
        if (st.readbackDepthScratch != 0L) resourceManager.releaseTextureHandle(st.readbackDepthScratch);
        st.readbackDepthScratch = 0L;
        st.readbackDepthScratchWidth = 0;
        st.readbackDepthScratchHeight = 0;
        if (st.readbackStencilScratch != 0L) resourceManager.releaseTextureHandle(st.readbackStencilScratch);
        st.readbackStencilScratch = 0L;
        st.readbackStencilScratchWidth = 0;
        st.readbackStencilScratchHeight = 0;
    }

    public void shutdown() {
        depthPipeline = 0L;
        Arrays.fill(stencilPipelines, 0L);
        stencilPipelinesFormat = 0;
    }
}
