package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.MovedSamplerConversion;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R32_FLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COLOR_TARGET;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;

/**
 * Provides storage-read views of sampled textures for graphics and compute.
 * Vulkan requires separate layouts for sampler and storage access. Depth and sRGB sources that cannot be copied
 * to a storage texture are converted to R32F or RGBA16F.
 */
public final class MovedSamplerCopies {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final int UNUSED_FRAMES_BEFORE_RELEASE = 8;

    private static final class Copy {
        final long texture;
        final ResourceManager.TextureMeta meta;
        final int convertedFormat;
        FrameState readFrame;
        long readPass = -1;
        long writeVersion = -1;
        long lastUsedFrame;

        Copy(long texture, ResourceManager.TextureMeta meta, int convertedFormat) {
            this.texture = texture;
            this.meta = meta;
            this.convertedFormat = convertedFormat;
        }
    }

    private final Device device;
    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final MovedSamplerConversion conversion;
    private final SampledTextureViews views;
    private final Long2ObjectOpenHashMap<Copy> bySource = new Long2ObjectOpenHashMap<>();
    private final LongArrayList stale = new LongArrayList();
    private long frameNumber;

    public MovedSamplerCopies(Device device, FrameManager frameManager, ResourceManager resourceManager, MovedSamplerConversion conversion, SampledTextureViews views) {
        this.views = views;
        this.device = device;
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.conversion = conversion;
    }

