package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DepthStencilReadback;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.FullscreenPass;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager.TextureMeta;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static org.lwjgl.sdl.SDLGPU.*;

/** SDL binds whole textures. A sampled copy starts at the GL base image and exposes the selected aspect. */
public final class SampledTextureViews {
    private final ResourceManager resources;
    private final FrameManager frames;
    private final FBOClearTracker clears;
    private final DepthStencilReadback stencilReader;
    private final Set<Integer> selected = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, View> views = new ConcurrentHashMap<>();
    private volatile boolean active;

    private static final class View {
        final long texture;
        final TextureMeta meta;
        final int base;
        long version = -1;

        View(long texture, TextureMeta meta, int base) {
            this.texture = texture;
            this.meta = meta;
            this.base = base;
        }
    }

    public SampledTextureViews(ResourceManager resources, FrameManager frames, FBOClearTracker clears) {
        this(resources, frames, clears, null);
    }

    public SampledTextureViews(ResourceManager resources, FrameManager frames, FBOClearTracker clears, DepthStencilReadback stencilReader) {
        this.resources = resources;
        this.frames = frames;
        this.clears = clears;
        this.stencilReader = stencilReader;
    }

    public synchronized void parametersChanged(int id) {
        var state = resources.getTexSamplerState(id);
        if (state != null && state.selectsImageRange()) selected.add(id);
        else {
            selected.remove(id);
            release(resources.getTextureHandle(id));
        }
        active = !selected.isEmpty();
    }

    // A single mip covers every level range, but sampling stencil still requires a copy.
    static boolean needsViewCheck(TextureMeta meta) {
        return meta.levels() > 1 || PixelOps.isDepthStencilFormat(meta.sdlFormat());
    }

    public void prepareGraphics(ContextState state, ProgramObject program) {
        if (!active || program == null || !program.linked) return;
        for (boolean fragment : STAGES) {
            final int[] units = SamplerLookup.resolvedUnits(program, fragment);
            final int[] targets = SamplerLookup.resolvedTargets(state, program, fragment);
            for (int i = 0; i < Math.min(units.length, targets.length); i++) {
                int id = state.boundTextureAt(units[i], targets[i]);
                if (id == 0) continue;
                TextureMeta meta = resources.getTextureMeta(id);
                if (meta != null && needsViewCheck(meta)) prepareSelected(state, id);
            }
            if (program.hasReadMovedSamplers)
                for (int unit : SamplerLookup.movedSamplerUnits(program, fragment)) prepare(state, state.boundTexture(unit, GL11.GL_TEXTURE_2D));
        }
    }

    private static final boolean[] STAGES = {false, true};

    public void prepare(ContextState state, int id) {
        if (active && id != 0) prepareSelected(state, id);
    }

    private synchronized void prepareSelected(ContextState state, int id) {
        if (!selected.contains(id)) return;
        var params = resources.getTexSamplerState(id);
        TextureMeta meta = resources.getTextureMeta(id);
        long source = resources.getTextureHandle(id);
        if (meta == null || source == 0) return;
        int base = Math.clamp(params.baseLevel, 0, meta.levels() - 1);
        int last = params.maxLevel < 0 ? meta.levels() - 1 : Math.clamp(params.maxLevel, base, meta.levels() - 1);
        boolean stencil = params.depthStencilMode == GL11.GL_STENCIL_INDEX && PixelOps.isDepthStencilFormat(meta.sdlFormat());
        if (base == 0 && last == meta.levels() - 1 && !stencil) {
            if (!views.isEmpty()) release(source);
            return;
        }
        View view = views.get(source);
        int levels = last - base + 1;
        int format = stencil ? SDL_GPU_TEXTUREFORMAT_R8_UINT : meta.sdlFormat();
        if (view == null || view.base != base || view.meta.levels() != levels || view.meta.sdlFormat() != format) {
            if (view != null) release(source);
            int width = PixelOps.mipLevelSize(meta.width(), base);
            int height = meta.glTarget() == GL30.GL_TEXTURE_1D_ARRAY ? meta.height() : TextureTransfers.mipHeight(meta, base);
            int layers = TextureTransfers.mipDepth(meta, base);
            if (stencil && !resources.copiesStencilMipPlane() && layers > 256)
                throw new IllegalArgumentException("SDL depth/stencil attachment layer exceeds 255 for texture " + id);
            int usage = ResourceManager.isIntegerFormat(format)
                ? SDL_GPU_TEXTUREUSAGE_GRAPHICS_STORAGE_READ | SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ
                : SDL_GPU_TEXTUREUSAGE_SAMPLER;
            if (stencil) usage |= SDL_GPU_TEXTUREUSAGE_COLOR_TARGET;
            var sampled = new TextureMeta(meta.glTarget(), meta.glFormat(), format, width, height, layers, levels, usage);
            view = new View(resources.createSampledMipRange(sampled), sampled, base);
            views.put(source, view);
            resources.trackTextureWrites(source);
            state.samplerBindGen++;
        }
        clears.materializePendingClearForTexture(state, source);
        if (view.version == resources.textureWriteVersion(source)) return;
        long cp = frames.ensureCopyPass();
        resources.flushBatchedUploads(cp);
        resources.markTextureUsed(source);
        if (stencil) {
            frames.endCopyPassIfActive();
            for (int level = 0; level < levels; level++) {
                for (int layer = 0; layer < TextureTransfers.mipDepth(meta, base + level); layer++) {
                    stencilReader.sampleStencilLevel(state, source, meta, base + level, layer, view.texture, level,
                        PixelOps.mipLevelSize(meta.width(), base + level), TextureTransfers.mipHeight(meta, base + level));
                }
            }
            FullscreenPass.markStateClobbered(state);
            state.lastPushedProgramFs = -1;
        } else {
            ResourceManager.copyMipRange(cp, source, base, view.texture, 0, meta.glTarget(), view.meta.width(),
                view.meta.height(), view.meta.depth(), levels);
            frames.endCopyPassIfActive();
        }
        resources.markTextureWritten(view.texture);
        view.version = resources.textureWriteVersion(source);
    }

    public long handle(int id) {
        long source = resources.getTextureHandle(id);
        resources.markTextureUsed(source);
        if (views.isEmpty()) return source;
        View view = views.get(source);
        return view == null ? source : view.texture;
    }

    public TextureMeta sampledMeta(int id) {
        View view = !views.isEmpty() && selected.contains(id) ? views.get(resources.getTextureHandle(id)) : null;
        return view == null ? resources.getTextureMeta(id) : view.meta;
    }

    public synchronized void shutdown() {
        for (long source : views.keySet()) release(source);
        selected.clear();
        active = false;
    }

    public synchronized void release(long source) {
        View view = views.remove(source);
        if (view != null) {
            resources.stopTrackingTextureWrites(source);
            resources.releaseTextureDeferred(view.texture);
        }
    }
}
