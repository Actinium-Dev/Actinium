package net.coderbot.iris.celeritas.vertices;

import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.api.shader.vertex.BlockRenderContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ContextAwareChunkVertexEncoder;
import dhj.embeddedt.embeddium.api.shader.vertex.ExtendedDataHelper;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockStaticLiquid;
import org.jetbrains.annotations.Nullable;

/** Supplies shader pack material and light data to both Iris terrain encoders. */
abstract class IrisChunkVertexEncoder implements ContextAwareChunkVertexEncoder {
    private final boolean usesEntity;
    private final boolean usesMidBlock;
    protected @Nullable BlockRenderContext context;

    IrisChunkVertexEncoder(boolean usesEntity, boolean usesMidBlock) {
        this.usesEntity = usesEntity;
        this.usesMidBlock = usesMidBlock;
    }

    @Override
    public final boolean supportsBilinearCorrection() {
        return false;
    }

    @Override
    public final void prepareToRenderBlock(BlockRenderContext ctx, Block block, int metadata, short renderType, byte lightValue) {
        if (this.usesEntity || this.usesMidBlock) {
            this.context = ctx;
            if (this.usesEntity) {
                ctx.blockId = resolveBlockStateId(block, metadata);
                ctx.renderType = renderType;
            }
            if (this.usesMidBlock) {
                ctx.lightValue = lightValue;
            }
        }
    }

    @Override
    public final void prepareToRenderFluid(BlockRenderContext ctx, Block block, int metadata, byte lightValue) {
        if (this.usesEntity || this.usesMidBlock) {
            this.context = ctx;
            if (this.usesEntity) {
                ctx.blockId = resolveFluidBlockStateId(block, metadata);
                ctx.renderType = ExtendedDataHelper.FLUID_RENDER_TYPE;
            }
            if (this.usesMidBlock) {
                ctx.lightValue = lightValue;
            }
        }
    }

    @Override
    public final void prepareToRenderVanilla(BlockRenderContext ctx) {
        if (this.usesEntity || this.usesMidBlock) {
            this.context = ctx;
        }
    }

    @Override
    public void finishRenderingBlock() {
        if (this.context != null) {
            this.context.reset();
            this.context = null;
        }
    }

    private static int resolveBlockStateId(Block block, int metadata) {
        ShaderProvider provider = ShaderProviderHolder.getProvider();
        return provider != null ? provider.getBlockStateId(block, metadata) : Block.getIdFromBlock(block);
    }

    private static int resolveFluidBlockStateId(Block block, int metadata) {
        int blockStateId = resolveBlockStateId(block, metadata);
        if (blockStateId != -1) {
            return blockStateId;
        }
        int id = Block.getIdFromBlock(block);
        Block counterpart = switch (block) {
            case BlockStaticLiquid ignored -> Block.getBlockById(id - 1);
            case BlockDynamicLiquid ignored -> Block.getBlockById(id + 1);
            default -> null;
        };
        return counterpart != null ? resolveBlockStateId(counterpart, metadata) : -1;
    }
}
