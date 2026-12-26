package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerLookup;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeImageAccess;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeImageAccess.Alias;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeImageAccess.ReadAlias;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeImageAccess.SliceWrite;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeAliasVariant;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.system.MemoryStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.lwjgl.sdl.SDLGPU.*;

/** GL image views used by one compute pass. SDL read-only slots expose a whole texture. */
final class ComputeImageBindings {
    private record View(int texture, int mip, int layer, int target) {}
    private enum CopyUse { READ, WRITE, SIZE_ONLY }
    private record Copy(View view, long original, long temporary, int width, int height, int depth, CopyUse use, boolean volume) {}

    private final FrameManager frames;
    private final ResourceManager resources;
    final List<Alias> aliases = new ArrayList<>();
    ComputeAliasVariant variant;
    private final List<Copy> copies = new ArrayList<>();
    private final Int2IntOpenHashMap usage = new Int2IntOpenHashMap();
    private final View[] readers;
    private final View[] writers;
    private final boolean[] sampled;
    final long[] readHandles;
    final long[] writeHandles;
    final int[] writeMips;
    final int[] writeLayers;

    ComputeImageBindings(FrameManager frames, ResourceManager resources, ProgramObject prog) {
        this.frames = frames;
        this.resources = resources;
        final var map = prog.computeBindingMap;
        readers = new View[map.roStorageTextureGlSlots().length];
        writers = new View[map.rwStorageTextureGlSlots().length];
        sampled = new boolean[writers.length];
        readHandles = new long[readers.length];
        writeHandles = new long[writers.length];
        writeMips = new int[writers.length];
        writeLayers = new int[writers.length];
    }

