package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager.TextureMeta;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.lwjgl.opengl.GL30;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;

/** SDL binds whole textures. A sampled copy starts at the GL base image. */
public final class SampledTextureViews {
    private final ResourceManager resources;
    private final FrameManager frames;
    private final FBOClearTracker clears;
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
        this.resources = resources;
        this.frames = frames;
        this.clears = clears;
    }

    public synchronized void parametersChanged(int id) {
        var state = resources.getTexSamplerState(id);
        if (state != null && (state.baseLevel > 0 || state.maxLevel >= 0)) selected.add(id);
        else {
            selected.remove(id);
            release(resources.getTextureHandle(id));
        }
        active = !selected.isEmpty();
    }

    public void prepareGraphics(ContextState state, ProgramObject program) {
        if (!active || program == null || !program.linked) return;
        for (boolean fragment : STAGES) {
            for (int unit : SamplerLookup.resolvedUnits(program, fragment)) prepare(state, state.boundTexture(unit));
            if (program.hasReadMovedSamplers)
                for (int unit : SamplerLookup.movedSamplerUnits(program, fragment)) prepare(state, state.boundTexture(unit));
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
        View view = views.get(source);
        if (base == 0 && last == meta.levels() - 1) {
            if (view != null) release(source);
            return;
        }
        int levels = last - base + 1;
        if (view == null || view.base != base || view.meta.levels() != levels) {
            if (view != null) release(source);
            int width = PixelOps.mipLevelSize(meta.width(), base);
            int height = meta.glTarget() == GL30.GL_TEXTURE_1D_ARRAY ? meta.height() : TextureTransfers.mipHeight(meta, base);
            int layers = TextureTransfers.mipDepth(meta, base);
            var sampled = new TextureMeta(meta.glTarget(), meta.glFormat(), meta.sdlFormat(), width, height, layers, levels, SDL_GPU_TEXTUREUSAGE_SAMPLER);
            view = new View(resources.createSampledMipRange(sampled), sampled, base);
            views.put(source, view);
            resources.trackTextureWrites(source);
            state.samplerBindGen++;
        }
        clears.materializePendingClearForTexture(state, source);
        if (view.version == resources.textureWriteVersion(source)) return;
        long cp = frames.ensureCopyPass();
        resources.flushBatchedUploads(cp);
        ResourceManager.copyMipRange(cp, source, base, view.texture, 0, meta.glTarget(), view.meta.width(),
            view.meta.height(), view.meta.depth(), levels);
        frames.endCopyPassIfActive();
        resources.markTextureWritten(view.texture);
        view.version = resources.textureWriteVersion(source);
    }

    public long handle(int id) {
        long source = resources.getTextureHandle(id);
        if (!active) return source;
        View view = views.get(source);
        return view == null ? source : view.texture;
    }

    public TextureMeta sampledMeta(int id) {
        View view = selected.contains(id) ? views.get(resources.getTextureHandle(id)) : null;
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
