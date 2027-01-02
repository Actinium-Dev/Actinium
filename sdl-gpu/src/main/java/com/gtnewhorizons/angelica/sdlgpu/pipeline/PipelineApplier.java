package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.backend.ScissorClamp;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.sdlgpu.compute.GeometryStorageBindings;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.frame.StateSyncVerifier;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.FboState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentBufferSync;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageBufferBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageTextureBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Stage;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.uniform.MatrixMarshal;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUBufferBinding;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUDepthStencilTargetInfo;
import org.lwjgl.sdl.SDL_GPUViewport;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Map;

import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUGraphicsPipeline;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_LOADOP_CLEAR;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_LOADOP_DONT_CARE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_LOADOP_LOAD;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_STOREOP_DONT_CARE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_STOREOP_STORE;
import static org.lwjgl.sdl.SDLGPU.SDL_PushGPUFragmentUniformData;
import static org.lwjgl.sdl.SDLGPU.SDL_PushGPUVertexUniformData;
import static org.lwjgl.sdl.SDLGPU.SDL_SetGPUBlendConstants;
import static org.lwjgl.sdl.SDLGPU.SDL_SetGPUStencilReference;
import static org.lwjgl.sdl.SDLGPU.SDL_SetGPUViewport;
import static org.lwjgl.sdl.SDLGPU.nSDL_BindGPUVertexBuffers;

public final class PipelineApplier {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    private static final int PERSISTENT_DRAIN_INTERVAL = 16;

    private static final ProfilePoint Z_SDL_APPLY_STATE = new ProfilePoint("sdlApplyState", 256);
    private static final ProfilePoint Z_SDL_PUSH_UNIFORMS = new ProfilePoint("sdlPushUniforms", 256);

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final ShaderManager shaderManager;
    private final PipelineStore pipelineStore;
    private final FBOClearTracker fboClearTracker;
    private final PersistentBufferSync persistentSync;
    private final SamplerBinder samplerBinder;
    private final StorageTextureBinder storageTextureBinder;
    private final MovedSamplerCopies movedSamplerCopies;
    private final StorageBufferBinder storageBufferBinder;
    private final LogicOpEmulator logicOpEmulator;

    private DrawDispatch.FanUploadSink deferredUploadSink;
    public void setDeferredUploadSink(DrawDispatch.FanUploadSink sink) { this.deferredUploadSink = sink; }
    private final InstancedConstantBuffers instancedConstants;

