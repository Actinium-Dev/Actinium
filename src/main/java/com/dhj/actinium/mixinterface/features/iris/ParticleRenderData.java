package com.dhj.actinium.mixinterface.features.iris;

import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptorRegistry;
import net.minecraft.util.math.BlockPos;

/** Keeps position and renderer lookups local to the particle without retaining a world or light value. */
public interface ParticleRenderData {
    /** Returns the immutable position for the current sample, even when a world retains its argument. */
    BlockPos actinium$lightPosition(double x, double y, double z);

    /** Reads the shared class binding resolved on the last eligible draw. */
    ParticleDescriptorRegistry.Binding actinium$descriptorBinding();

    /** Stores the new binding after registration or resource reload invalidated the previous one. */
    void actinium$setDescriptorBinding(ParticleDescriptorRegistry.Binding binding);
}
