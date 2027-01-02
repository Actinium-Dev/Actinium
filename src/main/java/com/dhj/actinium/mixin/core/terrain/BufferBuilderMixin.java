package com.dhj.actinium.mixin.core.terrain;

import com.dhj.actinium.mixinterface.features.iris.ParticleVertexRange;
import com.dhj.actinium.render.ProjectiveTexCoordBuffer;
import com.dhj.actinium.render.ProjectiveTexCoordWriter;
import com.dhj.actinium.render.terrain.compile.ChunkBufferBuilder;
import com.dhj.actinium.render.vertex.DirectBufferAddress;
import com.dhj.actinium.render.vertex.FastVertexLayout;
import com.dhj.actinium.render.vertex.VertexWriter;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.rendering.tesr.SharedVertexLayout;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.celeritas.buffer.ShaderMaterialOverrideState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.List;

@Mixin(BufferBuilder.class)
public abstract class BufferBuilderMixin implements BufferBuilderExtension, ProjectiveTexCoordBuffer, ITessellatorData, ParticleVertexRange {
    @Shadow
    private ByteBuffer byteBuffer;

    @Shadow
    private IntBuffer rawIntBuffer;

    @Shadow
    private ShortBuffer rawShortBuffer;

    @Shadow
    private int vertexCount;

    @Shadow
    private VertexFormat vertexFormat;

    @Shadow
    private int vertexFormatIndex;

    @Shadow
    private VertexFormatElement vertexFormatElement;

    @Shadow
    private int drawMode;

    @Shadow
    private boolean isDrawing;

    @Shadow
    private boolean noColor;

    @Shadow
    private double xOffset;

    @Shadow
    private double yOffset;

    @Shadow
    private double zOffset;

    @Shadow
    public abstract void reset();

    @Invoker("nextVertexFormatIndex")
    protected abstract void actinium$nextVertexFormatIndex();

    @Unique
    private long actinium$bufferAddress;

    @Unique
    private VertexWriter actinium$currentWriter;

    @Unique
    private List<VanillaQuadContext> actinium$quadContexts;

    @Unique
    private @Nullable VanillaQuadContext actinium$activeQuadContext;

    @Unique
    private boolean actinium$hasPendingQuadContext;

    @Unique
    private int actinium$pendingLocalX, actinium$pendingLocalY, actinium$pendingLocalZ, actinium$pendingBlockStateId;

    @Unique
    private short actinium$pendingRenderType;

    @Unique
    private byte actinium$pendingLightValue;

    @Unique
    private @Nullable IBlockState actinium$pendingDeferredState;

    @Unique
    private boolean actinium$pendingAllowOptimization;

    @Unique
    private @Nullable Material actinium$pendingMaterial;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void actinium$init(int bufferSizeIn, CallbackInfo ci) {
        this.actinium$quadContexts = new ObjectArrayList<>();
        this.actinium$refreshBufferAddress();
    }

    @Inject(method = "growBuffer", at = @At("TAIL"))
    private void actinium$growBuffer(int increaseAmount, CallbackInfo ci) {
        this.actinium$refreshBufferAddress();
    }

    // Vanilla owns copying and cursor restoration. If a transformer replaces the
    // 2 MiB quantum, keep its policy and the existing address refresh at TAIL.
    @ModifyExpressionValue(method = "growBuffer(I)V", at = @At(value = "CONSTANT", args = "intValue=2097152"),
        require = 0, allow = 1)
    private int actinium$chunkGrowthIncrement(int original) {
        return (Object) this instanceof ChunkBufferBuilder
            ? ChunkBufferBuilder.growthIncrement(this.byteBuffer.capacity(), original)
            : original;
    }

    @Unique
    private void actinium$refreshBufferAddress() {
        this.actinium$bufferAddress = DirectBufferAddress.of(this.byteBuffer);
    }

    /**
     * One range check per attribute write reproduces the original per-store bounds
     * semantics (contiguous span ending at offset + componentCount * type size). An
     * out-of-range cursor means the active format changed without a realigning reset.
     */
    @Unique
    private int actinium$writeOffset(int componentCount) {
        int[] offsets = ((FastVertexLayout) (Object) this.vertexFormat).actinium$offsets();
        int index = this.vertexFormatIndex;
        if (index < 0 || index >= offsets.length) {
            throw new IllegalStateException(
                "BufferBuilder element cursor " + index + " is out of sync with format " + this.vertexFormat);
        }
        int offset = this.vertexCount * this.vertexFormat.getSize() + offsets[index];
        int end = offset + componentCount * this.vertexFormatElement.getType().getSize();
        int limit = this.byteBuffer.limit();
        if (end > limit) {
            throw new IndexOutOfBoundsException(
                "Vertex write [" + offset + ", " + end + ") exceeds buffer limit " + limit);
        }
        return offset;
    }

