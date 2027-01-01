package dhj.embeddedt.embeddium.api.shader.buffer;

import net.minecraft.block.state.IBlockState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;

import javax.annotation.Nullable;

/** Immutable shader metadata for one vanilla-format quad. */
public final class VanillaQuadContext {
    private final int localPosX;
    private final int localPosY;
    private final int localPosZ;
    private final int blockStateId;
    private final short renderType;
    private final byte lightValue;
    /** Keeps a constituent block state until its shader ID can be resolved for the active pack. */
    private final @Nullable IBlockState deferredBlockState;
    /** Preserves an explicit shader material override while deferred state data is resolved. */
    private final boolean blockStateIdOverridden;
    private final boolean allowRenderPassOptimization;
    private final @Nullable Material renderMaterial;

    public VanillaQuadContext(int localPosX, int localPosY, int localPosZ, int blockStateId, short renderType, byte lightValue) {
        this(localPosX, localPosY, localPosZ, blockStateId, renderType, lightValue, null, false, true, null);
    }

    /** Creates a context whose block ID and light value will be resolved during chunk conversion. */
    public VanillaQuadContext(int localPosX, int localPosY, int localPosZ, IBlockState deferredBlockState, short renderType) {
        this(localPosX, localPosY, localPosZ, -1, renderType, (byte) 0, deferredBlockState, false, true, null);
    }

    /** Captures metadata already evaluated at block render entry in one immutable context. */
    public VanillaQuadContext(int localPosX, int localPosY, int localPosZ, int blockStateId, short renderType,
                              byte lightValue, @Nullable IBlockState deferredBlockState,
                              boolean allowRenderPassOptimization, @Nullable Material renderMaterial) {
        this(localPosX, localPosY, localPosZ, blockStateId, renderType, lightValue, deferredBlockState,
                false, allowRenderPassOptimization && renderMaterial == null, renderMaterial);
    }

    private VanillaQuadContext(
            int localPosX,
            int localPosY,
            int localPosZ,
            int blockStateId,
            short renderType,
            byte lightValue,
            @Nullable IBlockState deferredBlockState,
            boolean blockStateIdOverridden,
            boolean allowRenderPassOptimization,
            @Nullable Material renderMaterial
    ) {
        this.localPosX = localPosX;
        this.localPosY = localPosY;
        this.localPosZ = localPosZ;
        this.blockStateId = blockStateId;
        this.renderType = renderType;
        this.lightValue = lightValue;
        this.deferredBlockState = deferredBlockState;
        this.blockStateIdOverridden = blockStateIdOverridden;
        this.allowRenderPassOptimization = allowRenderPassOptimization;
        this.renderMaterial = renderMaterial;
    }

    public int localPosX() {
        return this.localPosX;
    }

    public int localPosY() {
        return this.localPosY;
    }

    public int localPosZ() {
        return this.localPosZ;
    }

    public int blockStateId() {
        return this.blockStateId;
    }

    /** Returns the block state awaiting shader ID and light resolution, if present. */
    @Nullable
    public IBlockState deferredBlockState() {
        return this.deferredBlockState;
    }

    /** Applies an explicit shader material override to this quad context. */
    public VanillaQuadContext withBlockStateId(int blockStateId) {
        if (this.deferredBlockState == null && this.blockStateId == blockStateId) {
            return this;
        }

        return new VanillaQuadContext(
                this.localPosX,
                this.localPosY,
                this.localPosZ,
                blockStateId,
                this.renderType,
                this.lightValue,
                this.deferredBlockState,
                true,
                this.allowRenderPassOptimization,
                this.renderMaterial
        );
    }

    /** Resolves this context against the active world slice while keeping explicit ID overrides. */
    public VanillaQuadContext withResolvedBlockState(int blockStateId, byte lightValue) {
        return new VanillaQuadContext(
                this.localPosX,
                this.localPosY,
                this.localPosZ,
                this.blockStateIdOverridden ? this.blockStateId : blockStateId,
                this.renderType,
                lightValue,
                null,
                false,
                this.allowRenderPassOptimization,
                this.renderMaterial
        );
    }

    /** Returns whether the quad may move to a cheaper pass than the caller selected. */
    public boolean allowRenderPassOptimization() {
        return this.allowRenderPassOptimization;
    }

    /** Keeps an explicitly selected render pass during chunk conversion. */
    public VanillaQuadContext keepRenderPass() {
        return new VanillaQuadContext(this.localPosX, this.localPosY, this.localPosZ, this.blockStateId,
                this.renderType, this.lightValue, this.deferredBlockState, this.blockStateIdOverridden, false, this.renderMaterial);
    }

    /** Carries a pack-selected material through immediate and deferred vanilla vertex conversion. */
    public VanillaQuadContext withRenderMaterial(Material material) {
        return new VanillaQuadContext(this.localPosX, this.localPosY, this.localPosZ, this.blockStateId,
                this.renderType, this.lightValue, this.deferredBlockState, this.blockStateIdOverridden, false, material);
    }

    @Nullable
    public Material renderMaterial() {
        return this.renderMaterial;
    }

    public short renderType() {
        return this.renderType;
    }

    public byte lightValue() {
        return this.lightValue;
    }
}
