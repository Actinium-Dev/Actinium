package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.AttachmentClear;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PackedIntegerCopy;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDL_GPUBlitInfo;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_BlitGPUTexture;
import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUTextureToTexture;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FILTER_LINEAR;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FILTER_NEAREST;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_NONE;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;

public final class TextureOps {
    private final Device device;
    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final FBOClearTracker fboClearTracker;
    private IntConsumer mipmapGenerator;
    private IntConsumer sampledRangeChanged;

    public void setSampledRangeChanged(IntConsumer changed) {
        sampledRangeChanged = changed;
    }

    private void updateSampledRange(ContextState st, int glId, int pname) {
        if (pname == GL12.GL_TEXTURE_MAX_LEVEL || pname == GL12.GL_TEXTURE_BASE_LEVEL || pname == GL43.GL_DEPTH_STENCIL_TEXTURE_MODE) {
            st.samplerBindGen++;
            sampledRangeChanged.accept(glId);
        }
    }
    private ByteBuffer readbackStaging;
    private long readbackStagingAddress;

    public TextureOps(Device device, FrameManager frameManager, ResourceManager resourceManager, FBOClearTracker fboClearTracker) {
        this.device = device;
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.fboClearTracker = fboClearTracker;
    }

    public void releaseTextureForRealloc(ContextState st, int glId) {
        clearPendingMipGen(glId);
        fboClearTracker.scrubPendingClearsForTexture(st, glId);
        resourceManager.releaseTextureHandleForRealloc(glId);
    }

    public boolean uploadTextureRegion(ContextState st, int glId, ResourceManager.TextureMeta meta, long texHandle, ByteBuffer src, int x, int y, int w, int h, int level, int srcFormat, int srcType) {
        if (frameManager.frame().pendingMipGen.contains(glId)) {
            finishPendingMipGen(glId);
            meta = resourceManager.getTextureMeta(glId);
            texHandle = resourceManager.getTextureHandle(glId);
        }
        if (meta == null || level >= meta.levels()) return false;
        if (src == null || texHandle == 0 || frameManager.getCommandBuffer() == 0) return false;
        final boolean clearResolved = fboClearTracker.resolvePendingClearBeforeUpload(st, texHandle, meta, level, x, y, w, h);
        final boolean defer = !clearResolved && resourceManager.shouldDeferTextureUpload(st, glId, texHandle);
        final long cp = defer ? 0L : frameManager.ensureCopyPass();
        if (!defer && cp == 0) return false;
        final ByteBuffer prepped = st.pixelUploads.prepare(srcFormat, srcType, meta, src, w, h, 1, false, st.pixelStore);
        try {
            final boolean handled = defer && resourceManager.enqueueDeferredTextureUpload(st, prepped, texHandle, x, y, w, h, level);
            if (!handled) {
                final long inlineCp = (cp != 0) ? cp : frameManager.ensureCopyPass();
                if (inlineCp == 0) return false;
                resourceManager.uploadToTexture(inlineCp, prepped, texHandle, x, y, w, h, level);
            }
        } finally {
            st.pixelUploads.release(prepped, src);
        }
        trackMipUploadForTexture(glId, level, meta.levels());
        return true;
    }

    public void texParameteri(ContextState st, int pname, int param, int glId) {
        if (glId == 0) return;
        finishPendingMipGen(glId);
        final TextureSamplerState ss = resourceManager.getOrCreateTexSamplerState(glId);
        if (ss.invalidate(ss.seti(pname, param))) st.samplerBindGen++;
        updateSampledRange(st, glId, pname);
    }

    public void texParameterf(ContextState st, int pname, float param, int glId) {
        if (glId == 0) return;
        finishPendingMipGen(glId);
        final TextureSamplerState ss = resourceManager.getOrCreateTexSamplerState(glId);
        if (ss.invalidate(ss.setf(pname, param))) st.samplerBindGen++;
        updateSampledRange(st, glId, pname);
    }

    /// requires a flush + submit to not read stale data
    public void readbackTexture(long texHandle, int x, int y, int w, int h, int level, ByteBuffer output) {
        if (texHandle == 0 || output == null) return;

        final long cb = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (cb == 0) return;
        resourceManager.downloadFromTexture(cb, texHandle, x, y, w, h, level, output);
    }

