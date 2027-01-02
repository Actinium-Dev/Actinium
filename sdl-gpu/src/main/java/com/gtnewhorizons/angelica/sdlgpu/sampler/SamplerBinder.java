package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureSamplerState;
import com.gtnewhorizons.angelica.sdlgpu.shader.LogicOpVariant;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDL_GPUSamplerCreateInfo;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUFragmentSamplers;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUFragmentStorageTextures;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUVertexSamplers;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUVertexStorageTextures;
import static org.lwjgl.sdl.SDLGPU.SDL_CreateGPUSampler;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COMPAREOP_INVALID;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;

public final class SamplerBinder {

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    private final Device device;
    private final ResourceManager resourceManager;
    private final SamplerCache.Factory samplerFactory = this::createSamplerForKey;

    public SamplerBinder(Device device, ResourceManager resourceManager) {
        this.device = device;
        this.resourceManager = resourceManager;
    }

    private SampledTextureViews views;

    public void setSampledViews(SampledTextureViews views) {
        this.views = views;
    }

    public boolean requiresSeparateSamplerLayout() {
        return device.isVulkan();
    }

    public void prepareGraphics(ContextState st, FrameState frame) {
        final var program = st.boundProgramObj;
        if (program == null || !program.linked) return;
        final boolean promote = requiresSeparateSamplerLayout() && (frame.renderPass == 0
            || st.lastAppliedRenderPassGen != frame.renderPassGeneration || st.boundProgram != st.lastAppliedSamplerProgram
            || st.samplerBindGen != st.lastAppliedSamplerBindGen);
        if (promote) {
            prepareStageTextures(st, program, false);
            prepareStageTextures(st, program, true);
        } else if (views != null) {
            views.prepareGraphics(st, program);
        }
    }

    private void prepareStageTextures(ContextState st, ShaderManager.ProgramObject program, boolean fragment) {
        final int[] units = SamplerLookup.resolvedUnits(program, fragment);
        final int[] targets = SamplerLookup.resolvedTargets(st, program, fragment);
        for (int slot = 0; slot < units.length && slot < targets.length; slot++) {
            prepareTexture(st, st.boundTextureAt(units[slot], targets[slot]));
        }
        if (views != null && program.hasReadMovedSamplers) {
            for (int unit : SamplerLookup.movedSamplerUnits(program, fragment)) views.prepare(st, st.boundTexture(unit, GL11.GL_TEXTURE_2D));
        }
    }

    public void prepareTexture(ContextState st, int id) {
        if (id == 0) return;
        if (requiresSeparateSamplerLayout()) {
            final var meta = resourceManager.getTextureMeta(id);
            if (meta == null) return;
            // Integer samplers use SDL storage slots after IntegerSampledImages.split.
            if ((meta.usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER) == 0 && !ResourceManager.isIntegerFormat(meta.sdlFormat())) {
                final long before = resourceManager.getTextureHandle(id);
                if (resourceManager.ensureTextureUsage(id, SDL_GPU_TEXTUREUSAGE_SAMPLER) != before) st.samplerBindGen++;
            }
            // A single mip already covers every possible range, but stencil can still need a separate view.
            if (meta.levels() == 1 && !PixelOps.isDepthStencilFormat(meta.sdlFormat())) return;
        }
        if (views != null) views.prepare(st, id);
    }

    public long textureHandle(int id) {
        return views == null ? resourceManager.getTextureHandle(id) : views.handle(id);
    }