    public void prepare(ContextState st, FrameState f, boolean keepsOpenPass) {
        if (!device.isVulkan()) return;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked || (!prog.hasReadMovedSamplers && prog.allImageNames.isEmpty())) return;
        final long writeGen = resourceManager.textureWriteGeneration();
        if (keepsOpenPass && st.lastPreparedMovedSamplerPass == f.renderPassGeneration
            && st.lastPreparedMovedSamplerProgram == prog
            && st.lastPreparedMovedSamplerWriteGen == writeGen
            && bindingsMatch(st, prog, false, st.lastPreparedVertexMovedSamplerTextures)
            && bindingsMatch(st, prog, true, st.lastPreparedFragmentMovedSamplerTextures)
            && st.lastPreparedMovedSamplerUnitsGen == prog.samplerUnitsGeneration) return;
        synchronized (this) {
            if (!refresh(st, f, prog, keepsOpenPass)) return;
        }
        st.lastPreparedMovedSamplerProgram = prog;
        snapshotBindings(st, prog, false, st.lastPreparedVertexMovedSamplerTextures);
        snapshotBindings(st, prog, true, st.lastPreparedFragmentMovedSamplerTextures);
        st.lastPreparedMovedSamplerUnitsGen = prog.samplerUnitsGeneration;
        st.lastPreparedMovedSamplerWriteGen = writeGen;
        st.lastPreparedMovedSamplerPass = f.renderPassGeneration;
    }

    private static boolean bindingsMatch(ContextState st, ShaderManager.ProgramObject prog, boolean fragment, int[] textures) {
        final int count = (fragment ? prog.fragmentImageNames : prog.vertexImageNames).size();
        for (int i = 0; i < count; i++) {
            if (textures[i] != SamplerLookup.imageSlotTexture(st, prog, fragment, i)) return false;
        }
        return true;
    }

    private static void snapshotBindings(ContextState st, ShaderManager.ProgramObject prog, boolean fragment, int[] textures) {
        final int count = (fragment ? prog.fragmentImageNames : prog.vertexImageNames).size();
        for (int i = 0; i < count; i++) textures[i] = SamplerLookup.imageSlotTexture(st, prog, fragment, i);
    }

    public synchronized long prepareComputeTexture(ContextState st, int texture, FBOClearTracker clears) {
        final long original = resourceManager.getTextureHandle(texture);
        if (original == 0) return 0;
        if (st.pendingColorTextures.contains(original) || st.pendingDepthTextures.contains(original)
            || st.pendingStencilTextures.contains(original)) {
            frameManager.endCopyPassIfActive();
            clears.materializePendingClearForTexture(st, original);
            resourceManager.markTextureWritten(original);
        }
        views.prepare(st, texture);
        final long source = views.handle(texture);
        final ResourceManager.TextureMeta meta = views.sampledMeta(texture);
        final Copy copy = copyFor(source, meta);
        if (copy == null || !refreshCopy(st, source, copy)) {
            throw new IllegalArgumentException("Could not prepare compute sampler copy for texture " + texture);
        }
        copy.lastUsedFrame = frameNumber;
        return copy.texture;
    }

    private boolean refresh(ContextState st, FrameState f, ShaderManager.ProgramObject prog, boolean keepsOpenPass) {
        stale.clear();
        collectStale(st, f, prog, false, keepsOpenPass);
        collectStale(st, f, prog, true, keepsOpenPass);
        final var staleSize = stale.size();
        final var staleArray = stale.elements();
        for (int i = 0; i < staleSize; i++) {
            final long source = staleArray[i];
            final Copy copy = bySource.get(source);
            if (copy == null) continue;
            if (!refreshCopy(st, source, copy)) return false;
        }
        return true;
    }

    private boolean refreshCopy(ContextState st, long source, Copy copy) {
        final long version = resourceManager.textureWriteVersion(source);
        if (copy.writeVersion == version) return true;
        final ResourceManager.TextureMeta m = copy.meta;
        final boolean refreshed = copy.convertedFormat == 0
            ? resourceManager.copyAllMips(source, copy.texture, m.glTarget(), m.width(), m.height(), m.depth(), m.levels())
            : conversion.convert(st, source, copy.texture, copy.convertedFormat, m.width(), m.height(), m.levels());
        if (refreshed) copy.writeVersion = version;
        return refreshed;
    }

    private void collectStale(ContextState st, FrameState f, ShaderManager.ProgramObject prog, boolean fragment, boolean keepsOpenPass) {
        final boolean[] moved = fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler;
        for (int slot = 0; slot < moved.length; slot++) {
            final int glTexId = SamplerLookup.imageSlotTexture(st, prog, fragment, slot);
            if (glTexId == 0) continue;
            final ResourceManager.TextureMeta meta = moved[slot] ? views.sampledMeta(glTexId) : resourceManager.getTextureMeta(glTexId);
            if (!readThroughCopy(meta)) continue;
            final long source = moved[slot] ? views.handle(glTexId) : resourceManager.getTextureHandle(glTexId);
            if (source == 0 || stale.contains(source)) continue;
            final Copy copy = copyFor(source, meta);
            if (copy == null) continue;
            copy.lastUsedFrame = frameNumber;
            final boolean readByOpenPass = keepsOpenPass && f.renderPass != 0 && copy.readFrame == f && copy.readPass == f.renderPassGeneration;
            if (!readByOpenPass) {
                final long writeVersion = resourceManager.textureWriteVersion(source);
                if (copy.writeVersion != writeVersion) {
                    stale.add(source);
                }
            }
        }
    }

    private static boolean readThroughCopy(ResourceManager.TextureMeta meta) {
        return meta != null && (meta.usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER) != 0;
    }

    private Copy copyFor(long source, ResourceManager.TextureMeta meta) {
        Copy copy = bySource.get(source);
        if (copy != null && copy.meta.equals(meta)) return copy;
        if (copy != null) {
            resourceManager.stopTrackingTextureWrites(source);
            resourceManager.releaseTextureDeferred(copy.texture);
        }
        int convertedFormat = 0;
        long texture = resourceManager.createStorageReadTexture(meta, meta.sdlFormat(), SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ);
        if (texture == 0 && meta.glTarget() == GL11.GL_TEXTURE_2D) {
            convertedFormat = PixelOps.isDepthFormat(meta.sdlFormat()) ? SDL_GPU_TEXTUREFORMAT_R32_FLOAT : SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT;
            texture = resourceManager.createStorageReadTexture(meta, convertedFormat,
                SDL_GPU_TEXTUREUSAGE_COLOR_TARGET | SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ);
        }
        if (texture == 0) {
            bySource.remove(source);
            LOG.error("SDL_GPU cannot create a storage read copy of format 0x{} (GL target 0x{})",
                Integer.toHexString(meta.sdlFormat()), Integer.toHexString(meta.glTarget()));
            return null;
        }
        copy = new Copy(texture, meta, convertedFormat);
        bySource.put(source, copy);
        resourceManager.trackTextureWrites(source);
        return copy;
    }

    public long textureFor(long source, int glTexId, boolean movedSampler) {
        if (movedSampler) source = views.handle(glTexId);
        if (!device.isVulkan()) return source;
        synchronized (this) {
            final Copy copy = bySource.get(source);
            if (copy == null) return readThroughCopy(resourceManager.getTextureMeta(glTexId)) ? 0 : source;
            if (copy.writeVersion == -1) return 0;
            final FrameState f = frameManager.frame();
            copy.readFrame = f;
            copy.readPass = f.renderPassGeneration;
            return copy.texture;
        }
    }

    public synchronized void releaseCopyOf(long source) {
        final Copy copy = bySource.remove(source);
        if (copy != null) {
            resourceManager.stopTrackingTextureWrites(source);
            resourceManager.releaseTextureDeferred(copy.texture);
        }
    }

    public synchronized void releaseUnused() {
        frameNumber++;
        if (bySource.isEmpty()) return;
        for (var it = FastutilIterators.fastIterator(bySource); it.hasNext(); ) {
            final Long2ObjectMap.Entry<Copy> e = it.next();
            if (frameNumber - e.getValue().lastUsedFrame > UNUSED_FRAMES_BEFORE_RELEASE) {
                resourceManager.stopTrackingTextureWrites(e.getLongKey());
                resourceManager.releaseTextureDeferred(e.getValue().texture);
                it.remove();
            }
        }
    }

    public synchronized void releaseAll() {
        for (var it = FastutilIterators.fastIterator(bySource); it.hasNext(); ) {
            final Long2ObjectMap.Entry<Copy> e = it.next();
            resourceManager.stopTrackingTextureWrites(e.getLongKey());
            resourceManager.releaseTextureHandle(e.getValue().texture);
        }
        bySource.clear();
    }
}