    void prepare(ContextState st, ProgramObject prog, boolean oneGroup, FBOClearTracker clears,
                 long[][] samplerOverrides, MovedSamplerCopies movedSamplerCopies) {
        final var map = prog.computeBindingMap;
        for (int i = 0; i < readers.length; i++) {
            if (SamplerOverflow.isMoved(map.roStorageTextureNames()[i])) continue;
            int unit = unit(prog.imageTextureUnits, map.roStorageTextureNames(), map.roStorageTextureGlSlots(), i, ContextState.MAX_IMAGE_UNITS);
            readers[i] = view(st, unit, map.roStorageTextureTargets()[i], ComputeImageAccess.READ);
            require(readers[i], SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ);
        }
        for (int i = 0; i < writers.length; i++) {
            int unit = unit(prog.imageTextureUnits, map.rwStorageTextureNames(), map.rwStorageTextureGlSlots(), i, ContextState.MAX_IMAGE_UNITS);
            writers[i] = view(st, unit, map.rwStorageTextureTargets()[i], prog.computeImageAccess.access(i));
            final View view = writers[i];
            int flags = SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
            if (view != null && (prog.computeImageAccess.access(i) & ComputeImageAccess.READ) != 0
                && (resources.getTextureMeta(view.texture).usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER) == 0) {
                flags |= SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_SIMULTANEOUS_READ_WRITE;
            }
            require(view, flags);
        }
        for (int i = 0; i < map.samplerNames().length; i++) {
            final int unit = SamplerLookup.computeUnit(prog, map, i);
            trackSampledWriters(st, prog.computeImageAccess, unit, prog.computeSamplerTargets[i], i, oneGroup, false, samplerOverrides);
        }
        for (int i = 0; i < readers.length; i++) {
            if (SamplerOverflow.isMoved(map.roStorageTextureNames()[i])) {
                if (prog.computeImageAccess.supportsLiveImageRead()) {
                    trackSampledWriters(st, prog.computeImageAccess, movedSamplerUnit(prog, i), TextureTargets.TEXTURE_2D,
                        map.samplerNames().length + i, oneGroup, true, null);
                }
            }
            if (readers[i] == null) continue;
            for (int j = 0; j < writers.length; j++) {
                if (prog.computeImageAccess.supportsLiveImageRead()
                    && readers[i].equals(writers[j]) && (prog.computeImageAccess.access(j) & ComputeImageAccess.WRITE) != 0)
                    aliases.add(new ReadAlias(map.samplerNames().length + i, j, 0));
            }
        }
        for (var entry : usage.int2IntEntrySet()) {
            final int id = entry.getIntKey();
            final int required = resources.backingUsage(resources.getTextureMeta(id), entry.getIntValue());
            final long original = resources.getTextureHandle(id);
            if (st.pendingColorTextures.contains(original) || st.pendingDepthTextures.contains(original)
                || st.pendingStencilTextures.contains(original)) {
                frames.endCopyPassIfActive();
                clears.materializePendingClearForTexture(st, original);
                resources.markTextureWritten(original);
            }
            final long handle = resources.ensureTextureUsage(id, required);
            if (handle != original) st.samplerBindGen++;
            if (handle == 0 || (resources.getTextureMeta(id).usage() & required) != required)
                throw new IllegalArgumentException("Texture " + id + " cannot supply compute usage 0x" + Integer.toHexString(required));
            resources.markTextureUsed(handle);
        }
        for (int i = 0; i < readers.length; i++) {
            if (SamplerOverflow.isMoved(map.roStorageTextureNames()[i])) {
                if (movedSamplerCopies == null) throw new IllegalArgumentException("Compute sampler copies are unavailable");
                final int texture = st.boundTexture(movedSamplerUnit(prog, i), GL11.GL_TEXTURE_2D);
                readHandles[i] = movedSamplerCopies.prepareComputeTexture(st, texture, clears);
                continue;
            }
            final View view = readers[i];
            if (view == null) continue;
            final var meta = resources.getTextureMeta(view.texture);
            if (view.mip != 0 || view.target != meta.glTarget()) {
                readHandles[i] = copy(view, CopyUse.READ);
            } else {
                readHandles[i] = resources.getTextureHandle(view.texture);
            }
        }
        for (int i = 0; i < writers.length; i++) {
            final View view = writers[i];
            if (view == null) continue;
            final var meta = resources.getTextureMeta(view.texture);
            boolean separate = sampled[i] || (meta.usage() & SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE) == 0
                || (prog.computeImageAccess.access(i) & ComputeImageAccess.READ) != 0
                    && (meta.usage() & SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_SIMULTANEOUS_READ_WRITE) == 0;
            for (View reader : readers) if (reader != null && reader.texture == view.texture) separate = true;
            if (meta.glTarget() == GL12.GL_TEXTURE_3D && view.target == GL11.GL_TEXTURE_2D && shareVolumeStores(st, prog, i)) {
                // Keep the original 2D descriptor for imageSize. All stores use the shared volume.
                writeHandles[i] = copy(view, CopyUse.SIZE_ONLY);
            } else if (separate || (view.target != meta.glTarget() && meta.glTarget() == GL12.GL_TEXTURE_3D)) {
                writeHandles[i] = copy(view, CopyUse.WRITE);
            } else {
                writeHandles[i] = resources.getTextureHandle(view.texture);
                writeMips[i] = view.mip;
                writeLayers[i] = view.layer;
            }
        }
    }

    long selectPipeline(ContextState st, ProgramObject prog, ShaderManager shaders, boolean separateSamplerLayout) {
        if (aliases.isEmpty()) return prog.sdlComputePipeline;
        if (separateSamplerLayout) {
            final ComputeAliasVariant candidate = samplerVariant(st, prog, shaders);
            if (candidate != null && candidate.pipeline != 0) {
                variant = candidate;
                return variant.pipeline;
            }
        }
        return shaders.computePipeline(prog, aliases);
    }

    private ComputeAliasVariant samplerVariant(ContextState st, ProgramObject prog, ShaderManager shaders) {
        final int samplerCount = prog.computeBindingMap.samplerNames().length;
        final int[] imageBySampler = st.computeAliasImageBySampler;
        final int[] formatByImage = st.computeAliasFormatByImage;
        Arrays.fill(imageBySampler, 0, samplerCount, -1);
        Arrays.fill(formatByImage, 0, writers.length, 0);
        for (Alias entry : aliases) {
            if (!(entry instanceof ReadAlias alias) || alias.readBinding() >= samplerCount || alias.writeMip() != 0) return null;
            if (imageBySampler[alias.readBinding()] >= 0) continue;
            final int index = alias.writeBinding();
            imageBySampler[alias.readBinding()] = index;
            formatByImage[index] = resources.getTextureMeta(writers[index].texture).glFormat();
        }
        return shaders.getOrBuildComputeAliasVariant(st.boundProgram, prog, imageBySampler, samplerCount, formatByImage, writers.length);
    }