    @Inject(method = "begin", at = @At("HEAD"))
    private void actinium$begin(int glMode, VertexFormat format, CallbackInfo ci) {
        this.actinium$quadContexts.clear();
        this.actinium$clearActiveQuadContext();
    }

    @Inject(method = "begin", at = @At("TAIL"))
    private void actinium$selectFirstWriter(int glMode, VertexFormat format, CallbackInfo ci) {
        this.actinium$currentWriter = ((FastVertexLayout) (Object) format).actinium$writers()[this.vertexFormatIndex];
    }

    @Inject(method = "addVertexData", at = @At("TAIL"))
    private void actinium$addVertexData(int[] vertexData, CallbackInfo ci) {
        if (this.actinium$hasActiveQuadContext()) {
            this.actinium$recordBulkQuads(vertexData.length / this.vertexFormat.getIntegerSize());
        }
    }

    @Inject(method = "putBulkData", at = @At("TAIL"), remap = false)
    private void actinium$putBulkData(ByteBuffer data, CallbackInfo ci) {
        if (this.actinium$hasActiveQuadContext()) {
            this.actinium$recordBulkQuads(data.limit() / this.vertexFormat.getSize());
        }
    }

    @Unique
    private void actinium$recordBulkQuads(int addedVertices) {
        if (this.drawMode != GL11.GL_QUADS) return;
        int previousQuads = (this.vertexCount - addedVertices) / 4;
        int currentQuads = this.vertexCount / 4;
        if (previousQuads >= currentQuads) return;
        VanillaQuadContext context = this.actinium$snapshotQuadContext();
        for (int quad = previousQuads; quad < currentQuads; quad++) {
            this.actinium$quadContexts.add(context);
        }
    }

    @Inject(method = "endVertex", at = @At("TAIL"))
    private void actinium$endVertex(CallbackInfo ci) {
        if (this.actinium$hasActiveQuadContext() && this.drawMode == GL11.GL_QUADS && (this.vertexCount & 3) == 0) {
            this.actinium$quadContexts.add(this.actinium$snapshotQuadContext());
        }
    }

    @Unique
    private VanillaQuadContext actinium$snapshotQuadContext() {
        int shaderOverrideBlockId = ShaderMaterialOverrideState.getBlockId();
        if (this.actinium$hasPendingQuadContext) {
            this.actinium$activeQuadContext = new VanillaQuadContext(
                    this.actinium$pendingLocalX, this.actinium$pendingLocalY, this.actinium$pendingLocalZ,
                    this.actinium$pendingBlockStateId, this.actinium$pendingRenderType, this.actinium$pendingLightValue,
                    this.actinium$pendingDeferredState, this.actinium$pendingAllowOptimization, this.actinium$pendingMaterial);
            this.actinium$clearPendingQuadContext();
        }
        return shaderOverrideBlockId >= 0
                ? this.actinium$activeQuadContext.withBlockStateId(shaderOverrideBlockId)
                : this.actinium$activeQuadContext;
    }

    @Unique
    private boolean actinium$hasActiveQuadContext() {
        return this.actinium$hasPendingQuadContext || this.actinium$activeQuadContext != null;
    }

    @Unique
    private void actinium$clearPendingQuadContext() {
        this.actinium$hasPendingQuadContext = false;
        this.actinium$pendingDeferredState = null;
        this.actinium$pendingMaterial = null;
    }

    @Unique
    private void actinium$clearActiveQuadContext() {
        this.actinium$clearPendingQuadContext();
        this.actinium$activeQuadContext = null;
    }

    @Overwrite
    public BufferBuilder pos(double x, double y, double z) {
        this.actinium$currentWriter.writePosition(
            this.actinium$bufferAddress + this.actinium$writeOffset(3),
            x, y, z, this.xOffset, this.yOffset, this.zOffset);
        this.actinium$nextVertexFormatIndex();
        return (BufferBuilder) (Object) this;
    }