    public long getSamplerForTexture(int glTexId) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(glTexId);
        if (ss == null) return resourceManager.getOrCreateDefaultSampler();
        return getOrCreateSdlSampler(ss);
    }

    public long getSamplerForUnit(ContextState st, int glUnit, int glTexId) {
        final int samplerObject = glUnit >= 0 && glUnit < st.boundSamplerObjects.length ? st.boundSamplerObjects[glUnit] : 0;
        return getSampler(samplerObject, glTexId);
    }

    public long getSampler(int samplerObject, int glTexId) {
        if (samplerObject != 0) {
            final TextureSamplerState ss = resourceManager.getSamplerObject(samplerObject);
            if (ss != null) return getOrCreateSdlSampler(ss);
        }
        if (glTexId != 0) return getSamplerForTexture(glTexId);
        return resourceManager.getOrCreateDefaultSampler();
    }

    public long getOrCreateSdlSampler(TextureSamplerState ss) {
        if (ss.sdlSampler != 0) return ss.sdlSampler;

        final SamplerCache.Key key = new SamplerCache.Key(
            ss.minFilter, ss.magFilter, ss.wrapS, ss.wrapT, ss.wrapR,
            ss.minLod, ss.maxLod, ss.lodBias,
            ss.maxAnisotropy, ss.compareMode, ss.compareFunc);

        final long handle = resourceManager.samplerCache().getOrCreate(key, samplerFactory);
        ss.sdlSampler = handle;
        return handle != 0 ? handle : resourceManager.getOrCreateDefaultSampler();
    }

    private long createSamplerForKey(SamplerCache.Key key) {
        try (var stack = MemoryStack.stackPush()) {
            final boolean enableCompare = key.compareMode() == GL30.GL_COMPARE_REF_TO_TEXTURE;
            final boolean wantsMipmap = FormatMap.isMipmapMinFilter(key.minFilter());
            final float effectiveMaxLod = wantsMipmap ? key.maxLod() : 0.0f;
            final SDL_GPUSamplerCreateInfo ci = SDL_GPUSamplerCreateInfo.calloc(stack)
                .min_filter(FormatMap.mapFilter(key.minFilter()))
                .mag_filter(FormatMap.mapFilter(key.magFilter()))
                .mipmap_mode(FormatMap.mapMipmapMode(key.minFilter()))
                .address_mode_u(FormatMap.mapAddressMode(key.wrapS()))
                .address_mode_v(FormatMap.mapAddressMode(key.wrapT()))
                .address_mode_w(FormatMap.mapAddressMode(key.wrapR()))
                .min_lod(key.minLod())
                .max_lod(effectiveMaxLod)
                .mip_lod_bias(key.lodBias())
                .enable_anisotropy(key.maxAnisotropy() > 1.0f)
                .max_anisotropy(key.maxAnisotropy())
                .enable_compare(enableCompare)
                .compare_op(enableCompare ? FormatMap.mapCompareOp(key.compareFunc()) : SDL_GPU_COMPAREOP_INVALID);

            return SDL_CreateGPUSampler(device.getDevice(), ci);
        }
    }

    public void bindSamplers(long renderPass, ContextState st, long bindCb) {
        if (st.boundProgram == 0) return;
        if (st.boundProgram == st.lastAppliedSamplerProgram && st.samplerBindGen == st.lastAppliedSamplerBindGen && bindCb == st.lastAppliedSamplerCb) {
            return;
        }
        final long fallbackTexture = resourceManager.getOrCreateFallbackTexture();
        if (fallbackTexture == 0) return;

        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) {
            bindFallbackForStage(renderPass, st, fallbackTexture, true);
            bindFallbackForStage(renderPass, st, fallbackTexture, false);
            st.lastAppliedSamplerProgram = st.boundProgram;
            st.lastAppliedSamplerBindGen = st.samplerBindGen;
            st.lastAppliedSamplerCb = bindCb;
            return;
        }

        bindStageSamplers(renderPass, st, prog, fallbackTexture, true);
        bindStageSamplers(renderPass, st, prog, fallbackTexture, false);
        st.lastAppliedSamplerProgram = st.boundProgram;
        st.lastAppliedSamplerBindGen = st.samplerBindGen;
        st.lastAppliedSamplerCb = bindCb;
    }

    private void bindStageSamplers(long renderPass, ContextState st, ShaderManager.ProgramObject prog, long fallbackTexture, boolean fragment) {
        final LogicOpVariant variant = fragment ? st.activeLogicOpVariant : null;
        final int raw = variant != null ? variant.numSamplers : fragment ? prog.fragmentResources.numSamplers() : prog.vertexResources.numSamplers();
        final int baseCount = variant != null ? variant.baseSamplers : raw;
        if (raw > ContextState.MAX_SAMPLERS) {
            throw new IllegalStateException("program " + st.boundProgram + " has " + raw + " " + (fragment ? "fragment" : "vertex") + " samplers; MAX=" + ContextState.MAX_SAMPLERS);
        }
        if (raw <= 0) return;
        final SDL_GPUTextureSamplerBinding.Buffer bindings = (fragment ? st.fragSamplerBindings : st.vertSamplerBindings).position(0).limit(raw);
        final long bindingsBase = bindings.address();
        final int[] samplerUnits = SamplerLookup.resolvedUnits(prog, fragment);
        final int[] samplerTargets = SamplerLookup.resolvedTargets(st, prog, fragment);
        final int integerSamplers = fragment ? prog.fragmentIntegerSamplers : prog.vertexIntegerSamplers;
        if (integerSamplers != 0) {
            try (var stack = MemoryStack.stackPush()) {
                var textures = stack.mallocPointer(Integer.bitCount(integerSamplers));
                for (int bits = integerSamplers; bits != 0; bits &= bits - 1) {
                    int slot = Integer.numberOfTrailingZeros(bits);
                    textures.put(integerTexture(st.boundTextureAt(samplerUnits[slot], samplerTargets[slot])));
                }
                textures.flip();
                if (fragment) SDL_BindGPUFragmentStorageTextures(renderPass, prog.fragmentResources.numStorageTextures(), textures);
                else SDL_BindGPUVertexStorageTextures(renderPass, prog.vertexResources.numStorageTextures(), textures);
            }
        }
        final long[] lastTex = fragment ? st.lastFragSamplerTex : st.lastVertSamplerTex;
        final long[] lastSmp = fragment ? st.lastFragSamplerSmp : st.lastVertSamplerSmp;
        final int lastProg = fragment ? st.lastFragSamplerProgram : st.lastVertSamplerProgram;
        final boolean programChanged = st.boundProgram != lastProg || fragment && variant != st.lastFragSamplerVariant;
        int first = raw;
        int end = 0;
        for (int i = 0; i < raw; i++) {
            if (i >= baseCount) {
                final long dst = st.logicOpScratch[variant.dstLocation[i - baseCount]];
                final long dstSampler = resourceManager.getOrCreateDefaultSampler();
                if (programChanged || dst != lastTex[i] || dstSampler != lastSmp[i]) {
                    first = Math.min(first, i);
                    end = i + 1;
                    final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
                    MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, dst);
                    MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, dstSampler);
                    lastTex[i] = dst;
                    lastSmp[i] = dstSampler;
                }
                continue;
            }
            final int glUnit = samplerUnits[i];
            final int glTexId = st.boundTextureAt(glUnit, samplerTargets[i]);
            long texHandle = (integerSamplers & 1 << i) != 0 ? fallbackTexture : glTexId != 0 ? textureHandle(glTexId) : 0;
            if (texHandle == 0) {
                texHandle = fallbackTexture;
                LOG.warn("[SamplerBinder] program {} {} sampler slot {} (glUnit={} glTexId={}) has no SDL texture; substituting 2D fallback", st.boundProgram, fragment ? "fragment" : "vertex", i, glUnit, glTexId);
            }
            final long sampler = getSamplerForUnit(st, glUnit, glTexId);
            if (programChanged || texHandle != lastTex[i] || sampler != lastSmp[i]) {
                first = Math.min(first, i);
                end = i + 1;
                final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
                MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, texHandle);
                MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, sampler);
                lastTex[i] = texHandle;
                lastSmp[i] = sampler;
            }
        }
        if (first < end) {
            bindings.position(first).limit(end);
            if (fragment) {
                SDL_BindGPUFragmentSamplers(renderPass, first, bindings);
                st.lastFragSamplerProgram = st.boundProgram;
                st.lastFragSamplerVariant = variant;
            } else {
                SDL_BindGPUVertexSamplers(renderPass, first, bindings);
                st.lastVertSamplerProgram = st.boundProgram;
            }
        }
    }

    public long integerTexture(int texture) {
        var meta = views == null ? resourceManager.getTextureMeta(texture) : views.sampledMeta(texture);
        if (meta == null || !ResourceManager.isIntegerFormat(meta.sdlFormat()))
            throw new IllegalArgumentException("Integer sampler has no integer color or stencil view for GL texture " + texture);
        return textureHandle(texture);
    }

    private void bindFallbackForStage(long renderPass, ContextState st, long fallbackTexture, boolean fragment) {
        final int count = ContextState.MAX_SAMPLERS;
        final SDL_GPUTextureSamplerBinding.Buffer bindings = (fragment ? st.fragSamplerBindings : st.vertSamplerBindings).position(0).limit(count);
        final long bindingsBase = bindings.address();
        final long sampler = resourceManager.getOrCreateDefaultSampler();
        final long[] lastTex = fragment ? st.lastFragSamplerTex : st.lastVertSamplerTex;
        final long[] lastSmp = fragment ? st.lastFragSamplerSmp : st.lastVertSamplerSmp;
        for (int i = 0; i < count; i++) {
            final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
            MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, fallbackTexture);
            MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, sampler);
            lastTex[i] = 0L;
            lastSmp[i] = 0L;
        }
        if (fragment) {
            SDL_BindGPUFragmentSamplers(renderPass, 0, bindings);
            st.lastFragSamplerProgram = 0;
            st.lastFragSamplerVariant = null;
        } else {
            SDL_BindGPUVertexSamplers(renderPass, 0, bindings);
            st.lastVertSamplerProgram = 0;
        }
    }
}