    public long ensureReadbackStaging(long bytes) {
        if (bytes > Integer.MAX_VALUE) throw new IllegalArgumentException("readback of " + bytes + " bytes exceeds the staging limit");
        if (readbackStaging == null || readbackStaging.capacity() < bytes) {
            if (readbackStaging != null) MemoryUtilities.memFree(readbackStaging);
            readbackStaging = MemoryUtilities.memAlloc((int) Math.max(bytes, 64 * 1024));
            readbackStagingAddress = MemoryUtilities.memAddress(readbackStaging);
        }
        return readbackStagingAddress;
    }

    public ByteBuffer readbackStagingRegion(int offset, int size) {
        readbackStaging.limit(offset + size);
        readbackStaging.position(offset);
        return readbackStaging;
    }

    public void readbackTextureToStaging(long texHandle, int x, int y, int w, int h, int level, int offset, int size) {
        readbackTexture(texHandle, x, y, w, h, level, readbackStagingRegion(offset, size));
        readbackStaging.clear();
    }

    public void shutdown() {
        if (readbackStaging != null) {
            MemoryUtilities.memFree(readbackStaging);
            readbackStaging = null;
            readbackStagingAddress = 0L;
        }
    }

    public int colorReadBufferIndex(ContextState st, int framebuffer) {
        if (framebuffer == st.defaultFboId) return st.defaultReadBuffer == GL11.GL_NONE ? -1 : 0;
        final FboState fbo = resourceManager.getFbo(framebuffer);
        return fbo == null ? -1 : fbo.readBufferIndex;
    }

    public static boolean validColorCopy(FboState src, int readBufferIndex, int dstGlFormat, int dstSdlFormat) {
        if (readBufferIndex < 0) return false;
        if (dstGlFormat == GL33.GL_RGB10_A2UI) {
            return src != null && PixelOps.isSdlFormatInteger(src.colorFormats[readBufferIndex]);
        }
        return src == null || src.colorGlFormats[readBufferIndex] != GL33.GL_RGB10_A2UI
            || PixelOps.isSdlFormatInteger(dstSdlFormat);
    }

    public void copyTexSubImageImpl(ContextState st, AttachmentClear clear, PackedIntegerCopy packedCopy, int destGlId, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        if (destGlId == 0) return;
        final long destTex = resourceManager.getTextureHandle(destGlId);
        if (destTex == 0) return;

        final ResourceManager.TextureMeta destMeta = resourceManager.getTextureMeta(destGlId);
        if (destMeta == null) throw new IllegalStateException("Missing texture metadata for copy target " + destGlId);
        final boolean isDepthDest = PixelOps.isDepthFormat(destMeta.sdlFormat());
        final int readBufferIndex = colorReadBufferIndex(st, st.boundReadFboId);
        final FboState fbo = st.boundReadFboId == 0 ? null : resourceManager.getFbo(st.boundReadFboId);
        if (!isDepthDest && !validColorCopy(fbo, readBufferIndex, destMeta.glFormat(), destMeta.sdlFormat())) {
            st.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }

        if (st.boundReadFboId == 0) {
            if (!isDepthDest) copyFromDefaultFramebuffer(st, clear, destMeta, destTex, level, xoffset, yoffset, x, y, width, height);
            return;
        }

        if (fbo == null) return;

        final long srcTex = isDepthDest ? fbo.depthTexture : fbo.colorTextures[readBufferIndex];
        if (srcTex == 0) return;

        final int srcGlId = isDepthDest ? fbo.depthGlId : fbo.colorGlIds[readBufferIndex];
        final int srcLevel = isDepthDest ? fbo.depthLevel : fbo.colorLevels[readBufferIndex];
        final ResourceManager.TextureMeta srcMeta = srcGlId != 0 ? resourceManager.getTextureMeta(srcGlId) : null;
        final long clip = CopyRectClip.clipCopyRect(x, y, xoffset, yoffset, width, height, srcMeta != null ? levelWidth(srcMeta, srcLevel) : fbo.width, srcMeta != null ? levelHeight(srcMeta, srcLevel) : fbo.height, levelWidth(destMeta, level), levelHeight(destMeta, level));
        if (clip == CopyRectClip.EMPTY) return;
        final int sx = CopyRectClip.srcX(clip);
        final int sy = CopyRectClip.srcY(clip);
        final int dx = CopyRectClip.dstX(clip, x, xoffset);
        final int dy = CopyRectClip.dstY(clip, y, yoffset);
        final int w = CopyRectClip.width(clip);
        final int h = CopyRectClip.height(clip);

        if (!isDepthDest && PackedIntegerCopy.needsConversion(srcMeta, destMeta)) {
            packedCopy.copy(st, srcMeta, srcTex, srcLevel, sx, sy, w, h,
                destMeta, destGlId, level, dx, dy, w, h, false, false, false);
            return;
        }
        fboClearTracker.materializePendingClearForTexture(st, srcTex);
        fboClearTracker.resolveDestinationForWrite(st, destTex, destMeta, level, dx, dy, 0, w, h, true);

        if (isDepthDest || (srcMeta != null && srcMeta.sdlFormat() == destMeta.sdlFormat())) {
            copyTexture(srcTex, srcLevel, sx, sy, destTex, level, dx, dy, w, h);
        } else {
            blitTexture(srcTex, srcLevel, sx, sy, w, h, destTex, level, dx, dy, w, h, GL11.GL_NEAREST);
        }
        restoreCopiedAlpha(st, clear, srcMeta, destMeta, destTex, level, dx, dy, w, h);
    }

