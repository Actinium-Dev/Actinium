package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.mixinterface.features.iris.ParticleIdSource;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
public abstract class ParticleIdMixin implements ParticleIdSource {
    @Unique private NamespacedId actinium$particleType;
    @Unique private IBlockState actinium$particleBlock;

    @Override
    public NamespacedId actinium$particleType() {
        return actinium$particleType;
    }

    @Override
    public IBlockState actinium$particleBlock() {
        return actinium$particleBlock;
    }

    @Override
    public void actinium$tagParticle(NamespacedId type, IBlockState block) {
        this.actinium$particleType = type;
        this.actinium$particleBlock = block;
    }
}