    @Overwrite
    public BufferBuilder color(int red, int green, int blue, int alpha) {
        if (this.noColor) {
            return (BufferBuilder) (Object) this;
        }
        this.actinium$currentWriter.writeColor(
            this.actinium$bufferAddress + this.actinium$writeOffset(4), red, green, blue, alpha);
        this.actinium$nextVertexFormatIndex();
        return (BufferBuilder) (Object) this;
    }

    @Overwrite
    public BufferBuilder tex(double u, double v) {
        this.actinium$currentWriter.writeTexCoord(
            this.actinium$bufferAddress + this.actinium$writeOffset(2), u, v);
        this.actinium$nextVertexFormatIndex();
        return (BufferBuilder) (Object) this;
    }

    @Overwrite
    public BufferBuilder normal(float x, float y, float z) {
        this.actinium$currentWriter.writeNormal(
            this.actinium$bufferAddress + this.actinium$writeOffset(3), x, y, z);
        this.actinium$nextVertexFormatIndex();
        return (BufferBuilder) (Object) this;
    }

    @Overwrite
    public BufferBuilder lightmap(int skyLight, int blockLight) {
        this.actinium$currentWriter.writeLightmap(
            this.actinium$bufferAddress + this.actinium$writeOffset(2), skyLight, blockLight);
        this.actinium$nextVertexFormatIndex();
        return (BufferBuilder) (Object) this;
    }

    @Overwrite
    public void nextVertexFormatIndex() {
        FastVertexLayout layout = (FastVertexLayout) (Object) this.vertexFormat;
        int[] nextIndices = layout.actinium$nextIndices();
        int index = this.vertexFormatIndex;
        if (index < 0 || index >= nextIndices.length) {
            throw new IllegalStateException(
                "BufferBuilder element cursor " + index + " is out of sync with format " + this.vertexFormat);
        }
        int nextIndex = nextIndices[index];
        this.vertexFormatIndex = nextIndex;
        this.vertexFormatElement = this.vertexFormat.getElement(nextIndex);
        this.actinium$currentWriter = layout.actinium$writers()[nextIndex];
    }

    @Override
    public void actinium$setActiveQuadContext(@Nullable VanillaQuadContext context) {
        this.actinium$clearPendingQuadContext();
        this.actinium$activeQuadContext = context;
    }

    @Override
    public void actinium$setPendingQuadContext(int localX, int localY, int localZ, int blockStateId, short renderType,
                                              byte lightValue, @Nullable IBlockState deferredState,
                                              boolean allowRenderPassOptimization, @Nullable Material material) {
        this.actinium$activeQuadContext = null;
        this.actinium$pendingLocalX = localX;
        this.actinium$pendingLocalY = localY;
        this.actinium$pendingLocalZ = localZ;
        this.actinium$pendingBlockStateId = blockStateId;
        this.actinium$pendingRenderType = renderType;
        this.actinium$pendingLightValue = lightValue;
        this.actinium$pendingDeferredState = deferredState;
        this.actinium$pendingAllowOptimization = allowRenderPassOptimization;
        this.actinium$pendingMaterial = material;
        this.actinium$hasPendingQuadContext = true;
    }

    @Override
    public List<VanillaQuadContext> actinium$consumeQuadContexts() {
        List<VanillaQuadContext> copy = new ObjectArrayList<>(this.actinium$quadContexts);
        this.actinium$quadContexts.clear();
        this.actinium$clearActiveQuadContext();
        return copy;
    }

    @Override
    public List<VanillaQuadContext> actinium$copyQuadContexts() {
        return new ObjectArrayList<>(this.actinium$quadContexts);
    }

    @Override
    public void actinium$appendQuadContexts(List<VanillaQuadContext> contexts) {
        this.actinium$quadContexts.addAll(contexts);
    }

    @Override
    public boolean actinium$isDrawing() {
        return this.isDrawing;
    }

    @Override
    public boolean actinium$hasQuadMetadata() {
        return this.actinium$hasActiveQuadContext() || !this.actinium$quadContexts.isEmpty();
    }

    @Override
    public boolean actinium$canRewindParticleVertices() {
        return this.isDrawing && this.drawMode == GL11.GL_QUADS
            && this.vertexFormat == DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP
            && !this.actinium$hasQuadMetadata();
    }

