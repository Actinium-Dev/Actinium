package com.dhj.actinium.mixinterface.features.iris;

import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.block.state.IBlockState;
import org.jetbrains.annotations.Nullable;

/** Keeps the particle's source identity across shader-pack reloads. */
public interface ParticleIdSource {
    /** Returns the type selected by the particle factory. */
    @Nullable NamespacedId actinium$particleType();

    /** Returns the block state carried by a block particle. */
    @Nullable IBlockState actinium$particleBlock();

    /** Records the source while the factory arguments are still available. */
    void actinium$tagParticle(@Nullable NamespacedId type, @Nullable IBlockState block);
}