    public static void restoreCopiedAlpha(ContextState st, AttachmentClear clear, ResourceManager.TextureMeta src,
        ResourceManager.TextureMeta dst, long handle, int level, int x, int y, int width, int height) {
        if (dst != null && dst.hasImplicitAlpha() && (src == null || !src.hasImplicitAlpha())) {
            clear.restoreAlpha(st, handle, dst.sdlFormat(), level, levelWidth(dst, level), levelHeight(dst, level), x, y, width, height);
        }
    }

    public static int levelWidth(ResourceManager.TextureMeta meta, int level) {
        return meta != null ? PixelOps.mipLevelSize(meta.width(), level) : 0;
    }

    public static int levelHeight(ResourceManager.TextureMeta meta, int level) {
        return meta != null ? PixelOps.mipLevelSize(meta.height(), level) : 0;
    }

    private void copyFromDefaultFramebuffer(ContextState st, AttachmentClear clear, ResourceManager.TextureMeta destMeta, long destTex, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        final long srcTex = frameManager.getFbo0Texture();
        if (srcTex == 0) return;
        final int srcFullW = frameManager.getFbo0Width();
        final int srcFullH = frameManager.getFbo0Height();
        if (srcFullW <= 0 || srcFullH <= 0) return;

        final long clip = CopyRectClip.clipCopyRect(x, y, xoffset, yoffset, width, height, srcFullW, srcFullH, levelWidth(destMeta, level), levelHeight(destMeta, level));
        if (clip == CopyRectClip.EMPTY) return;
        final int sx = CopyRectClip.srcX(clip);
        final int sy = CopyRectClip.srcY(clip);
        final int dx = CopyRectClip.dstX(clip, x, xoffset);
        final int dy = CopyRectClip.dstY(clip, y, yoffset);
        final int w = CopyRectClip.width(clip);
        final int h = CopyRectClip.height(clip);

        if (st.pendingSwapchainClear || st.pendingSwapchainDepthClear || st.pendingSwapchainStencilClear) {
            frameManager.ensureFbo0RenderPass(frameManager.frame(), st);
        }
        fboClearTracker.resolveDestinationForWrite(st, destTex, destMeta, level, dx, dy, 0, w, h, true);

        blitTexture(srcTex, 0, sx, srcFullH - sy - h, w, h, destTex, level, dx, dy, w, h, GL11.GL_NEAREST, SDL_FLIP_VERTICAL);
        restoreCopiedAlpha(st, clear, null, destMeta, destTex, level, dx, dy, w, h);
    }