    @Override
    public void actinium$rewindParticleVertices(int firstVertex) {
        if (!this.actinium$canRewindParticleVertices()) {
            throw new IllegalStateException("Rewinding requires an open standard particle quad buffer without terrain metadata");
        }
        if (firstVertex < 0 || firstVertex > this.vertexCount) {
            throw new IndexOutOfBoundsException("Cannot rewind " + this.vertexCount + " particle vertices to " + firstVertex);
        }

        // Forge bulk writes advance the byte or int cursor; growBuffer mirrors the int cursor into the short view.
        int byteOffset = firstVertex * this.vertexFormat.getSize();
        this.byteBuffer.position(byteOffset);
        this.rawIntBuffer.position(byteOffset / Integer.BYTES);
        this.rawShortBuffer.position(byteOffset / Short.BYTES);
        this.vertexCount = firstVertex;
        this.vertexFormatIndex = 0;
        this.vertexFormatElement = this.vertexFormat.getElement(0);
        this.actinium$currentWriter = ((FastVertexLayout) (Object) this.vertexFormat).actinium$writers()[0];
        this.actinium$packedVertices.invalidate();
    }

    @Override
    public void actinium$discard() {
        this.isDrawing = false;
        this.actinium$quadContexts.clear();
        this.actinium$clearActiveQuadContext();
        this.reset();
    }

    @Override
    public void actinium$projectiveTexCoord(float s, float t, float r, float q) {
        if (this.vertexFormatElement != this.vertexFormat.getElement(this.vertexFormatIndex)) {
            throw new IllegalStateException("BufferBuilder vertex format element is out of sync");
        }
        ProjectiveTexCoordWriter.write(
            this.byteBuffer,
            this.vertexFormat,
            this.vertexFormatIndex,
            this.vertexCount,
            s,
            t,
            r,
            q
        );
        this.actinium$nextVertexFormatIndex();
    }

    /** Shared packing storage separates retained snapshots from temporary draw capacity. */
    @Unique
    private final SharedVertexLayout.PackedVertices actinium$packedVertices = new SharedVertexLayout.PackedVertices();

    @Inject(method = "reset", at = @At("TAIL"))
    private void actinium$resetPackedVertices(CallbackInfo ci) {
        this.actinium$packedVertices.reset();
    }

    @Override
    public boolean isDrawing() {
        return this.isDrawing;
    }

    @Override
    public void setDrawing(boolean drawing) {
        this.isDrawing = drawing;
    }

    @Override
    public int getVertexCount() {
        return this.vertexCount;
    }

    @Override
    public int[] getRawBuffer() {
        return this.actinium$packedVertices.owned(this.byteBuffer, this.vertexFormat, this.vertexCount);
    }

    @Override
    public int[] getBorrowedRawBuffer() {
        return this.actinium$packedVertices.borrowed(this.byteBuffer, this.vertexFormat, this.vertexCount);
    }

    @Override
    public ByteBuffer borrowItemVertexBuffer() {
        if (((Object) this).getClass() != BufferBuilder.class) return null;
        return this.actinium$packedVertices.originalItemVertices(this.byteBuffer, this.vertexFormat, this.vertexCount);
    }

    @Override
    public int getRawBufferIndex() {
        return this.vertexCount * SharedVertexLayout.VERTEX_INTS;
    }

    @Override
    public int getRawBufferSize() {
        return this.actinium$packedVertices.ownedSize();
    }

    @Override
    public void setRawBufferSize(int size) {
        // The shared view is rebuilt from the vertex buffer on every draw, so its size is derived.
    }

    @Override
    public void setRawBuffer(int[] buffer) {
        this.actinium$packedVertices.setOwned(buffer);
    }

    @Override
    public int getDrawMode() {
        return this.drawMode;
    }

    @Override
    public boolean hasTexture() {
        return this.actinium$hasElement(VertexFormatElement.EnumUsage.UV, 0);
    }

    @Override
    public boolean hasColor() {
        return this.actinium$hasElement(VertexFormatElement.EnumUsage.COLOR, 0);
    }

    @Override
    public boolean hasNormals() {
        return this.actinium$hasElement(VertexFormatElement.EnumUsage.NORMAL, 0);
    }

    @Override
    public boolean hasBrightness() {
        return this.actinium$hasElement(VertexFormatElement.EnumUsage.UV, 1);
    }

    @Override
    public void angelica$reset() {
        this.reset();
    }

    @Unique
    private boolean actinium$hasElement(VertexFormatElement.EnumUsage usage, int index) {
        return SharedVertexLayout.has(this.vertexFormat, usage, index);
    }
}