    public PipelineApplier(FrameManager frameManager, ResourceManager resourceManager, ShaderManager shaderManager, PipelineStore pipelineStore, FBOClearTracker fboClearTracker, PersistentBufferSync persistentSync, SamplerBinder samplerBinder, StorageTextureBinder storageTextureBinder, StorageBufferBinder storageBufferBinder, MovedSamplerCopies movedSamplerCopies) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.shaderManager = shaderManager;
        this.pipelineStore = pipelineStore;
        this.fboClearTracker = fboClearTracker;
        this.persistentSync = persistentSync;
        this.samplerBinder = samplerBinder;
        this.storageTextureBinder = storageTextureBinder;
        this.movedSamplerCopies = movedSamplerCopies;
        this.storageBufferBinder = storageBufferBinder;
        this.logicOpEmulator = new LogicOpEmulator(frameManager, resourceManager, shaderManager, this);
        this.instancedConstants = new InstancedConstantBuffers(resourceManager);
    }

    /**
     * Runs after {@link #applyPipelineAndState} for an instanced draw. On Metal every attribute without an enabled array
     * is rebound to a buffer repeating its value once per instance (see {@link InstancedConstantBuffers}).
     */
    public void bindInstancedConstants(ContextState st, long rp, int instances) {
        if (instances <= 1 || deferredUploadSink == null || !pipelineStore.device().isMetal()) return;
        final ContextState.VAOState vao = st.currentVao;
        final int usedMask = st.pipeline.shaderInputMask | vao.attribEnabledMask;
        if (usedMask == 0) return;
        final int bindingSize = SDL_GPUBufferBinding.SIZEOF;
        final int maxSlot = 31 - Integer.numberOfLeadingZeros(usedMask);
        int constants = ~vao.attribEnabledMask & ((1 << (maxSlot + 1)) - 1);
        while (constants != 0) {
            final int i = Integer.numberOfTrailingZeros(constants);
            constants &= constants - 1;
            final int base = attribDefaultOffset(st, i) / Integer.BYTES;
            final int[] d = st.attribDefaults;
            final long buffer = instancedConstants.buffer(d[base], d[base + 1], d[base + 2], d[base + 3], instances, deferredUploadSink);
            if (buffer == 0) continue;
            final long elemAddr = st.vboBindingsAddr + (long) i * bindingSize;
            MemoryAccess.putAddress(elemAddr + SDL_GPUBufferBinding.BUFFER, buffer);
            MemoryAccess.putInt(elemAddr + SDL_GPUBufferBinding.OFFSET, 0);
            nSDL_BindGPUVertexBuffers(rp, i, elemAddr, 1);
        }
        st.lastAppliedVboBindGen = -1;
    }

    private static int attribDefaultOffset(ContextState st, int index) {
        final int offset = index * ContextState.ATTRIB_DEFAULT_BYTES;
        return st.pipeline.constantInputType(index) == GL11.GL_FLOAT ? offset : offset + ContextState.ATTRIB_DEFAULT_COMPONENTS * Integer.BYTES;
    }

    public boolean ensureDrawRenderPass(ContextState st) {
        return ensureDrawRenderPass(st, frameManager.frame());
    }

    public boolean ensureDrawRenderPass(ContextState st, FrameState f) {
        if (!frameManager.prepareUniformBlocks(st)) return false;
        logicOpEmulator.beforeDraw(st, f);
        ensureRenderPass(st, f, true);
        if (f.renderPass != 0) return true;
        LOG.warn("Skipping draw for program {} because framebuffer {} has no active render pass", st.boundProgram, st.boundFboId);
        return false;
    }

    public void ensureRenderPass(ContextState st) {
        ensureRenderPass(st, frameManager.frame());
    }

    public void ensureRenderPass(ContextState st, FrameState f) {
        ensureRenderPass(st, f, false);
    }

    private void ensureRenderPass(ContextState st, FrameState f, boolean draw) {
        if (!f.frameActive) return;

        fboClearTracker.flushPendingClearsForBoundSamplers(st);
        if (draw) samplerBinder.prepareGraphics(st, f);

        if (!st.deferUploads) {
            persistentSync.uploadDirtyPersistentRegion();
        } else if (++st.drawsSincePersistentDrain >= PERSISTENT_DRAIN_INTERVAL) {
            st.drawsSincePersistentDrain = 0;
            persistentSync.enqueueDirtyPersistentRegions();
        }

        if (draw && st.rangedStorageSlots != 0) {
            try {
                GeometryStorageBindings.prepareGraphicsRanges(st, frameManager, resourceManager);
            } catch (IllegalArgumentException failure) {
                st.recordError(GL11.GL_INVALID_OPERATION);
                LOG.error("Graphics program {}: {}", st.boundProgram, failure.getMessage());
                return;
            }
        }

        if (!st.deferUploads && f.renderPass != 0 && st.attribDefaultsDirtyMask != 0 && (st.attribDefaultsDirtyMask & ~st.currentVao.attribEnabledMask) != 0) {
            frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_COPY);
        }

        if (f.renderPass != 0 && st.anyUniformBlockDirty()) {
            frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_UNIFORM_BLOCK);
            if (RenderProfiling.isEnabled()) frameManager.notePerFrameBlockPassBreak();
        }

        if (st.boundFboId == 0) {
            if (draw) movedSamplerCopies.prepare(st, f, FrameManager.fbo0PassStaysOpen(st, f));
            if (frameManager.ensureFbo0RenderPass(f, st)) {
                st.pipeline.setDepthTargetFormat(resourceManager.getSwapchainDepthStencilFormat());
            }
            return;
        }

        final FboState fbo = resourceManager.getFbo(st.boundFboId);
        if (fbo == null) {
            LOG.error("ensureRenderPass: FBO {} not found", st.boundFboId);
            return;
        }

        if (fbo.targetsDirty) fbo.recomputeTargets();
        if (fbo.cachedFormatsDirty) {
            fboClearTracker.updatePipelineCacheColorFormats(st, fbo);
            st.pipeline.markOutputDirty();
        }
        if (!fbo.hasAnyColor && fbo.depthTexture == 0) return;

        final long primaryTarget = fbo.primaryTarget;
        final boolean keepsOpenPass = f.renderPass != 0 && f.activeLayoutHash == fbo.structuralLayoutHash && f.currentColorTarget == primaryTarget && f.currentDepthTarget == fbo.depthTexture && !FBOClearTracker.fboHasPendingClear(st, fbo);
        if (draw) movedSamplerCopies.prepare(st, f, keepsOpenPass);
        // Preparing a stale sampler copy can end the pass even when the attachments still match.
        if (keepsOpenPass && f.renderPass != 0) {
            return;
        }

        fboClearTracker.materializePendingClearsForMipTargets(st, fbo);

        final int totalTargets = fbo.drawBuffers.length;
        fbo.cachedColorTargets.position(0).limit(totalTargets);
        int proposedClearOps = 0;
        long layoutHash = Hashing.fmix64(0xA5A5A5A5A5A5A5A5L, totalTargets);
        for (int i = 0; i < totalTargets; i++) {
            final int db = fbo.drawBuffers[i];
            final boolean attached = db >= 0 && fbo.colorTextures[db] != 0;
            final long tex = attached ? fbo.colorTextures[db] : discardColorTarget(fbo, i);
            final int level = attached ? fbo.colorLevels[db] : 0;
            final long ctAddr = fbo.cachedColorTargets.address() + (long) i * SDL_GPUColorTargetInfo.SIZEOF;
            MemoryAccess.putAddress(ctAddr + SDL_GPUColorTargetInfo.TEXTURE, tex);
            MemoryAccess.putInt(ctAddr + SDL_GPUColorTargetInfo.MIP_LEVEL, level);
            final boolean pendingClear = attached && st.pendingColorTextures.contains(tex);
            final boolean firstUse = attached && !pendingClear && level == 0 && !resourceManager.isTextureContentDefined(tex);
            if (pendingClear || firstUse) proposedClearOps |= 1 << i;
            layoutHash = Hashing.fmix64(layoutHash, tex);
            layoutHash = Hashing.fmix64(layoutHash, db);
            layoutHash = Hashing.fmix64(layoutHash, level);
            if (pendingClear || firstUse) {
                final float[] c = pendingClear ? st.pendingColorValues.get(tex) : null;
                layoutHash = foldClearColor(layoutHash, c != null ? c[0] : st.clearR, c != null ? c[1] : st.clearG, c != null ? c[2] : st.clearB, c != null ? c[3] : st.clearA);
            }
        }
        final boolean proposedDepthClear;
        final boolean proposedStencilClear;
        final boolean depthHasStencil = fbo.depthTexture != 0 && PixelOps.isDepthStencilFormat(fbo.depthFormat);
        if (fbo.depthTexture != 0) {
            final boolean defined = resourceManager.isTextureContentDefined(fbo.depthTexture);
            final boolean pendingClear = st.pendingDepthTextures.contains(fbo.depthTexture);
            final boolean firstUse = !defined && fbo.depthLevel == 0;
            proposedDepthClear = pendingClear || firstUse;
            final boolean pendingStencil = depthHasStencil && st.pendingStencilTextures.contains(fbo.depthTexture);
            proposedStencilClear = depthHasStencil && (pendingStencil || firstUse);
            layoutHash = Hashing.fmix64(layoutHash, fbo.depthTexture);
            layoutHash = Hashing.fmix64(layoutHash, fbo.depthLevel);
            if (proposedDepthClear) {
                layoutHash = foldClearDepth(layoutHash, pendingClear ? st.pendingDepthValues.get(fbo.depthTexture) : st.depthClearValue);
            }
            if (proposedStencilClear) {
                layoutHash = foldClearStencil(layoutHash, pendingStencil ? st.pendingStencilValues.get(fbo.depthTexture) : st.stencilClearValue);
            }
        } else {
            proposedDepthClear = false;
            proposedStencilClear = false;
        }

        frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_TARGET);

        final boolean reuse = fbo.cachedTargetsValid && fbo.cachedTargetsLayoutHash == layoutHash && fbo.cachedTargetsCount == totalTargets && fbo.cachedClearOpFlags == proposedClearOps && fbo.cachedDepthClearLast == proposedDepthClear && fbo.cachedStencilClearLast == proposedStencilClear;

        SDL_GPUColorTargetInfo.Buffer colorTargets = null;
        SDL_GPUDepthStencilTargetInfo depthTarget = null;

        if (reuse) {
            if (totalTargets > 0) colorTargets = fbo.cachedColorTargets.position(0).limit(totalTargets);
            if (fbo.depthTexture != 0) depthTarget = fbo.cachedDepthTarget;
        } else {
            if (totalTargets > 0) {
                colorTargets = fbo.cachedColorTargets.position(0).limit(totalTargets);
                for (int i = 0; i < totalTargets; i++) {
                    final int db = fbo.drawBuffers[i];
                    final boolean attached = db >= 0 && fbo.colorTextures[db] != 0;
                    final long tex = colorTargets.get(i).texture();
                    final boolean pendingClear = attached && st.pendingColorTextures.contains(tex);
                    final boolean clearThis = (proposedClearOps & (1 << i)) != 0;
                    final long ctAddr = colorTargets.address() + (long) i * SDL_GPUColorTargetInfo.SIZEOF;
                    MemoryAccess.putInt(ctAddr + SDL_GPUColorTargetInfo.LOAD_OP, clearThis ? SDL_GPU_LOADOP_CLEAR : attached ? SDL_GPU_LOADOP_LOAD : SDL_GPU_LOADOP_DONT_CARE);
                    MemoryAccess.putInt(ctAddr + SDL_GPUColorTargetInfo.STORE_OP, attached ? SDL_GPU_STOREOP_STORE : SDL_GPU_STOREOP_DONT_CARE);
                    if (clearThis) {
                        final long ccAddr = ctAddr + SDL_GPUColorTargetInfo.CLEAR_COLOR;
                        if (pendingClear) {
                            final float[] color = st.pendingColorValues.get(tex);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.R, color[0]);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.G, color[1]);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.B, color[2]);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.A, color[3]);
                        } else {
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.R, st.clearR);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.G, st.clearG);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.B, st.clearB);
                            MemoryAccess.putFloat(ccAddr + SDL_FColor.A, fbo.hasImplicitAlpha(db) ? 1.0f : st.clearA);
                        }
                    }
                }
            }
            if (fbo.depthTexture != 0) {
                final boolean pendingClear = st.pendingDepthTextures.contains(fbo.depthTexture);
                depthTarget = fbo.cachedDepthTarget;
                final long dtAddr = depthTarget.address();
                MemoryAccess.putAddress(dtAddr + SDL_GPUDepthStencilTargetInfo.TEXTURE, fbo.depthTexture);
                MemoryAccess.putByte(dtAddr + SDL_GPUDepthStencilTargetInfo.MIP_LEVEL, (byte) fbo.depthLevel);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.LOAD_OP, proposedDepthClear ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);
                if (proposedDepthClear) {
                    final float dv = pendingClear ? st.pendingDepthValues.get(fbo.depthTexture) : st.depthClearValue;
                    MemoryAccess.putFloat(dtAddr + SDL_GPUDepthStencilTargetInfo.CLEAR_DEPTH, dv);
                }
                if (depthHasStencil) {
                    final boolean pendingStencil = st.pendingStencilTextures.contains(fbo.depthTexture);
                    MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_LOAD_OP, proposedStencilClear ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD);
                    MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_STORE_OP, SDL_GPU_STOREOP_STORE);
                    if (proposedStencilClear) {
                        final int sv = pendingStencil ? st.pendingStencilValues.get(fbo.depthTexture) : st.stencilClearValue;
                        MemoryAccess.putByte(dtAddr + SDL_GPUDepthStencilTargetInfo.CLEAR_STENCIL, (byte) sv);
                    }
                } else {
                    MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_LOAD_OP, SDL_GPU_LOADOP_LOAD);
                    MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_STORE_OP, SDL_GPU_STOREOP_STORE);
                }
            }
            fbo.cachedTargetsLayoutHash = layoutHash;
            fbo.cachedTargetsCount = totalTargets;
            fbo.cachedClearOpFlags = proposedClearOps;
            fbo.cachedDepthClearLast = proposedDepthClear;
            fbo.cachedStencilClearLast = proposedStencilClear;
            fbo.cachedTargetsValid = true;
        }

        consumeClears(resourceManager, st, fbo, proposedClearOps, proposedDepthClear, proposedStencilClear, depthHasStencil);

        frameManager.beginRenderPass(colorTargets, depthTarget);
        frameManager.setActiveLayoutHash(fbo.structuralLayoutHash);
    }

    private long discardColorTarget(FboState fbo, int slot) {
        int texture = fbo.depthGlId;
        int level = fbo.depthLevel;
        for (int db : fbo.drawBuffers) {
            if (db >= 0 && fbo.colorTextures[db] != 0) {
                texture = fbo.colorGlIds[db];
                level = fbo.colorLevels[db];
                break;
            }
        }
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        int width = meta != null ? PixelOps.mipLevelSize(meta.width(), level) : fbo.width;
        int height = meta != null ? PixelOps.mipLevelSize(meta.height(), level) : fbo.height;
        return resourceManager.discardColorTarget(slot, width, height);
    }

    static void consumeClears(ResourceManager rm, ContextState st, FboState fbo, int clearOps, boolean depthClear, boolean stencilClear, boolean depthHasStencil) {
        for (int i = 0, n = fbo.drawBuffers.length; i < n; i++) {
            final int db = fbo.drawBuffers[i];
            final long tex = (db >= 0 && db < ContextState.MAX_COLOR_ATTACHMENTS) ? fbo.colorTextures[db] : 0L;
            if (tex == 0) continue;
            st.pendingColorTextures.remove(tex);
            if ((clearOps & (1 << i)) != 0) rm.markTextureContentDefined(tex);
        }
        if (fbo.depthTexture == 0) return;
        st.pendingDepthTextures.remove(fbo.depthTexture);
        if (depthHasStencil) st.pendingStencilTextures.remove(fbo.depthTexture);
        if (depthClear || stencilClear) rm.markTextureContentDefined(fbo.depthTexture);
    }

    static long foldClearColor(long h, float r, float g, float b, float a) {
        h = Hashing.fmix64(h, Float.floatToRawIntBits(r));
        h = Hashing.fmix64(h, Float.floatToRawIntBits(g));
        h = Hashing.fmix64(h, Float.floatToRawIntBits(b));
        return Hashing.fmix64(h, Float.floatToRawIntBits(a));
    }

    static long foldClearDepth(long h, float depth) {
        return Hashing.fmix64(h, Float.floatToRawIntBits(depth));
    }

    static long foldClearStencil(long h, int stencil) {
        return Hashing.fmix64(h, stencil);
    }

    private static final int RING_BLOCK_BYTES = ContextState.MAX_VERTEX_ATTRIBS * ContextState.ATTRIB_DEFAULT_BYTES;
    private static final int RING_CHUNK_BYTES = ResourceManager.ATTRIB_RING_CHUNK_BLOCKS * RING_BLOCK_BYTES;

    private void advanceAttribDefaultsRing(ContextState st) {
        final long dummyVBO = resourceManager.getOrCreateDummyVertexBuffer();
        if (dummyVBO == 0) return;
        if (st.ringChunkStaging == null) {
            st.ringChunkStaging = MemoryUtilities.memAlloc(RING_CHUNK_BYTES);
        }
        if (st.ringChunkBaseOffset == 0) {
            st.ringChunkBaseOffset = resourceManager.nextAttribRingChunkOffset();
            st.ringChunkUsedBlocks = 0;
        }
        final int blockInChunk = st.ringChunkUsedBlocks * RING_BLOCK_BYTES;
        st.ringChunkStaging.position(blockInChunk);
        st.ringChunkStaging.asIntBuffer().put(st.attribDefaults);
        st.attribDefaultsRingBase = st.ringChunkBaseOffset + blockInChunk;
        st.ringChunkUsedBlocks++;
        if (st.ringChunkUsedBlocks == ResourceManager.ATTRIB_RING_CHUNK_BLOCKS) {
            flushAttribRingChunk(st);
        }
        st.attribDefaultsDirtyMask = 0;
        st.bumpAttribStateGen();
        if (++st.ringAdvancesThisFrame >= ResourceManager.ATTRIB_RING_BLOCKS - 2 * ResourceManager.ATTRIB_RING_CHUNK_BLOCKS) {
            LOG.warn("Attrib-defaults ring wrapped within one frame ({} advances); earlier draws may read overwritten blocks", st.ringAdvancesThisFrame);
        }
    }

    public void flushAttribRingChunk(ContextState st) {
        if (st.ringChunkBaseOffset == 0 || st.ringChunkUsedBlocks == 0) {
            st.ringChunkBaseOffset = 0;
            return;
        }
        final long dummyVBO = resourceManager.getOrCreateDummyVertexBuffer();
        if (dummyVBO != 0 && deferredUploadSink != null) {
            st.ringChunkStaging.position(0).limit(st.ringChunkUsedBlocks * RING_BLOCK_BYTES);
            deferredUploadSink.enqueuePreCopied(st.ringChunkStaging, dummyVBO, st.ringChunkBaseOffset);
            st.ringChunkStaging.clear();
        }
        st.ringChunkBaseOffset = 0;
        st.ringChunkUsedBlocks = 0;
    }

    private boolean intersectScissorTarget(int texture, int level, int[] scissorRect) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null) {
            LOG.warn("Missing texture metadata for draw attachment {} at mip {}, skipping draw", texture, level);
            return false;
        }
        scissorRect[ScissorClamp.W] = Math.min(scissorRect[ScissorClamp.W], PixelOps.mipLevelSize(meta.width(), level));
        scissorRect[ScissorClamp.H] = Math.min(scissorRect[ScissorClamp.H], TextureTransfers.mipHeight(meta, level));
        return true;
    }

    private boolean applyScissor(ContextState st, long rp) {
        // Draws and blits are mutually exclusive on a context, so its scratch rectangle is available here.
        final int[] scissorRect = st.blitRect;
        final int width, height;
        int source = st.minimumSourceFbo >= 0 ? st.minimumSourceFbo : st.boundFboId;
        if (source == 0) {
            width = frameManager.getFbo0Width();
            height = frameManager.getFbo0Height();
        } else {
            final FboState fbo = resourceManager.getFbo(source);
            if (fbo == null || (!fbo.hasAnyColor && fbo.depthTexture == 0)) {
                LOG.warn("No draw attachments for FBO {}, skipping draw", source);
                return false;
            }
            // SDL limits a pass to the intersection of its active attachment mip levels.
            scissorRect[ScissorClamp.W] = Integer.MAX_VALUE;
            scissorRect[ScissorClamp.H] = Integer.MAX_VALUE;
            for (int db : fbo.drawBuffers) {
                if (db < 0 || fbo.colorTextures[db] == 0) continue;
                if (!intersectScissorTarget(fbo.colorGlIds[db], fbo.colorLevels[db], scissorRect)) return false;
            }
            if (fbo.depthTexture != 0 && !intersectScissorTarget(fbo.depthGlId, fbo.depthLevel, scissorRect)) return false;
            width = scissorRect[ScissorClamp.W];
            height = scissorRect[ScissorClamp.H];
        }

        if (st.scissorEnabled) {
            if (!ScissorClamp.clamp(st.scissorX, st.scissorY, st.scissorW, st.scissorH, width, height, scissorRect)) return false;
            if (source == 0) scissorRect[ScissorClamp.Y] = height - scissorRect[ScissorClamp.Y] - scissorRect[ScissorClamp.H];
        } else {
            scissorRect[ScissorClamp.X] = scissorRect[ScissorClamp.Y] = 0;
            scissorRect[ScissorClamp.W] = width;
            scissorRect[ScissorClamp.H] = height;
        }
        if (st.minimumSourceFbo >= 0) {
            var target = resourceManager.getFbo(st.boundFboId);
            if (!ScissorClamp.clamp(scissorRect[ScissorClamp.X], scissorRect[ScissorClamp.Y],
                scissorRect[ScissorClamp.W], scissorRect[ScissorClamp.H], target.width, target.height, scissorRect)) return false;
        }
        FullscreenPass.setScissor(rp, st, scissorRect[ScissorClamp.X], scissorRect[ScissorClamp.Y],
            scissorRect[ScissorClamp.W], scissorRect[ScissorClamp.H]);
        return true;
    }

    public boolean applyPipelineAndState(ContextState st) {
        return applyPipelineAndState(st, frameManager.frame());
    }

    public boolean applyPipelineAndState(ContextState st, FrameState f) {
        if (!RenderProfiling.isEnabled()) {
            return applyPipelineAndStateImpl(st, f);
        }
        long sdlApplyStateToken1 = RenderProfiling.beginCpu(Z_SDL_APPLY_STATE);
        try {
            return applyPipelineAndStateImpl(st, f);
        } finally {
            RenderProfiling.endCpu(sdlApplyStateToken1);
        }
    }


    private boolean applyPipelineAndStateImpl(ContextState st, FrameState f) {
        if (RenderProfiling.isEnabled()) frameManager.noteStateApply();
        if (RenderCaptures.wants(CaptureEvidence.STATE) && Thread.currentThread() == GLStateManager.getMainThread()) {
            StateSyncVerifier.verify(
                GLSMVertexInput.getBoundVAO(), st.boundVAO,
                GLSMFramebuffer.getDrawFramebuffer(), st.boundFboId,
                GLSMFramebuffer.getReadFramebuffer(), st.boundReadFboId,
                GLSMTextures.getActiveTextureUnit(), st.activeTextureUnit);
        }
        final long rp = f.renderPass;
        final long rpGeneration = f.renderPassGeneration;
        if (rp == 0) {
            LOG.warn("applyPipelineAndState: rp==0 for boundProgram={} boundFbo={}; draw skipped", st.boundProgram, st.boundFboId);
            return false;
        }
        if (st.pipeline.cullEnabled && st.pipeline.cullAll) {
            LOG.warn("applyPipelineAndState: cullAll for boundProgram={} cullFaceMode=0x{}; draw skipped", st.boundProgram, Integer.toHexString(st.pipeline.cullFaceMode));
            return false;
        }

        if (st.attribDefaultsDirtyMask != 0 && st.deferUploads && deferredUploadSink != null) {
            advanceAttribDefaultsRing(st);
        }

        final long rpGen = f.renderPassGeneration;
        if (rpGen != st.lastAppliedRenderPassGen) {
            st.lastAppliedRenderPassGen = rpGen;
            st.viewportDirty = true;
            st.scissorDirty = true;
            st.blendColorDirty = true;
            st.lastBoundPipeline = 0;
            st.lastAppliedStencilRef = Integer.MIN_VALUE;
            st.lastBoundEboHandle = 0;
            st.lastBoundEboIndexSize = -1;
            st.lastAppliedSamplerBindGen = -1;
            st.lastAppliedSamplerProgram = 0;
            st.lastFragSamplerProgram = 0;
            st.lastVertSamplerProgram = 0;
            st.lastAppliedStorageTexBindGen = -1;
            st.lastAppliedStorageTexProgram = 0;
            st.lastFragStorageTexProgram = 0;
            st.lastVertStorageTexProgram = 0;
            st.lastAppliedStorageBufBindGen = -1;
            st.lastAppliedStorageBufProgram = 0;
            st.lastFragStorageBufProgram = 0;
            st.lastVertStorageBufProgram = 0;
            st.lastAppliedVboBindGen = -1;
            st.lastAppliedVboBindProgram = 0;
            st.lastAppliedVboBindCb = 0;
        }

        final boolean renderingToFbo = st.boundFboId != 0 && st.minimumSourceFbo != 0;
        if (st.viewportDirty && (st.viewportW <= 0 || st.viewportH <= 0)) return false;
        int queried = st.boundProgramObj == null ? 0 : st.boundProgramObj.graphicsLengthSlots();
        st.pipeline.setEmptyStorageSlots(st.emptyStorageSlots(resourceManager, queried));
        final long pipeline = st.pipeline.getOrCreatePipeline(pipelineStore, st, renderingToFbo);
        if (pipeline == 0) {
            LOG.warn("applyPipelineAndState: pipeline==0 for boundProgram={} vs={} fs={} inputMask=0x{}; draw skipped",
                st.boundProgram, st.pipeline.vertexShader, st.pipeline.fragmentShader,
                Integer.toHexString(st.pipeline.shaderInputMask));
            return false;
        }
        if (pipeline != st.lastBoundPipeline) {
            if (RenderProfiling.isEnabled()) frameManager.noteBatchBreakPipeline();
            SDL_BindGPUGraphicsPipeline(rp, pipeline);
            st.lastBoundPipeline = pipeline;
            st.lastAppliedSamplerProgram = 0;
            st.lastAppliedSamplerCb = 0;
            st.lastAppliedStorageTexProgram = 0;
            st.lastAppliedStorageTexCb = 0;
            st.lastAppliedStorageBufProgram = 0;
            st.lastAppliedStorageBufCb = 0;
        }

        if (st.viewportDirty) {
            final float vpY;
            final float vpH;
            if (renderingToFbo) {
                vpY = st.viewportY + st.viewportH;
                vpH = -st.viewportH;
            } else {
                vpY = frameManager.getFbo0Height() - st.viewportY - st.viewportH;
                vpH = st.viewportH;
            }
            final long addr = st.cachedViewport.address();
            MemoryAccess.putFloat(addr + SDL_GPUViewport.X, st.viewportX);
            MemoryAccess.putFloat(addr + SDL_GPUViewport.Y, vpY);
            MemoryAccess.putFloat(addr + SDL_GPUViewport.W, st.viewportW);
            MemoryAccess.putFloat(addr + SDL_GPUViewport.H, vpH);
            MemoryAccess.putFloat(addr + SDL_GPUViewport.MIN_DEPTH, st.viewportDepthNear);
            MemoryAccess.putFloat(addr + SDL_GPUViewport.MAX_DEPTH, st.viewportDepthFar);
            SDL_SetGPUViewport(rp, st.cachedViewport);
            st.viewportDirty = false;
        }

        if (st.scissorDirty) {
            if (!applyScissor(st, rp)) return false;
            st.scissorDirty = false;
        }

        if (st.blendColorDirty) {
            if (st.pipeline.usesBlendConstants()) {
                final long addr = st.cachedBlendColor.address();
                MemoryAccess.putFloat(addr + SDL_FColor.R, st.blendColorR);
                MemoryAccess.putFloat(addr + SDL_FColor.G, st.blendColorG);
                MemoryAccess.putFloat(addr + SDL_FColor.B, st.blendColorB);
                MemoryAccess.putFloat(addr + SDL_FColor.A, st.blendColorA);
                SDL_SetGPUBlendConstants(rp, st.cachedBlendColor);
                st.blendColorDirty = false;
            }
        }

        if (st.pipeline.effectiveStencilTestEnabled() && st.stencilRef != st.lastAppliedStencilRef) {
            SDL_SetGPUStencilReference(rp, (byte) st.stencilRef);
            st.lastAppliedStencilRef = st.stencilRef;
        }

        final int shaderMask = st.pipeline.shaderInputMask;
        final ContextState.VAOState vao = st.currentVao;
        final int usedMask = shaderMask | vao.attribEnabledMask;
        final long applyCb = frameManager.getCommandBuffer(f);
        if (usedMask != 0 && (st.attribStateGen != st.lastAppliedVboBindGen || st.boundProgram != st.lastAppliedVboBindProgram || applyCb != st.lastAppliedVboBindCb)) {
            final int maxSlot = 31 - Integer.numberOfLeadingZeros(usedMask);
            final long dummyVBO = resourceManager.getOrCreateDummyVertexBuffer();
            if (dummyVBO == 0) {
                LOG.warn("applyPipelineAndState: getOrCreateDummyVertexBuffer()==0 for boundProgram={}; draw skipped", st.boundProgram);
                return false;
            }
            final int bindingSize = SDL_GPUBufferBinding.SIZEOF;
            final int validRange = (1 << (maxSlot + 1)) - 1;

            int rem = ~vao.attribEnabledMask & validRange;
            while (rem != 0) {
                final int i = Integer.numberOfTrailingZeros(rem);
                rem &= rem - 1;
                final long elemAddr = st.vboBindingsAddr + (long) i * bindingSize;
                MemoryAccess.putAddress(elemAddr + SDL_GPUBufferBinding.BUFFER, dummyVBO);
                MemoryAccess.putInt(elemAddr + SDL_GPUBufferBinding.OFFSET, st.attribDefaultsRingBase + attribDefaultOffset(st, i));
            }

            int resolvedBufferCount = 0;
            int enabled = vao.attribEnabledMask & validRange;
            while (enabled != 0) {
                final int i = Integer.numberOfTrailingZeros(enabled);
                enabled &= enabled - 1;
                final int b = vao.attribBinding[i];
                final int buffer = vao.bindingBuffer[b];
                int resolved = 0;
                while (resolved < resolvedBufferCount && st.resolvedVertexBufferIds[resolved] != buffer) resolved++;
                if (resolved == resolvedBufferCount) {
                    st.resolvedVertexBufferIds[resolved] = buffer;
                    final long handle = resourceManager.getBufferHandle(buffer);
                    st.resolvedVertexBufferHandles[resolved] = handle;
                    if (handle != 0) st.frameUses.add(handle);
                    resolvedBufferCount++;
                }
                final long vboHandle = st.resolvedVertexBufferHandles[resolved];
                final long elemAddr = st.vboBindingsAddr + (long) i * bindingSize;
                if (vboHandle != 0) {
                    MemoryAccess.putAddress(elemAddr + SDL_GPUBufferBinding.BUFFER, vboHandle);
                    MemoryAccess.putInt(elemAddr + SDL_GPUBufferBinding.OFFSET, PipelineCache.vertexOffsetBase(vao.bindingOffset[b]));
                } else {
                    MemoryAccess.putAddress(elemAddr + SDL_GPUBufferBinding.BUFFER, dummyVBO);
                    MemoryAccess.putInt(elemAddr + SDL_GPUBufferBinding.OFFSET, st.attribDefaultsRingBase + attribDefaultOffset(st, i));
                }
            }

            nSDL_BindGPUVertexBuffers(rp, 0, st.vboBindingsAddr, maxSlot + 1);
            st.lastAppliedVboBindGen = st.attribStateGen;
            st.lastAppliedVboBindProgram = st.boundProgram;
            st.lastAppliedVboBindCb = applyCb;
        }

        if (RenderProfiling.isEnabled() && st.boundProgram != 0
            && (st.boundProgram != st.lastAppliedSamplerProgram || st.samplerBindGen != st.lastAppliedSamplerBindGen || applyCb != st.lastAppliedSamplerCb)) {
            frameManager.noteBatchBreakSampler();
        }
        samplerBinder.bindSamplers(rp, st, applyCb);
        storageTextureBinder.bindStorageTextures(rp, st, applyCb);
        storageBufferBinder.bindStorageBuffers(rp, st, applyCb);

        if (st.boundProgram != 0) pushUniforms(rp, st, f);

        if (RenderCaptures.wants(CaptureEvidence.STATE) && f.renderPassGeneration != rpGeneration) {
            final String msg = "render pass ended during applyPipelineAndState (generation " + rpGeneration + " -> " + f.renderPassGeneration + "); the captured pass handle is dead";
            LOG.error(msg);
            throw new IllegalStateException(msg);
        }

        return true;
    }

    public void pushUniforms(long renderPass, ContextState st) {
        pushUniforms(renderPass, st, frameManager.frame());
    }

    public void pushUniforms(long renderPass, ContextState st, FrameState f) {
        if (!RenderProfiling.isEnabled()) {
            pushUniformsImpl(renderPass, st, f);
            return;
        }
        long sdlPushUniformsToken2 = RenderProfiling.beginCpu(Z_SDL_PUSH_UNIFORMS);
        try {
            pushUniformsImpl(renderPass, st, f);
        } finally {
            RenderProfiling.endCpu(sdlPushUniformsToken2);
        }
    }

    private void pushUniformsImpl(long renderPass, ContextState st, FrameState f) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null) return;
        final long cb = frameManager.getCommandBuffer(f);
        if (cb == 0) {
            LOG.warn("pushUniforms: getCommandBuffer()==0 for boundProgram={}; uniforms not pushed", st.boundProgram);
            return;
        }
        final int program = st.boundProgram;
        final boolean vsChanged = cb != st.lastPushedCbVs || program != st.lastPushedProgramVs;
        final boolean fsChanged = cb != st.lastPushedCbFs || program != st.lastPushedProgramFs;
        if (prog.vertexBlocks.hasNamedBlocks() || prog.fragmentBlocks.hasNamedBlocks()) {
            boolean vs = prog.vertexBlocks.hasNamedBlocks() && (vsChanged || st.uboRangeGen != st.lastPushedUboGenVs
                || hasCoherentWrites(st, prog.vertexBlocks));
            boolean fs = prog.fragmentBlocks.hasNamedBlocks() && (fsChanged || st.uboRangeGen != st.lastPushedUboGenFs
                || hasCoherentWrites(st, prog.fragmentBlocks));
            if (vs) {
                pushNamedBlocks(cb, st, prog.vertexBlocks, true);
                st.lastPushedCbVs = cb;
                st.lastPushedProgramVs = program;
                st.lastPushedUboGenVs = st.uboRangeGen;
            }
            if (fs) {
                pushNamedBlocks(cb, st, prog.fragmentBlocks, false);
                st.lastPushedCbFs = cb;
                st.lastPushedProgramFs = program;
                st.lastPushedUboGenFs = st.uboRangeGen;
            }
            if (!vs && !fs && RenderProfiling.isEnabled()) frameManager.noteExternalUboPushSkipped();
            if (prog.vertexUboSize == 0 && prog.fragmentUboSize == 0) return;
        }
        final UniformStaging us = st.uniformStaging(prog);
        final boolean vsNeeds = us.vsUniformBuf != null && (us.vsUniformDirty || vsChanged);
        final boolean fsNeeds = us.fsUniformBuf != null && (us.fsUniformDirty || fsChanged);
        if (!vsNeeds && !fsNeeds) {
            if (RenderProfiling.isEnabled()) frameManager.noteUniformPushSkipped();
            return;
        }
        if (vsNeeds) {
            us.vsUniformBuf.position(0).limit(prog.vertexUboSize);
            SDL_PushGPUVertexUniformData(cb, prog.vertexBlocks.defaultSlot(), us.vsUniformBuf);
            us.vsUniformDirty = false;
            st.lastPushedCbVs = cb;
            st.lastPushedProgramVs = program;
            if (RenderProfiling.isEnabled()) frameManager.noteUniformPushBytes(prog.vertexUboSize);
        }
        if (fsNeeds) {
            us.fsUniformBuf.position(0).limit(prog.fragmentUboSize);
            SDL_PushGPUFragmentUniformData(cb, prog.fragmentBlocks.defaultSlot(), us.fsUniformBuf);
            us.fsUniformDirty = false;
            st.lastPushedCbFs = cb;
            st.lastPushedProgramFs = program;
            if (RenderProfiling.isEnabled()) frameManager.noteUniformPushBytes(prog.fragmentUboSize);
        }
    }

    private boolean hasCoherentWrites(ContextState state, Stage stage) {
        // Coherent CPU writes do not issue a flush or change the binding generation.
        int flags = GL44.GL_MAP_COHERENT_BIT | GL30.GL_MAP_WRITE_BIT;
        for (int i = 0; i < stage.slots().length; i++) {
            if (i == stage.defaultSlot()) continue;
            var mapped = resourceManager.getPersistentMapping(state.boundUboByIndex[stage.slots()[i]]);
            if (mapped != null && (mapped.accessFlags & flags) == flags) return true;
        }
        return false;
    }

    private void pushNamedBlocks(long cb, ContextState state, Stage stage, boolean vertex) {
        for (int i = 0; i < stage.slots().length; i++) {
            if (i == stage.defaultSlot()) continue;
            int binding = stage.slots()[i];
            int size = stage.blocks()[i].size();
            ByteBuffer view = frameManager.uniformBlockView(state, binding, size);
            if (view == null || view.remaining() != size) {
                LOG.warn("Missing or incomplete uniform block {} at binding {} in program {} ({} bytes required)",
                    stage.blocks()[i].name(), binding, state.boundProgram, size);
                continue;
            }
            if (vertex) SDL_PushGPUVertexUniformData(cb, i, view);
            else SDL_PushGPUFragmentUniformData(cb, i, view);
            if (RenderProfiling.isEnabled()) {
                frameManager.noteExternalUboPush();
                frameManager.noteUniformPushBytes(size);
            }
        }
    }

    public float[] reuseOrAlloc(ContextState st, int location, int length) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || location < 0 || location >= prog.uniformSlotCount) return null;
        if (prog.arrayLenBySlot[location] > 0) return st.uniformStaging(prog).arrayScratch(location, length);
        final float[] existing = st.uniformStaging(prog).uniformDataBySlot[location];
        if (existing != null && existing.length == length) return existing;
        return new float[length];
    }

    public void putFloatUniform(ContextState st, int location, float[] data) {
        if (st.boundProgramObj.isBooleanUniform(location)) {
            // -0.0f has the same bits as Integer.MIN_VALUE but a different truth value.
            for (int i = 0; i < data.length; i++) data[i] = Float.intBitsToFloat(data[i] == 0f ? 0 : 1);
        }
        putUniform(st, location, data);
    }

    public void putIntUniform(ContextState st, int location, float[] data) {
        if (st.boundProgramObj.isBooleanUniform(location)) {
            for (int i = 0; i < data.length; i++) {
                data[i] = Float.intBitsToFloat(Float.floatToRawIntBits(data[i]) == 0 ? 0 : 1);
            }
        }
        putUniform(st, location, data);
    }

    public void putUniformFv(ContextState st, int location, FloatBuffer value) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || location < 0 || location >= prog.uniformSlotCount) return;
        final int n = value.remaining();
        final int pos = value.position();
        if (prog.arrayLenBySlot[location] > 0) {
            final float[] v = st.uniformStaging(prog).arrayScratch(location, n);
            value.get(pos, v);
            putFloatUniform(st, location, v);
            return;
        }
        final float[] existing = st.uniformStaging(prog).uniformDataBySlot[location];
        if (existing != null && existing.length == n) {
            if (!contentEquals(existing, value, pos, n)) {
                value.get(pos, existing);
            } else if (prog.anyBlockMemberInfo(location) == null) {
                return;
            }
            putFloatUniform(st, location, existing);
            return;
        }
        final float[] v = new float[n];
        value.get(pos, v);
        putFloatUniform(st, location, v);
    }

    static boolean contentEquals(float[] existing, FloatBuffer value, int pos, int n) {
        for (int i = 0; i < n; i++) {
            if (Float.floatToRawIntBits(existing[i]) != Float.floatToRawIntBits(value.get(pos + i))) return false;
        }
        return true;
    }

    public void flushUniformBlocks(ContextState st) {
        for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
            flushUniformBlock(st, b);
        }
        frameManager.endCopyPassIfActive();
    }

    private void flushUniformBlock(ContextState st, int b) {
        final ContextState.UniformBlockState block = st.uniformBlocks[b];
        final int size = block.size;
        if (size == 0) return;
        if (block.glId == 0 || block.allocSize < size) {
            block.glId = resourceManager.genBuffer();
            resourceManager.createBuffer(block.glId, SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ, size);
            block.allocSize = size;

            st.boundSsboByIndex[PerFrameBlockInjector.BLOCK_BINDINGS[b]] = block.glId;
            st.ssboBindGen++;

            block.staging(size);
            block.dirty = true;
        }

        if (!block.dirty) return;
        final ByteBuffer bytes = block.bytes();
        if (bytes == null) return;
        final long handle = resourceManager.getBufferHandle(block.glId);
        if (handle == 0) return;
        final long copyPass = frameManager.ensureCopyPass(FrameManager.PASS_END_UNIFORM_BLOCK);
        if (copyPass == 0) return;

        bytes.position(0).limit(Math.min(size, bytes.capacity()));

        resourceManager.uploadToBuffer(copyPass, bytes, handle, 0, true);
        block.dirty = false;
        block.flushedThisFrame = true;
        if (RenderProfiling.isEnabled()) frameManager.noteUniformBlockFlush(b, size);
    }

    private void notePerFrameBlockDrift(ShaderManager.ProgramObject prog, int location) {
        final String name = prog.locationToName.getOrDefault(location, "?");
        RenderCaptures.event(CaptureEvidence.STATE, "sdl_uniform_after_upload",
            () -> Map.of("name", name, "location", location), CaptureStackSite.CHANGE);
    }

    public void putUniform(ContextState st, int location, float[] data) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || location < 0 || location >= prog.uniformSlotCount) return;
        if (prog.arrayLenBySlot[location] > 0) {
            putArrayElements(st, prog, location, data);
            return;
        }
        final UniformStaging us = st.uniformStaging(prog);
        final int len = data.length;
        final long valueKey = Hashing.uniformValue(data);
        if (RenderProfiling.isEnabled()) st.slotWrites++;
        final float[] existing = us.uniformDataBySlot[location];
        final boolean unchanged = us.uniformValueHashBySlot[location] == valueKey
            && (existing == data || Arrays.equals(existing, data));
        us.uniformDataBySlot[location] = data;
        us.uniformValueHashBySlot[location] = valueKey;
        for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
            final UniformMemberInfo info = prog.blockInfoBySlot[b][location];
            if (info == null) continue;
            final int words = info.wordsPerElement();
            if (words <= 0 || len < words) return;
            final ContextState.UniformBlockState block = st.uniformBlocks[b];
            if (prog.blockSize[b] > block.size) block.size = prog.blockSize[b];
            final FloatBuffer blockFb = block.staging(prog.blockSize[b]);

            final long blockKey = sharedUniformKey(info, valueKey);
            if (block.matches(info.offset(), info.size(), blockKey)) {
                if (RenderProfiling.isEnabled()) st.slotWritesElided++;
                return;
            }
            writeMember(st, prog, blockFb, prog.blockSize[b], info, data, location, false);
            block.cacheWrite(info.offset(), info.size(), blockKey);
            block.dirty = true;
            if (RenderCaptures.wants(CaptureEvidence.STATE) && b == PerFrameBlockInjector.BLOCK_PER_FRAME && block.flushedThisFrame) {
                notePerFrameBlockDrift(prog, location);
            }
            return;
        }
        if (unchanged) {
            if (RenderProfiling.isEnabled()) st.slotWritesElided++;
            return;
        }
        writeStages(st, prog, us, location, data);
    }

    private void putArrayElements(ContextState st, ShaderManager.ProgramObject prog, int location, float[] data) {
        final int len = prog.arrayLenBySlot[location];
        final int index = prog.arrayIndexBySlot[location];
        final int base = location - index;
        final UniformMemberInfo baseInfo = prog.memberInfo(base);
        final int floatsPerElement = baseInfo.wordsPerElement();
        final int count = Math.min(data.length / floatsPerElement, len - index);
        if (count <= 0) return;
        if (RenderProfiling.isEnabled()) st.slotWrites++;
        final UniformStaging us = st.uniformStaging(prog);
        final int start = index * floatsPerElement;
        final int floats = count * floatsPerElement;
        float[] storage = us.uniformDataBySlot[base];
        final boolean fresh = storage == null;
        long storageHash;
        if (fresh) {
            storage = us.uniformDataBySlot[base] = new float[len * floatsPerElement];
            storageHash = Hashing.emptyUniformArray(len);
        } else {
            storageHash = us.uniformValueHashBySlot[base];
        }
        boolean changed = fresh;
        for (int i = 0; i < floats; i++) {
            final int oldBits = Float.floatToRawIntBits(storage[start + i]);
            final int newBits = Float.floatToRawIntBits(data[i]);
            if (oldBits == newBits) continue;
            storageHash ^= Hashing.arrayHashTerm(start + i, oldBits) ^ Hashing.arrayHashTerm(start + i, newBits);
            storage[start + i] = data[i];
            changed = true;
        }
        final long previousHash = us.uniformValueHashBySlot[base];
        us.uniformValueHashBySlot[base] = storageHash;
        boolean sharedBlockChanged = false;
        for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
            final UniformMemberInfo blockBase = prog.blockInfoBySlot[b][base];
            if (blockBase == null) continue;
            final ContextState.UniformBlockState block = st.uniformBlocks[b];
            if (prog.blockSize[b] > block.size) block.size = prog.blockSize[b];
            final FloatBuffer blockFb = block.staging(prog.blockSize[b]);
            final int offset = blockBase.offset();
            final int size = blockBase.size();
            final long valueKey = sharedUniformKey(blockBase, storageHash);
            if (block.matches(offset, size, valueKey)) continue;
            if (!fresh && block.matches(offset, size, sharedUniformKey(blockBase, previousHash))) {
                writeMember(st, prog, blockFb, prog.blockSize[b], prog.blockInfoBySlot[b][location], data, location, false);
            } else {
                // Another program may have overwritten other elements in the shared block.
                writeMember(st, prog, blockFb, prog.blockSize[b], blockBase, storage, base, false);
            }
            block.cacheWrite(offset, size, valueKey);
            sharedBlockChanged = true;
            block.dirty = true;
            if (RenderCaptures.wants(CaptureEvidence.STATE) && b == PerFrameBlockInjector.BLOCK_PER_FRAME && block.flushedThisFrame) {
                notePerFrameBlockDrift(prog, base);
            }
        }
        if (changed) {
            writeStages(st, prog, us, location, data);
        } else if (!sharedBlockChanged && RenderProfiling.isEnabled()) {
            st.slotWritesElided++;
        }
    }

    private void writeStages(ContextState st, ShaderManager.ProgramObject prog, UniformStaging us, int location, float[] data) {
        final UniformMemberInfo vs = prog.vsInfoBySlot[location];
        if (vs != null && us.vsUniformFb != null) {
            writeMember(st, prog, us.vsUniformFb, prog.vertexUboSize, vs, data, location, true);
            us.vsUniformDirty = true;
        }
        final UniformMemberInfo fs = prog.fsInfoBySlot[location];
        if (fs != null && us.fsUniformFb != null) {
            writeMember(st, prog, us.fsUniformFb, prog.fragmentUboSize, fs, data, location, false);
            us.fsUniformDirty = true;
        }
    }

    private static long sharedUniformKey(UniformMemberInfo info, long valueHash) {
        final long layout = Hashing.fmix64(Hashing.packHiLo(info.arrayStride(), info.baseType()),
            Hashing.packHiLo(info.vectorSize(), info.columns()));
        return Hashing.fmix64(layout, valueHash);
    }

    public void storeMatrix(ContextState st, int location, boolean transpose, FloatBuffer value, int size) {
        if (location < 0) return;
        final int n = value.remaining();
        final int floatsPerMatrix = size * size;
        final int count = n / floatsPerMatrix;
        if (count == 0) {
            final float[] v = reuseOrAlloc(st, location, n);
            if (v == null) return;
            value.get(value.position(), v);
            putUniform(st, location, v);
            return;
        }
        final float[] out = reuseOrAlloc(st, location, count * floatsPerMatrix);
        if (out == null) return;
        MatrixMarshal.marshalMatrixToColumnMajor(value, value.position(), count, size, transpose, out, 0);
        putUniform(st, location, out);
    }

    private void writeMember(ContextState st, ShaderManager.ProgramObject prog, FloatBuffer ubo, int uboSize, UniformMemberInfo info, float[] data, int loc, boolean isVs) {
        final int floatsPerElement = info.wordsPerElement();
        if (floatsPerElement <= 0) return;
        final int srcCount = info.arrayStride() > 0
            ? Math.min(data.length / floatsPerElement, info.arrayLen())
            : data.length / floatsPerElement;
        if (srcCount <= 0) return;
        final int dataBytes = srcCount * floatsPerElement * 4;
        final int avail = uboSize - info.offset();
        if (dataBytes > avail) {
            throw new IllegalStateException("Uniform overflows UBO: prog=" + st.boundProgram + " loc=" + loc + " name='" + prog.locationToName.getOrDefault(loc, "?") + "' dataBytes=" + dataBytes + " availFromOffset=" + avail + " stage=" + (isVs ? "VS" : "FS"));
        }
        Std140Writer.write(ubo, info, data, srcCount);
    }
}