    int imageSlot(int slot, String[] names, boolean writable) {
        if (variant == null) return slot;
        final String[] compiled = writable ? variant.bindingMap.rwStorageTextureNames() : variant.bindingMap.roStorageTextureNames();
        if (names[slot].equals(compiled[slot])) return slot;
        for (int i = 0; i < compiled.length; i++) {
            if (names[slot].equals(compiled[i])) return i;
        }
        throw new IllegalArgumentException("Compute alias variant has no binding for image " + names[slot]);
    }

    private void trackSampledWriters(ContextState st, ComputeImageAccess access, int unit, int target, int binding,
                                     boolean oneGroup, boolean moved, long[][] samplerOverrides) {
        final int texture = st.boundTextureAt(unit, target);
        if (texture == 0) return;
        for (int j = 0; j < writers.length; j++) {
            final View writer = writers[j];
            if (writer == null || texture != writer.texture) continue;
            sampled[j] = true;
            if ((access.access(j) & ComputeImageAccess.WRITE) == 0) continue;
            for (View other : writers) checkOverlap(writer, other);
            for (View other : readers) checkOverlap(writer, other);
            final var meta = resources.getTextureMeta(texture);
            final var params = resources.getTexSamplerState(texture);
            final int base = params == null ? 0 : Math.clamp(params.baseLevel, 0, meta.levels() - 1);
            final int last = params == null || params.maxLevel < 0 ? meta.levels() - 1
                : Math.clamp(params.maxLevel, base, meta.levels() - 1);
            if (writer.mip < base || writer.mip > last || access.samplesDispatchInput(oneGroup)) continue;
            final int relativeMip = writer.mip - base;
            final int sampler = st.boundSamplerObjects[unit];
            final boolean overridden = samplerOverrides != null && samplerOverrides[target][unit] != 0;
            final var samplerState = sampler == 0 ? params : resources.getSamplerObject(sampler);
            if (!access.maySampleMip(relativeMip, last - base, moved || overridden ? null : samplerState)) continue;
            if (writer.target != meta.glTarget())
                throw new IllegalArgumentException("Live sampler and writable image have different dimensions on texture " + texture);
            if (!access.supportsLiveImageRead()) continue;
            aliases.add(new ReadAlias(binding, j, relativeMip));
        }
    }

    static int movedSamplerUnit(ProgramObject prog, int slot) {
        final var map = prog.computeBindingMap;
        final String name = SamplerOverflow.originalName(map.roStorageTextureNames()[slot]);
        return unit(prog.samplerTextureUnits, name, map.roStorageTextureGlSlots()[slot], ContextState.MAX_TEXTURE_UNITS);
    }

    private boolean shareVolumeStores(ContextState st, ProgramObject prog, int slice) {
        final View view = writers[slice];
        int volume = -1;
        for (int i = 0; i < writers.length; i++) {
            final View other = writers[i];
            if (other == null || other.texture != view.texture || other.mip != view.mip || other.target != GL12.GL_TEXTURE_3D) continue;
            if (!canShareStores(st, prog, slice) || !canShareStores(st, prog, i)) checkOverlap(view, other);
            if (volume < 0) volume = i;
        }
        if (volume < 0) return false;
        for (View reader : readers) {
            checkOverlap(view, reader);
            checkOverlap(writers[volume], reader);
        }
        aliases.add(new SliceWrite(slice, volume, view.layer));
        return true;
    }

    private boolean canShareStores(ContextState st, ProgramObject prog, int slot) {
        final var map = prog.computeBindingMap;
        final int unit = unit(prog.imageTextureUnits, map.rwStorageTextureNames(), map.rwStorageTextureGlSlots(), slot, ContextState.MAX_IMAGE_UNITS);
        final int format = resources.getTextureMeta(writers[slot].texture).glFormat();
        return prog.computeImageAccess.access(slot) == ComputeImageAccess.WRITE
            && st.boundStorageTextureFormat[unit] == format && map.rwStorageTextureFormats()[slot] == format;
    }

    private static void checkOverlap(View writer, View other) {
        if (other == null || writer.texture != other.texture || writer.mip != other.mip || writer.target == other.target) return;
        throw new IllegalArgumentException("Texture " + writer.texture + " at mip " + writer.mip
            + " has overlapping whole-image and single-layer storage views; separate writable copies cannot preserve their updates");
    }