    public static boolean canCopyInsteadOfBlit(ResourceManager.TextureMeta src, ResourceManager.TextureMeta dst, int srcW, int srcH, int dstW, int dstH) {
        return src != null && dst != null && src.sdlFormat() == dst.sdlFormat() && !PackedIntegerCopy.needsConversion(src, dst)
            && srcW > 0 && srcH > 0 && srcW == dstW && srcH == dstH;
    }

    public void copyTexture(long srcTex, int srcLevel, int srcX, int srcY, long dstTex, int dstLevel, int dstX, int dstY, int w, int h) {
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        resourceManager.flushBatchedUploads(cp);
        copyTexture(resourceManager, cp, srcTex, srcLevel, srcX, srcY, dstTex, dstLevel, dstX, dstY, w, h);
    }

    public static void copyTexture(ResourceManager resourceManager, long cp, long srcTex, int srcLevel, int srcX, int srcY, long dstTex, int dstLevel, int dstX, int dstY, int w, int h) {
        if (cp == 0) return;
        try (var stack = MemoryStack.stackPush()) {
            final var src = SDL_GPUTextureLocation.calloc(stack).texture(srcTex).mip_level(srcLevel).x(srcX).y(srcY);
            final var dst = SDL_GPUTextureLocation.calloc(stack).texture(dstTex).mip_level(dstLevel).x(dstX).y(dstY);
            SDL_CopyGPUTextureToTexture(cp, src, dst, w, h, 1, false);
            resourceManager.markTextureUsed(srcTex);
            resourceManager.markTextureWritten(dstTex);
        }
    }

    public void blitTexture(long srcTex, int srcLevel, int srcX, int srcY, int srcW, int srcH, long dstTex, int dstLevel, int dstX, int dstY, int dstW, int dstH, int glFilter) {
        blitTexture(srcTex, srcLevel, srcX, srcY, srcW, srcH, dstTex, dstLevel, dstX, dstY, dstW, dstH, glFilter, SDL_FLIP_NONE);
    }

    public void blitTexture(long srcTex, int srcLevel, int srcX, int srcY, int srcW, int srcH, long dstTex, int dstLevel, int dstX, int dstY, int dstW, int dstH, int glFilter, int flipMode) {
        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COPY);
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) return;

        try (var stack = MemoryStack.stackPush()) {
            final var info = SDL_GPUBlitInfo.calloc(stack);
            info.source().texture(srcTex).mip_level(srcLevel).x(srcX).y(srcY).w(srcW).h(srcH);
            info.destination().texture(dstTex).mip_level(dstLevel).x(dstX).y(dstY).w(dstW).h(dstH);
            info.filter(glFilter == GL11.GL_LINEAR ? SDL_GPU_FILTER_LINEAR : SDL_GPU_FILTER_NEAREST);
            info.flip_mode(flipMode);
            frameManager.noteBlit();
            SDL_BlitGPUTexture(cb, info);
            resourceManager.markTextureUsed(srcTex);
            resourceManager.markTextureWritten(dstTex);
        }
    }

    public void setMipmapGenerator(IntConsumer generator) {
        mipmapGenerator = generator;
    }

    public void trackMipUploadForTexture(int glId, int level, int levels) {
        final TextureSamplerState state = resourceManager.getTexSamplerState(glId);
        if (state != null && state.generateMipmap && level == state.baseLevel && level < levels) {
            frameManager.frame().pendingMipGen.add(glId);
            if (frameManager.isFrameActive() && mipmapGenerator != null) mipmapGenerator.accept(glId);
        }
    }

    public void clearPendingMipGen(int glId) {
        frameManager.frame().pendingMipGen.remove(glId);
    }

    public void finishPendingMipGen(int glId) {
        if (frameManager.frame().pendingMipGen.contains(glId)) mipmapGenerator.accept(glId);
    }

    public void drainPendingMipGen() {
        final FrameManager.FrameState f = frameManager.frame();
        if (f.pendingMipGen.isEmpty()) return;
        final int[] glIds = f.pendingMipGen.toIntArray();
        for (int glId : glIds) {
            mipmapGenerator.accept(glId);
        }
    }
}