    static int unit(Object2IntOpenHashMap<String> byName, String[] names, int[] initial, int slot, int limit) {
        return unit(byName, names[slot], initial[slot], limit);
    }

    private static int unit(Object2IntOpenHashMap<String> byName, String name, int initial, int limit) {
        int unit = byName.getOrDefault(name, initial);
        if (unit < 0 || unit >= limit) throw new IllegalArgumentException("Uniform " + name + " selects unit " + unit + " outside [0," + limit + ")");
        return unit;
    }

    private void require(View view, int flags) {
        if (view != null) {
            usage.put(view.texture, usage.get(view.texture) | flags);
        }
    }

    private View view(ContextState st, int unit, int target, int access) {
        final int texture = st.boundStorageTextureByUnit[unit];
        if (texture == 0 || resources.getTextureHandle(texture) == 0) return null;
        final int allowed = st.boundStorageTextureAccess[unit];
        if ((allowed == GL15.GL_READ_ONLY && (access & ComputeImageAccess.WRITE) != 0)
            || (allowed == GL15.GL_WRITE_ONLY && (access & ComputeImageAccess.READ) != 0))
            throw new IllegalArgumentException("Image unit " + unit + " access 0x" + Integer.toHexString(allowed) + " conflicts with shader access " + access);
        final var meta = resources.getTextureMeta(texture);
        final int level = st.boundStorageTextureLevel[unit];
        final int layer = st.boundStorageTextureLayered[unit] || meta.glTarget() == GL11.GL_TEXTURE_2D ? 0 : st.boundStorageTextureLayer[unit];
        if (level < 0 || level >= meta.levels() || layer < 0 || layer >= TextureTransfers.mipDepth(meta, level))
            throw new IllegalArgumentException("Texture " + texture + " has no image at mip " + level + ", layer " + layer);
        return new View(texture, level, layer, target);
    }

    private long copy(View view, CopyUse use) {
        for (var copy : copies) if (copy.view.equals(view) && copy.use == use) return copy.temporary;
        final var meta = resources.getTextureMeta(view.texture);
        final int width = PixelOps.mipLevelSize(meta.width(), view.mip);
        final int height = TextureTransfers.mipHeight(meta, view.mip);
        final boolean volume = meta.glTarget() == GL12.GL_TEXTURE_3D;
        final int depth = view.target == GL12.GL_TEXTURE_3D ? TextureTransfers.mipDepth(meta, view.mip) : 1;
        if (view.target != GL12.GL_TEXTURE_3D && view.target != GL11.GL_TEXTURE_2D)
            throw new IllegalArgumentException("Unsupported storage view target 0x" + Integer.toHexString(view.target));
        final int flags = switch (use) {
            case READ -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
            case WRITE -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_SIMULTANEOUS_READ_WRITE;
            case SIZE_ONLY -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
        };
        final long scratch = resources.createComputeImageView(view.target, meta.sdlFormat(), width, height, depth, flags);
        final var copy = new Copy(view, resources.getTextureHandle(view.texture), scratch, width, height, depth, use, volume);
        copies.add(copy);
        if (use != CopyUse.SIZE_ONLY) transfer(copy, false);
        return scratch;
    }

    private void transfer(Copy copy, boolean writeBack) {
        final long pass = frames.ensureCopyPass();
        if (pass == 0) throw new IllegalStateException("No copy pass for compute image view");
        resources.flushBatchedUploads(pass);
        try (var stack = MemoryStack.stackPush()) {
            final var original = SDL_GPUTextureLocation.calloc(stack).texture(copy.original).mip_level(copy.view.mip);
            if (copy.volume) original.z(copy.view.layer);
            else original.layer(copy.view.layer);
            final var temporary = SDL_GPUTextureLocation.calloc(stack).texture(copy.temporary);
            SDL_CopyGPUTextureToTexture(pass, writeBack ? temporary : original, writeBack ? original : temporary,
                copy.width, copy.height, copy.depth, false);
        }
        if (writeBack) {
            resources.markTextureWritten(copy.original);
            resources.markTextureContentDefined(copy.original);
        }
    }

    void finish(boolean dispatched) {
        try {
            if (dispatched) for (Copy copy : copies) if (copy.use == CopyUse.WRITE) transfer(copy, true);
        } finally {
            for (Copy copy : copies) resources.releaseTextureDeferred(copy.temporary);
            copies.clear();
        }
    }
}
